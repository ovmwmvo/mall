# mall-pro 阶段五：秒杀系统完整改造方案

> 目标：在现有单体骨架上，用 **Redis + Lua + 分布式锁 + MQ 异步下单 + 雪花 ID** 实现一套防超卖、可削峰、可压测的秒杀链路。
> 原则：**不拆微服务**。Redis 承担跨实例共享状态和原子操作，MQ 承担削峰与最终一致性，DB 只承接被削平后的写请求。

---

## 1. 现状盘点（基于代码事实，不是假设）

| 项目 | 现状 | 方案要做什么 |
|---|---|---|
| `pom.xml` | 有 `spring-boot-starter-data-redis`，**无 Redisson、无 MQ、无雪花工具** | 加 Redisson、AMQP |
| 后端源码 | 全局搜不到 `RedisTemplate` / `setIfAbsent`，Redis 依赖是**占位** | 真正落地 Redis |
| `App.java` | 已开 `@EnableAsync` | 复用，MQ 消费者另起线程池 |
| 入口 | `/app/{serviceCode}` + `CmdRegistry` 扫描 `@MiniCmd` | 新增 4 个 Cmd，零改入口 |
| 四层 | `cmd/` 只有 `system/`，`bmo/` `smo/` `dao/` 目录还不存在 | 首次建立 BMO/SMO/Dao 分层 |
| `goods_spu` | 有 `stock` 字段（示例：手机 5 件） | 作为库存源，预热到 Redis |
| `trade_order` | 有 `order_no`，**`uk_seckill_key` 唯一索引已存在** | 直接用作幂等键，不用改表结构 |
| `RequestEvent` | 已把 tenantId/userId 快照进事件解决 `@Async` 读不到 ThreadLocal | **MQ 消费者必须照抄这个模式** |
| 菜单 | `seckill:config:list` 权限和 `/seckill/config` 路由已存在 | 前端占位页改成真页面 |
| 前端 `Config.vue` | 只有一行"第五期实现"占位文字 | 改成活动配置表格 |

**结论**：项目已经把"坑位"全留好了——唯一索引、权限标识、路由、事件快照模式、`@EnableAsync` 都在。这一期是把它们接上。

---

## 2. 设计目标与验收指标

| 指标 | 目标 |
|---|---|
| 防超卖 | 任何并发下 DB 成交订单数 ≤ 活动库存，**绝不超卖** |
| 防重复 | 同一 `(tenantId, spuId, userId)` 只能成功一次 |
| 削峰 | 瞬时 5000 QPS 请求不直接打 DB，DB 写入速率被 MQ 拉平 |
| 一致性 | 允许短暂少卖（Redis 扣了但消息没消费），补偿任务最终收敛 |
| 多租户 | Redis key、MQ 消息、DB 查询全链路带 `tenantId`，不串租户 |
| 可观测 | 秒杀请求全链路有审计日志，慢命令有告警 |

---

## 3. 总体架构：五道防线

```
用户请求
   │
   ├─ 防线1  前端：按钮置灰 + 倒计时 + 结果轮询          （前端改）
   │
   ├─ 防线2  接口限流：Redis 令牌桶，用户维度 + 商品维度   （Lua）
   │
   ├─ 防线3  活动校验：时间窗 / 上下架 / 资格             （SMO）
   │
   ├─ 防线4  Redis 原子预扣库存：DECR + SADD + 流水号      （Lua，核心）
   │
   ├─ 防线5  MQ 异步下单：削峰填谷，异步落库              （RabbitMQ）
   │             │
   │             └─ 消费者：幂等 INSERT + 乐观锁回补
   │
   └─ DB 最终兜底：uk_seckill_key 唯一索引 + 条件更新
```

**关键取舍**：抢购主链路**不用分布式锁扣库存**——Lua 脚本本身是原子的，比加锁更快。分布式锁用在**库存预热、活动上下架、补偿任务**这些低频但多实例会冲突的场景。

---

## 4. 技术选型与依赖变更

### 4.1 `pom.xml` 新增

```xml
<!-- Redisson：分布式锁 + 自动续期，替代手写 SETNX -->
<dependency>
    <groupId>org.redisson</groupId>
    <artifactId>redisson-spring-boot-starter</artifactId>
    <version>3.27.2</version>
</dependency>

<!-- RabbitMQ：削峰 + 延迟队列关单 -->
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-amqp</artifactId>
</dependency>
```

> **不选 Kafka**：Kafka 吞吐更高，但这个项目需要"订单 15 分钟未支付自动关单"的延迟队列和逐条 ACK/死信重试，RabbitMQ 的 TTL + DLX 更契合，运维也更轻。
> **雪花 ID 用 MyBatis-Plus 自带的 `IdWorker.getId()`**，零新增依赖；需要多实例 workerId 隔离时用第 8 节的 Redis 分配方案。

### 4.2 `application.yml` 新增

```yaml
spring:
  rabbitmq:
    host: localhost
    port: 5672
    username: guest
    password: guest
    publisher-confirm-type: correlated
    publisher-returns: true
    listener:
      simple:
        acknowledge-mode: manual      # 手动 ACK，消费失败才重试
        prefetch: 10                  # 限流：每个消费者最多预取 10 条
        concurrency: 2
        max-concurrency: 4

mall:
  seckill:
    stock-prefix: "seckill:stock:"    # + {tenantId}:{spuId}
    user-prefix: "seckill:user:"      # + {tenantId}:{spuId}
    lock-prefix: "seckill:lock:"      # + {tenantId}:{spuId}
    order-ttl-minutes: 15
```

Redisson 用 `redisson-spring-boot-starter` 会自动读 `spring.data.redis` 配置，无需单独写 `redisson.yml`（单节点够用）。

---

## 5. Redis 键设计与 Lua 原子脚本

### 5.1 Key 清单

| Key | 类型 | 示例 | 说明 |
|---|---|---|---|
| `seckill:stock:{tenantId}:{spuId}` | String | `seckill:stock:1:1` | 预热库存，活动结束删除 |
| `seckill:user:{tenantId}:{spuId}` | Set | `seckill:user:1:1` | 已抢用户，一人一单 |
| `seckill:lock:{tenantId}:{spuId}` | Lock | `seckill:lock:1:1` | Redisson 锁，预热/上下架用 |
| `seckill:limit:{tenantId}:{spuId}:{userId}` | String | `seckill:limit:1:1:2` | 限流计数，60s 过期 |

### 5.2 预扣库存 Lua（`resources/lua/seckill_deduct.lua`）

```lua
-- KEYS[1] = stock key
-- KEYS[2] = user set key
-- ARGV[1] = userId
-- ARGV[2] = flowId（雪花 ID，作为本次抢购流水号）
-- 返回： >0 剩余库存（成功）；-1 已售罄；-2 重复抢购；-3 未预热

local stock = redis.call('GET', KEYS[1])
if not stock then return -3 end
if tonumber(stock) <= 0 then return -1 end
if redis.call('SISMEMBER', KEYS[2], ARGV[1]) == 1 then return -2 end

redis.call('DECR', KEYS[1])
redis.call('SADD', KEYS[2], ARGV[1])
redis.call('SET', 'seckill:flow:' .. ARGV[2], ARGV[1] .. ':' .. KEYS[1], 'EX', 3600)

return tonumber(stock) - 1
```

**为什么必须 Lua**：`GET → 判断 → DECR → SADD` 如果拆成 4 次 Redis 调用，并发下会出现"检查时还有货、扣减时已为负"。Lua 在 Redis 单线程里一次执行完，天然原子。

### 5.3 限流 Lua（`resources/lua/sliding_limit.lua`）

```lua
-- KEYS[1] = limit key
-- ARGV[1] = 窗口秒数  ARGV[2] = 窗口内最大次数
local c = redis.call('INCR', KEYS[1])
if c == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end
if c > tonumber(ARGV[2]) then return 0 end
return 1
```

---

## 6. 分布式锁

**用途**：库存预热、活动上下架、补偿任务——这些操作多实例同时跑会重复执行，需要跨实例互斥。

```java
@Component
public class SeckillLock {

    private final RedissonClient redisson;

    public SeckillLock(RedissonClient redisson) {
        this.redisson = redisson;
    }

    public <T> T runWithLock(String tenantId, Long spuId, Supplier<T> action) {
        String key = "seckill:lock:" + tenantId + ":" + spuId;
        RLock lock = redisson.getLock(key);
        // watchDog 自动续期，业务没执行完不会因过期被别人抢到
        lock.lock(30, TimeUnit.SECONDS);
        try {
            return action.get();
        } finally {
            if (lock.isHeldByCurrentThread()) lock.unlock();
        }
    }
}
```

> **抢购主链路不要加这把锁**——Lua 已经原子，再加锁是串行化，吞吐直接掉一个数量级。

---

## 7. MQ 异步下单

### 7.1 Exchange / Queue 设计

```
Exchange: mall.seckill.topic (topic)
  ├─ Queue: seckill.order.create      routing: seckill.order.create
  │           └─ 消费成功 → 落 trade_order
  └─ Queue: seckill.order.delay       routing: seckill.order.delay
              ├─ TTL 15min + DLX: mall.seckill.dlx
              └─ DLX → Queue: seckill.order.timeout → 未支付则关单 + 回补库存
```

### 7.2 消息体

```java
public record SeckillOrderMessage(
    String orderNo,       // 雪花 ID
    String seckillKey,    // spuId:userId，幂等键
    Long tenantId,
    Long userId,
    Long spuId,
    BigDecimal price,
    long timestamp
) {}
```

### 7.3 生产者（事务提交后再发，避免消息比数据先到）

```java
@Component
public class SeckillProducer {

    private final RabbitTemplate rabbitTemplate;

    public void sendOrderMessage(SeckillOrderMessage msg) {
        rabbitTemplate.convertAndSend(
            "mall.seckill.topic", "seckill.order.create", msg);
    }
}
```

**事务边界**：`SeckillBmo.doCmd()` 里只做 Redis 预扣，**不碰 DB 事务**，所以不存在"本地事务未提交消息先发出"的问题。如果将来 BMO 里加了 DB 写操作，必须改用 `TransactionalEventListener(AFTER_COMMIT)` 或本地消息表。

### 7.4 消费者（手动 ACK + 幂等 + 租户上下文快照）

```java
@Component
public class SeckillOrderConsumer {

    private final TradeOrderMapper orderMapper;

    @RabbitListener(queues = "seckill.order.create")
    public void onMessage(SeckillOrderMessage msg, Channel channel,
                          @Header(AmqpHeaders.DELIVERY_TAG) long tag) throws IOException {
        try {
            // 关键：MQ 消费者线程读不到主线程的 ThreadLocal，必须手动 set
            TenantContext.set(msg.tenantId());

            int inserted = orderMapper.insertIgnore(msg);  // INSERT IGNORE 靠 uk_seckill_key 幂等
            if (inserted == 1) {
                // 投递延迟关单消息
                rabbitTemplate.convertAndSend("mall.seckill.topic",
                    "seckill.order.delay", msg);
            }
            channel.basicAck(tag, false);
        } catch (Exception e) {
            // 重试 3 次后进死信队列，人工/补偿任务处理
            channel.basicNack(tag, false, false);
        } finally {
            TenantContext.clear();   // 线程池复用必须清理
        }
    }
}
```

**幂等三层保险**：
1. Redis `SISMEMBER` 拦一道（一人一单）
2. `uk_seckill_key` 唯一索引兜底（消息重复投递不会插两条）
3. `INSERT IGNORE` 不抛异常，重复消息直接 ACK

---

## 8. 雪花 ID 订单号

### 8.1 零依赖方案（推荐先落地）

MyBatis-Plus 已内置雪花算法：

```java
long orderNo = IdWorker.getId();   // com.baomidou.mybatisplus.core.toolkit.IdWorker
```

单实例直接够用。多实例时 MP 的 workerId 默认按机器 MAC 生成，一般不会冲突，但容器化部署可能出现相同 workerId。

### 8.2 多实例强化方案（Redis 自动分配 workerId）

启动时用 Redis `INCR` 给每个实例分配 0~31 的 workerId，写入本地字段：

```java
@Component
public class OrderNoGenerator {

    private final StringRedisTemplate redis;
    private final long workerId;
    private final Snowflake snowflake;

    public OrderNoGenerator(StringRedisTemplate redis) {
        this.redis = redis;
        Long id = redis.opsForValue().increment("seckill:workerid");
        this.workerId = id % 31;                       // 5 bit workerId
        this.snowflake = new Snowflake(this.workerId); // Hutool Snowflake
    }

    public String next() {
        return String.valueOf(snowflake.nextId());
    }
}
```

> 需加 Hutool 依赖 `cn.hutool:hutool-core:5.8.25`。
> **时钟回拨**要处理：检测到当前时间 < 上次生成时间时，等待或直接抛错，不要静默生成重复 ID。

---

## 9. 数据库改造

### 9.1 新增活动表

```sql
CREATE TABLE IF NOT EXISTS seckill_activity (
  id            BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id     BIGINT NOT NULL DEFAULT 0,
  spu_id        BIGINT NOT NULL,
  seckill_price DECIMAL(10,2) NOT NULL COMMENT '秒杀价',
  stock         INT NOT NULL COMMENT '活动库存',
  start_time    DATETIME NOT NULL,
  end_time      DATETIME NOT NULL,
  limit_per_user INT DEFAULT 1 COMMENT '限购数',
  status        TINYINT DEFAULT 0 COMMENT '0未上架 1进行中 2已结束',
  created_at    DATETIME DEFAULT CURRENT_TIMESTAMP,
  updated_at    DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted       TINYINT DEFAULT 0,
  UNIQUE KEY uk_tenant_spu_active (tenant_id, spu_id, status)
) COMMENT='秒杀活动';
```

### 9.2 `trade_order` 加字段（可选但推荐）

```sql
ALTER TABLE trade_order ADD COLUMN activity_id BIGINT COMMENT '秒杀活动ID';
```

**幂等键 `uk_seckill_key` 已存在，不需要改**。

---

## 10. 后端代码结构（新增文件清单）

```
com.mallpro
├─ cmd/seckill/
│   ├─ SeckillConfigCmd.java      serviceCode = seckill.config.save   permission = seckill:config:list
│   ├─ SeckillStartCmd.java       serviceCode = seckill.activity.start
│   ├─ SeckillQueryCmd.java       serviceCode = seckill.activity.query
│   └─ SeckillBuyCmd.java         serviceCode = seckill.buy           （核心入口）
├─ bmo/
│   └─ SeckillBmo.java            编排：活动校验 → 限流 → Lua 预扣 → 发 MQ
├─ smo/
│   ├─ SeckillActivitySmo.java    时间窗、上下架、价格
│   ├─ SeckillStockSmo.java       Lua 脚本执行
│   └─ SeckillIdempotentSmo.java  一人一单 + 幂等键生成
├─ dao/
│   └─ SeckillActivityDao.java    MyBatis-Plus BaseMapper
├─ mq/
│   ├─ RabbitConfig.java          Exchange / Queue / DLX 声明
│   ├─ SeckillProducer.java
│   ├─ SeckillOrderConsumer.java
│   └─ SeckillTimeoutConsumer.java
├─ redis/
│   ├─ RedisKey.java              key 拼接，统一带 tenantId
│   ├─ LuaScriptConfig.java       RedisScript Bean
│   └─ SeckillLock.java           Redisson 锁
├─ snowflake/
│   └─ OrderNoGenerator.java
└─ job/
    └─ SeckillCompensateJob.java   @Scheduled 扫补偿表，回补少卖库存
```

### 核心 Cmd 骨架

```java
@Slf4j
@Component
@MiniCmd(serviceCode = "seckill.buy")
public class SeckillBuyCmd extends BaseCmd {

    private final SeckillBmo bmo;

    public SeckillBuyCmd(SeckillBmo bmo) { this.bmo = bmo; }

    @Override
    public void validate(Map<String, String> params) {
        requireLogin();
        requireLong(params, "spuId");
        requireLong(params, "activityId");
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        long spuId = requireLong(params, "spuId");
        long activityId = requireLong(params, "activityId");
        return bmo.seckill(activityId, spuId,
                UserContext.getUserId(), TenantContext.get());
    }
}
```

`SeckillBmo.seckill()` 返回 `{"status":"ACCEPTED","flowId":"...","message":"排队中"}`，前端拿 flowId 轮询结果。

---

## 11. 完整时序

```mermaid
sequenceDiagram
    participant U as 用户
    participant F as 前端
    participant C as AppController
    participant B as SeckillBmo
    participant S as SeckillStockSmo(Lua)
    participant R as Redis
    participant M as RabbitMQ
    participant D as MySQL

    U->>F: 点击"立即抢购"
    F->>C: /app/seckill.buy
    C->>B: validate + doCmd
    B->>R: 限流 Lua（用户维度）
    R-->>B: 通过 / 拒绝
    B->>D: 查活动状态与时间窗
    D-->>B: 进行中
    B->>S: 预扣库存 Lua
    S->>R: DECR + SADD + 流水号
    R-->>S: 剩余库存 / -1售罄 / -2重复
    S-->>B: 成功 + flowId
    B->>M: 发 seckill.order.create 消息
    B-->>C: ACCEPTED + flowId
    C-->>F: 排队中
    M->>D: 消费者 INSERT IGNORE（uk_seckill_key 幂等）
    F->>C: 轮询 seckill.result?flowId=xxx
    C-->>F: 成功 / 失败
```

**异常分支**：
- Lua 返回 `-1` → 直接返回"已售罄"，不发 MQ
- Lua 返回 `-2` → 返回"每人限购一件"
- 消息消费失败 3 次 → 进死信队列 → 补偿任务回补 Redis 库存

---

## 12. 幂等、一致性与补偿

| 问题 | 处理 |
|---|---|
| 超卖 | Lua 原子 DECR + DB `UPDATE ... WHERE stock > 0` 双重兜底 |
| 少卖（Redis 扣了、MQ 没消费） | 补偿任务扫 `seckill:flow:*` 超时未落库的流水，回补库存 |
| 重复消费 | `INSERT IGNORE` + `uk_seckill_key` |
| 消息丢失 | 生产者开启 publisher-confirm，消费者手动 ACK + DLX |
| 订单超时未支付 | 延迟队列 15min → 关单 + 回补 Redis 库存 |
| 租户串数据 | Redis key 带 tenantId；MQ 消息带 tenantId；消费者 finally 清理 ThreadLocal |
| 异步上下文丢失 | 照抄 `RequestEvent` 模式，把 tenantId 快照进消息体 |

---

## 13. 前端改造

| 文件 | 改动 |
|---|---|
| `views/seckill/Config.vue` | 占位文字 → 活动配置表格（商品选择、秒杀价、库存、起止时间、上架按钮） |
| `views/goods/List.vue` | 加"秒杀价 / 库存 / 立即抢购"按钮列 |
| `views/order/List.vue` | 订单状态展示 + 超时关单状态 |
| `api/seckill.js` | 新增 `saveConfig` / `start` / `buy` / `queryResult` 四个调用 |
| `router/index.js` | 路由已存在，不用改 |

抢购按钮交互：点击后置灰 → 显示"排队中" → 每 500ms 轮询 `seckill.result?flowId=xxx` → 成功跳订单页。

---

## 14. 压测方案

用 **k6**（轻量、脚本即代码），放在 `docs/loadtest/seckill.js`：

```javascript
import http from 'k6/http';
import { check } from 'k6';

export const options = {
  scenarios: {
    spike: {
      executor: 'constant-arrival-rate',
      rate: 5000,          // 每秒 5000 请求
      timeUnit: '1s',
      duration: '30s',
      preAllocatedVUs: 200,
      maxVUs: 1000,
    },
  },
};

export default function () {
  const token = __ENV.TOKEN;
  const res = http.post('http://localhost:8088/app/seckill.buy?spuId=1&activityId=1',
    {}, { headers: { Authorization: `Bearer ${token}` } });
  check(res, { 'status 200': (r) => r.status === 200 });
}
```

**验收**：跑完后查 `SELECT COUNT(*) FROM trade_order WHERE seckill_key IS NOT NULL`，必须 ≤ 活动库存。同时观察 Redis `TTL` 和 MQ 队列堆积。

---

## 15. 落地步骤与验收标准

| 步骤 | 内容 | 验收 |
|---|---|---|
| 1 | 加依赖 + Redis/Lua 配置 | 应用启动无 Bean 冲突 |
| 2 | 建 `seckill_activity` 表 + 活动配置 Cmd | 前端能配活动并查询 |
| 3 | 库存预热 + Lua 预扣 | 单接口并发 100 线程，库存扣到 0 恰好停止 |
| 4 | MQ 生产消费 + 幂等落库 | 重复投 10 次消息，DB 只有 1 条订单 |
| 5 | 延迟关单 + 补偿任务 | 超时订单自动取消，库存回补正确 |
| 6 | 前端抢购页 + k6 压测 | 5000 QPS 下 DB 不崩，超卖数为 0 |

---

## 16. 风险清单与踩坑提示

1. **Redis 预扣与 DB 不一致**：这是设计上可接受的"少卖"，必须靠补偿任务收敛，不能假装没有。
2. **ThreadLocal 快照**：MQ 消费者是独立线程，`TenantContext` 不 set 会查不到租户数据，不 clear 会污染下一个消息。
3. **事务里发 MQ**：如果 BMO 将来加了 DB 事务，务必改成 `AFTER_COMMIT` 发消息，否则消费者可能查不到数据。
4. **Lua 脚本健值**：key 前缀拼接要带 tenantId，否则跨租户会串库存。
5. **Redisson 锁粒度**：锁的 key 必须带 tenantId + spuId，不要用全局锁。
6. **时钟回拨**：雪花 ID 遇到系统时间回退会生成重复 ID，必须检测并拒绝。
7. **大 key**：`seckill:user:*` Set 在爆款活动下会很大，活动结束及时归档删除。
8. **预热的竞态**：多实例同时预热要加 Redisson 锁，否则重复写库存。

---

## 附录 A：新增接口清单

| serviceCode | 权限 | 说明 |
|---|---|---|
| `seckill.config.save` | `seckill:config:list` | 保存活动配置 |
| `seckill.activity.start` | `seckill:config:list` | 上架并预热库存 |
| `seckill.activity.query` | 登录即可 | 查询进行中的活动 |
| `seckill.buy` | 登录即可 | 抢购，返回 flowId |
| `seckill.result` | 登录即可 | 轮询抢购结果 |

---

## 附录 B：与现有架构的关系

这套方案**完全沿用**项目既有设计，没有推翻任何东西：

- 入口还是 `AppController` 的 `/app/{serviceCode}` → `CmdRegistry` → `Cmd`
- 四层首次真正落地：`Cmd`(校验) → `BMO`(编排) → `SMO`(规则) → `Dao`(表)
- 事件链仍是 `RequestEvent` → 审计/性能监听器；MQ 是新加的跨进程通道，与进程内事件并存
- 多租户隔离从"仅 DB 层"扩展到"Redis key + MQ 消息 + DB"三层，但用的还是同一个 `tenantId`
