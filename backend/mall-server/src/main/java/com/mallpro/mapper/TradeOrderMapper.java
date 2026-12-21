package com.mallpro.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mallpro.entity.TradeOrder;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 【第5期 · 订单主表 Mapper】完整版
 *
 * 继承 BaseMapper 白送 CRUD，下单时用 insert，查列表用 selectList(wrapper)。
 * 幂等键 seckillKey 有唯一索引，第6期秒杀靠它防重复下单。
 */
@Mapper
public interface TradeOrderMapper extends BaseMapper<TradeOrder> {

    /**
     * 【状态机 · 条件更新】一次流转的万能方法（完整版）
     *
     * UPDATE trade_order SET state = #{toState} [, pay_time/delivered_time]
     * WHERE id = #{id} AND state = #{fromState} AND user_id = #{userId}
     *
     * 为什么带 `state = #{fromState}`：只有当前状态符合预期才更新——
     * 这是状态机的"乐观锁"，防并发重复操作（两次点击支付只有一个成功）。
     * 为什么带 `user_id = #{userId}`：用户只能操作自己的订单，防越权。
     *
     * 返回影响行数：1=流转成功，0=状态不符或不是自己的订单（非法跳转）。
     *
     * 注意：pay_time/delivered_time 用 CASE WHEN 按目标状态设置——
     * 一个方法覆盖四种流转，不用写四条 SQL。
     */
    @Update("UPDATE trade_order SET state = #{toState}, " +
            "pay_time = CASE WHEN #{toState} = '2000' THEN NOW() ELSE pay_time END, " +
            "delivered_time = CASE WHEN #{toState} = '3000' THEN NOW() ELSE delivered_time END " +
            "WHERE id = #{id} AND state = #{fromState} AND user_id = #{userId} " +
            "AND user_type = #{userType} AND deleted = 0")
    int transition(Long id, String fromState, String toState, Long userId, String userType);

    /**
     * 【第6期 · 带语句超时的幂等查询】
     * @Options(timeout = 3) 单位是"秒"，底层调用 JDBC Statement.setQueryTimeout(3)，
     * 数据库卡住时驱动会主动抛 SQLTimeoutException，而不是让线程一直等。
     * 这里不复用 BaseMapper.selectOne，是因为它没法给单条语句设超时。
     */
    @Options(timeout = 3)
    @Select("SELECT id, tenant_id, order_no, user_id, total_amount, pay_amount, state, " +
            "pay_time, delivered_time, seckill_key, created_at, updated_at, deleted " +
            "FROM trade_order WHERE seckill_key = #{seckillKey} AND deleted = 0 LIMIT 1")
    TradeOrder selectBySeckillKeyWithTimeout(@Param("seckillKey") String seckillKey);

    /** 同上：补单专用插入，3 秒语句超时；主键回填给 order，便于日志追踪。 */
    @Options(timeout = 3, useGeneratedKeys = true, keyProperty = "id")
    @Insert("INSERT INTO trade_order (tenant_id, order_no, user_id, user_type, total_amount, pay_amount, state, seckill_key) " +
            "VALUES (#{tenantId}, #{orderNo}, #{userId}, #{userType}, #{totalAmount}, #{payAmount}, #{state}, #{seckillKey})")
    int insertWithTimeout(TradeOrder order);

    /**
     * 【越权判定用 · 查「自己的」订单】
     * transition() 返回 0 时，无法区分「不是你的/不存在」还是「状态不对」。
     * 这里补一次归属查询，让命令层能给出语义准确的错误码：
     *   查不到（含不是你的）→ 404「订单不存在或不是你的」（与其他接口一致，不泄露存在性）；
     *   查得到但状态不对 → 409「状态不允许当前操作」。
     * 只取判定要用的列，不做业务返回。
     */
    @Select("SELECT id, tenant_id, user_id, user_type, state FROM trade_order " +
            "WHERE id = #{id} AND user_id = #{userId} AND user_type = #{userType} AND deleted = 0")
    TradeOrder selectOwned(@Param("id") Long id, @Param("userId") Long userId, @Param("userType") String userType);

    /** 【越权判定用 · 查本商户的订单】发货按 tenant 归属，返回 0 时区分 404 / 409。 */
    @Select("SELECT id, tenant_id, user_id, state FROM trade_order " +
            "WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted = 0")
    TradeOrder selectByTenant(@Param("id") Long id, @Param("tenantId") Long tenantId);

    /**
     * 【C 端三端隔离 · 商家发货】
     * 发货是商家操作买家订单，不能按 user_id 限制（那样买家才能发自己的单）。
     * 改为按 tenant_id 限制——商家只能发本租户的订单，跨租户越权被挡。
     */
    @Update("UPDATE trade_order SET state = '3000', delivered_time = NOW() " +
            "WHERE id = #{id} AND tenant_id = #{tenantId} AND state = '2000' AND deleted = 0")
    int deliverByTenant(@Param("id") Long id, @Param("tenantId") Long tenantId);

    /**
     * 【C 端 · 修改订单收货地址】条件更新，和 transition 同一套乐观锁思路：
     *   WHERE 带 state IN ('1000','2000')——只有"未发货"（待支付/已支付）才允许改，
     *   并发下商家刚好发货的瞬间买家改地址，两个操作只有一个成功。
     *   WHERE 带 user_id + user_type——只能改自己的单，买家改不了别人的。
     * 快照四字段（引用 + receiver/phone/address_detail）一起覆盖。
     */
    @Update("UPDATE trade_order SET address_id = #{addressId}, receiver = #{receiver}, " +
            "phone = #{phone}, address_detail = #{addressDetail} " +
            "WHERE id = #{id} AND user_id = #{userId} AND user_type = #{userType} " +
            "AND state IN ('1000','2000') AND deleted = 0")
    int updateAddressSnapshot(@Param("id") Long id,
                              @Param("userId") Long userId,
                              @Param("userType") String userType,
                              @Param("addressId") Long addressId,
                              @Param("receiver") String receiver,
                              @Param("phone") String phone,
                              @Param("addressDetail") String addressDetail);
}
