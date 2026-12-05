package com.mallpro.mq;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 【第6期 D3 · 抢购消息载荷】
 *
 * Redis Stream 的每个条目是一组 field-value（全是字符串），所以这里定义一个
 * "消息对象"，负责 Java 对象 <-> Stream 字段的双向转换。
 *
 * 为什么要带这些字段：
 *   - orderNo    : 提前生成的订单号，方便从消息一路追踪到订单
 *   - spuId/userId/tenantId : 建订单的原始数据，消费端不需要再回查上下文
 *   - seckillKey : 唯一键（spuId_userId），MySQL 层幂等的最后一道防线
 *   - totalAmount: 秒杀价 199，不用 double（金额一律 BigDecimal）
 *   - createdAt  : 消息产生时间，对账时用来判断"卡住太久"的消息
 *
 * 【为什么不用 JSON 字符串塞一个字段】
 *   练习版用 Map 字段更直观：redis-cli 里 XRANGE 一眼能看懂每条消息的内容。
 *   真实项目可以用 HashMapper 把对象自动映射成 Stream 字段，思路一样。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SeckillOrderMessage {

    public static final String FIELD_ORDER_NO = "orderNo";
    public static final String FIELD_SPU_ID = "spuId";
    public static final String FIELD_USER_ID = "userId";
    public static final String FIELD_TENANT_ID = "tenantId";
    public static final String FIELD_SECKILL_KEY = "seckillKey";
    public static final String FIELD_TOTAL_AMOUNT = "totalAmount";
    public static final String FIELD_CREATED_AT = "createdAt";
    public static final String FIELD_USER_TYPE = "userType";

    private String orderNo;
    private Long spuId;
    private Long userId;
    private Long tenantId;
    private String seckillKey;
    private BigDecimal totalAmount;
    private Long createdAt;
    private String userType;    // admin / member；旧消息没有此字段时按 admin 兼容

    /**
     * 工厂方法：调用方只给业务参数，订单号和时间戳在这里统一生成。
     * 订单号用 UUID 去横线，和第 5 期 OrderCreateCmd 的写法保持一致。
     */
    public static SeckillOrderMessage of(Long spuId, Long userId, Long tenantId,
                                         String seckillKey, BigDecimal totalAmount) {
        return of(spuId, userId, tenantId, seckillKey, totalAmount, "admin");
    }

    /** C 端业主秒杀用这个重载，把 userType 一起带进消息。 */
    public static SeckillOrderMessage of(Long spuId, Long userId, Long tenantId,
                                         String seckillKey, BigDecimal totalAmount, String userType) {
        SeckillOrderMessage message = new SeckillOrderMessage();
        message.setOrderNo(java.util.UUID.randomUUID().toString().replace("-", ""));
        message.setSpuId(spuId);
        message.setUserId(userId);
        message.setTenantId(tenantId);
        message.setSeckillKey(seckillKey);
        message.setTotalAmount(totalAmount);
        message.setCreatedAt(System.currentTimeMillis());
        message.setUserType(userType);
        return message;
    }

    /** Java 对象 -> Stream 字段。null 的 tenantId 存空串，读回来时再还原成 null。 */
    public Map<String, String> toMap() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put(FIELD_ORDER_NO, str(orderNo));
        map.put(FIELD_SPU_ID, str(spuId));
        map.put(FIELD_USER_ID, str(userId));
        map.put(FIELD_TENANT_ID, str(tenantId));
        map.put(FIELD_SECKILL_KEY, str(seckillKey));
        map.put(FIELD_TOTAL_AMOUNT, str(totalAmount));
        map.put(FIELD_CREATED_AT, str(createdAt));
        map.put(FIELD_USER_TYPE, str(userType));
        return map;
    }

    /** Stream 字段 -> Java 对象。消费端拿到 MapRecord 后调用这个方法还原。 */
    public static SeckillOrderMessage fromMap(Map<String, ?> map) {
        SeckillOrderMessage message = new SeckillOrderMessage();
        message.setOrderNo((String) map.get(FIELD_ORDER_NO));
        message.setSpuId(longOf(map.get(FIELD_SPU_ID)));
        message.setUserId(longOf(map.get(FIELD_USER_ID)));
        message.setTenantId(longOf(map.get(FIELD_TENANT_ID)));
        message.setSeckillKey((String) map.get(FIELD_SECKILL_KEY));
        Object amount = map.get(FIELD_TOTAL_AMOUNT);
        message.setTotalAmount(amount == null || str(amount).isEmpty() ? null : new BigDecimal(str(amount)));
        message.setCreatedAt(longOf(map.get(FIELD_CREATED_AT)));
        Object type = map.get(FIELD_USER_TYPE);
        message.setUserType(type == null || str(type).isEmpty() ? "admin" : str(type)); // 旧消息兼容
        return message;
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static Long longOf(Object value) {
        String s = str(value);
        return s.isEmpty() ? null : Long.valueOf(s);
    }
}
