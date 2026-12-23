# Redis 在后端的使用 · 代码导读

> 本文按 2026-12-07 的代码状态整理，覆盖三个 Spring Boot 模块：
> `mall-server`（8089，业务）、`mall-system-server`（8090）、`mall-job-server`（8091，后台任务）。
> 只写**当前代码里真实存在**的 Redis 用法；文档提到但尚未实现的部分单列在最后一节。
> 文中的 `xxx.java:NN` 是行号，路径均相对仓库根。

## 0. 一句话主线

**Redis 管「抢的那一瞬间」，MySQL 管「抢完之后的结果」。**

抢购请求线程只碰 Redis（限流 → Lua 原子预减 → XADD）就返回 `QUEUED`，订单由 8091 进程异步落库。
所以 MySQL 挂了抢购还能继续（消息堆在 Stream，只是订单晚到）；Redis 挂了抢购直接不可用。

```
抢购请求  seckill:do
  │ ① 令牌桶限流       rate:seckill:{spuId}        Hash   / ratelimit.lua
  ▼
  │ ② 原子预减 + 幂等  seckill:stock:{spuId}       String / seckill.lua
  │                    seckill:users:{spuId}       Set    / seckill.lua
  ▼
  │ ③ 投递消息         seckill:order:stream        Stream / XADD
  ▼
返回 {status:QUEUED, orderNo, messageId} ──────► 8091 XREADGROUP → 幂等 insert → XACK
                                                    │ 失败留 Pending → 120s 补偿 XCLAIM 重放
                                                    └ 消息没投出去 → 60s 对账 → 120s 补建订单
```

## 1. 怎么接上的

**依赖**：三个模块的 pom 里都有 `spring-boot-starter-data-redis`
（`mall-server/pom.xml:67`、`mall-system-server/pom.xml:67`、`mall-job-server/pom.xml:71`），
Spring Boot 自动配好 `StringRedisTemplate`，业务代码构造函数注入即可。

**连接配置**：

```yaml
# backend/mall-server/src/main/resources/application.yml:47
spring:
  data:                      # Spring Boot 3 的路径；2.x 是 spring.redis
    redis:
      host: localhost
      port: 6379
      timeout: 3000ms
```

```yaml
# backend/mall-job-server/src/main/resources/application.yml:53
spring:
  data:
    redis:
      host: ${REDIS_HOST:localhost}
      port: ${REDIS_PORT:6379}
      timeout: 3000ms
```

```java
// backend/mall-server/src/main/java/com/mallpro/service/SeckillService.java:41
public SeckillService(StringRedisTemplate redisTemplate, SeckillActivityMapper activityMapper) {
    this.redisTemplate = redisTemplate;
    this.activityMapper = activityMapper;
}
```

**跨进程契约（改一处必须改两处）**：Stream key 和消费组名在两个进程的 yml 里必须逐字一致，
否则两个进程会看两个不同的流：

| 配置 | 文件 |
|---|---|
| `stream-key: seckill:order:stream` / `consumer-group: seckill-order-group` | `mall-server/.../application.yml:102-103` |
| 同上 | `mall-job-server/.../application.yml:83-84` |

## 2. Redis 里存了什么

| 数据结构 | Key | 写入 | 读取 | 用途 |
|---|---|---|---|---|
| String | `seckill:stock:{spuId}` | `warmUp()`、Lua `DECR`、回补 `INCR` | 活动详情、对账 | 剩余库存（整数字符串） |
| Set | `seckill:users:{spuId}` | Lua `SADD` / `SREM` | 活动详情 `joined`、对账 | 抢到过的 userId，防重复抢 |
| Hash | `rate:seckill:{spuId}` | `ratelimit.lua` | `ratelimit.lua` | 令牌桶 `tokens` / `ts` 两个 field |
| Stream | `seckill:order:stream` | `XADD`（8089） | `XREADGROUP`（8091） | 抢购消息，自带消费组 / ACK / Pending |

key 前缀常量：业务进程在 `SeckillService.java:32-33`（`STOCK_KEY_PREFIX` / `USERS_KEY_PREFIX`）；
任务进程在 `SeckillRedisKeys.java:17,20`。
任务进程**故意不 import `SeckillService`**——那个类带着 Lua、预热、下单等在线能力，
为了两个字符串把整类拉进后台进程等于把业务代码又带回来（见 `SeckillRedisKeys` 类注释）。

## 3. 代码逐段

### 3.1 Lua 原子预减（防超卖的核心）

加载脚本（`@PostConstruct`，classpath 下的 `.lua`）：

```java
// backend/mall-server/src/main/java/com/mallpro/service/SeckillService.java:47-58
@PostConstruct
public void initScript(){
    script = loadScript("seckill.lua");
    compensateScript = loadScript("seckill_compensate.lua");
}

private DefaultRedisScript<Long> loadScript(String fileName) {
    DefaultRedisScript<Long> result = new DefaultRedisScript<>();
    result.setScriptSource(new ResourceScriptSource(new ClassPathResource(fileName)));
    result.setResultType(Long.class);
    return result;
}
```

执行（KEYS 传两个 key，ARGV 传 userId）：

```java
// SeckillService.java:73-78
public Long trySeckill(Long spuId, Long userId){
    List<String> keys = Arrays.asList(
            STOCK_KEY_PREFIX + spuId,      // KEYS[1] 库存
            USERS_KEY_PREFIX + spuId);     // KEYS[2] 已抢用户集合
    return redisTemplate.execute(script, keys, String.valueOf(userId));
}
```

```lua
-- backend/mall-server/src/main/resources/seckill.lua
if redis.call('SISMEMBER', KEYS[2], ARGV[1]) == 1 then
    return -1                              -- 重复抢
end

local stock = tonumber(redis.call('GET', KEYS[1]))
if not stock or stock <= 0 then
    return 0                               -- 已抢完
end

redis.call('DECR', KEYS[1])
redis.call('SADD', KEYS[2], ARGV[1])
return 1                                   -- 抢到
```

**为什么必须写在 Lua 里**：Java 里写 `GET → 判断 → DECR` 三步，并发下两个请求可能同时读到
`stock=1`、都去扣，就超卖了。Lua 在 Redis 单线程里一次执行完，天然是临界区。
返回码约定 `1 / 0 / -1` 分别对应抢到 / 抢完 / 重复抢。

### 3.2 预热与投递失败回补

```java
// SeckillService.java:61-70
public void warmUp(Long spuId){
    SeckillActivity act = activityMapper.findBySpuId(spuId);
    if (act == null) throw new BizException("秒杀活动不存在");
    redisTemplate.opsForValue().set(STOCK_KEY_PREFIX + spuId,
            String.valueOf(act.getTotalStock()));
    redisTemplate.delete(USERS_KEY_PREFIX + spuId);   // 新一轮活动要清上一轮幂等集合
}
```

```lua
-- backend/mall-server/src/main/resources/seckill_compensate.lua
-- XADD 失败时调用 SeckillService.compensate()（:93-98），INCR 与 SREM 必须原子
redis.call('INCR', KEYS[1])          -- 还库存
redis.call('SREM', KEYS[2], ARGV[1]) -- 移出幂等集合，允许用户重试
return 1
```

边界：如果 XADD 实际成功、只是 Java 侧没收到响应，回补会造成多卖（双写不一致）。
这里优先保证「不静默少卖」，真正的兜底是 D4 对账。

### 3.3 令牌桶限流

```java
// backend/mall-server/src/main/java/com/mallpro/service/RateLimitService.java:60-64
public Long tryAcquire(String key, int capacity, double rate){
    List<String> keys = Collections.singletonList(key);
    long now = System.currentTimeMillis();
    return redisTemplate.execute(script, keys,
            String.valueOf(capacity), String.valueOf(rate), String.valueOf(now));
}
```

```lua
-- backend/mall-server/src/main/resources/ratelimit.lua（核心段）
local tokens = tonumber(redis.call('HGET', KEYS[1], 'tokens') or '-1')
local last   = tonumber(redis.call('HGET', KEYS[1], 'ts') or '0')
local now    = tonumber(ARGV[3])
local cap    = tonumber(ARGV[1])
local rate   = tonumber(ARGV[2])

if tokens < 0 then tokens = cap; last = now end
local elapsed = (now - last) / 1000
tokens = math.min(cap, tokens + elapsed * rate)

if tokens >= 1 then
    redis.call('HSET', KEYS[1], 'tokens', tokens - 1)
    redis.call('HSET', KEYS[1], 'ts', now)
    return 1
end
redis.call('HSET', KEYS[1], 'tokens', tokens)
redis.call('HSET', KEYS[1], 'ts', now)
return 0
```

**时间戳必须由 Java 传入**，不能在脚本里 `redis.call('TIME')`：Redis 要求 Lua 脚本确定性
（同样输入同样输出），否则主从复制结果可能不一致。脚本注释里专门写了这条。

调用点在抢购命令最外层，限流不通过的请求连库存都不碰：

```java
// backend/mall-server/src/main/java/com/mallpro/cmd/seckill/SeckillCmd.java:78-82
String rateKey = "rate:seckill:" + spuId;
Long allowed = rateLimitService.tryAcquire(rateKey, rateCapacity, ratePerSecond);
if (allowed == null || allowed == 0) throw new BizException("手慢了，请稍后再试");
```

### 3.4 抢购命令把三步串起来

```java
// SeckillCmd.java:74-110（节选）
Long result = seckillService.trySeckill(spuId, userId);          // ② Lua
if (result == null || result == 0) throw new BizException("已抢完");
if (result == -1) throw new BizException("您已参与过秒杀");

String seckillKey = spuId + "_" + userId;
SeckillOrderMessage message = SeckillOrderMessage.of(
        spuId, userId, TenantContext.get(), seckillKey, SECKILL_PRICE, userType());

try {
    recordId = mqProducer.send(message);                          // ③ XADD
} catch (Exception e) {
    seckillService.compensate(spuId, userId);                     // 回补，防少卖
    throw new BizException("系统繁忙，请稍后重试");
}
return Map.of("status", "QUEUED", "orderNo", message.getOrderNo(), ...);
```

### 3.5 Stream 消息：生产 / 消费 / ACK / 认领

**建组**（谁先启动谁建；重启报 `BUSYGROUP` 属正常，其它异常必须抛）：

```java
// backend/mall-server/src/main/java/com/mallpro/mq/SeckillMqProducer.java:42-59
@PostConstruct
public void initConsumerGroup() {
    try {
        redisTemplate.opsForStream().createGroup(streamKey, consumerGroup);  // XGROUP CREATE ... MKSTREAM
    } catch (RedisSystemException e) {
        // 只忽略 BUSYGROUP，别把"连不上 Redis / 没权限"藏起来
        ...
    }
}
```

任务进程也有一份等价的 `SeckillStreamRegistry.initConsumerGroup()`
（`mall-job-server/.../mq/SeckillStreamRegistry.java:52`），但它**不生产消息**。

**生产**：

```java
// SeckillMqProducer.java:65-67
public RecordId send(SeckillOrderMessage message) {
    return redisTemplate.opsForStream().add(streamKey, message.toMap());   // XADD
}
```

**监听容器**（`mall-job-server/.../config/SeckillMqConfig.java`）：
`pollTimeout=500ms`、`batchSize=10`、`errorHandler` 打日志，避免监听器异常被容器吞掉。
容器必须和消费者在同一个进程，否则监听器永远不会被回调。

**注册消费**（`mall-job-server/.../mq/SeckillOrderConsumer.java` 的 `register()`）：

```java
container.receive(
        Consumer.from(streamRegistry.getConsumerGroup(), consumerName),
        StreamOffset.create(streamRegistry.getStreamKey(), ReadOffset.lastConsumed()), // ">"
        this::onMessage);
container.start();   // 坑：isAutoStartup 默认 false，不显式 start 永远不轮询
```

`ReadOffset.lastConsumed()` 对应 `>`，只读消费组上次交付位置之后的新消息。
消费者名默认是「主机名-PID」（`defaultConsumerName()`）——Pending 按消费者名记账，
多实例写死同一个名字会归属错乱。

**成功才 ACK**（`SeckillOrderConsumer.java:130`）：

```java
redisTemplate.opsForStream().acknowledge(
        streamRegistry.getStreamKey(), streamRegistry.getConsumerGroup(), recordId);
```

消费失败重试 3 次后**故意不 ACK**，消息留在 Pending；唯一键冲突按幂等成功照常 ACK。

**补偿认领**（`mall-job-server/.../service/SeckillCompensateService.java:225-250`）：
`ops.pending(...)` 拿到 Pending 列表 → 过滤 `idle >= 60000ms` 且投递次数未超限 →
`ops.claim(...)`（XCLAIM）→ `consumer.onMessageWithResult(record)` 重放。
超过最大投递次数只打 ERROR 日志标记死信，不无限重试。

**为什么选 Stream**：自带消费组、ACK、Pending、投递次数，不用额外装 RabbitMQ / RocketMQ
（`SeckillMqProducer` 类注释）。

### 3.6 前端展示与对账读的是同一对 key

```java
// backend/mall-server/.../cmd/seckill/SeckillActivityDetailCmd.java:50,61-62
String stock = redisTemplate.opsForValue().get(SeckillService.STOCK_KEY_PREFIX + spuId);
boolean joined = Boolean.TRUE.equals(redisTemplate.opsForSet()
        .isMember(SeckillService.USERS_KEY_PREFIX + spuId, String.valueOf(userId)));
```

```java
// backend/mall-job-server/.../service/SeckillReconcileService.java:100,107
String stockValue = redisTemplate.opsForValue().get(SeckillRedisKeys.STOCK_PREFIX + spuId);
Set<String> rawUsers = redisTemplate.opsForSet().members(SeckillRedisKeys.USERS_PREFIX + spuId);
```

对账拿 `SMEMBERS` 的结果和 `trade_order` 里 `seckill_key` 对应的用户集合做差集，
得出「少卖」「多卖」名单。所以它必须同时连得上 Redis 和 MySQL。

### 3.7 健康探测

```java
// backend/mall-job-server/.../web/JobHealthController.java:132
String pong = redisTemplate.execute(connection -> connection.ping(), true);   // 现连，不是读缓存

// :167 —— pendingNow 直接问 Redis 要消费组 Pending 汇总（XPENDING），不用进程内计数器
var summary = redisTemplate.opsForStream()
        .pending(streamRegistry.getStreamKey(), streamRegistry.getConsumerGroup());
```

`gaveUp`（累计放弃条数，单调递增）与 `pendingNow`（当前 Pending 实际长度，会下降）必须分开看，
混用会误判积压。

## 4. 完整时序

| 时间 | 谁 | 做什么 |
|---|---|---|
| t=0ms | 8089 | 限流 → Lua `DECR`+`SADD` → `XADD` → 返回 `QUEUED` |
| 毫秒级 | 8091 | `XREADGROUP` 读到消息 → `createOrderIfAbsent` 幂等 insert → `XACK` |
| 启动 60s 后，每 60s | 8091 | 对账：活动表 → Redis 用户集 → 订单表 → 输出 `missing` / `extra`，**只看不动手** |
| 启动 120s 后，每 120s | 8091 | 补偿：补建缺单 + `XCLAIM` 认领 Pending 重放 |
| 每轮 | 8091 | `/job/health` 更新 `rounds` / `lastRunAt` / `lastIssueCount` |

`initialDelay` 保留 60s / 120s 是故意的：给消费者先把积压消息吃掉，
否则第一轮必然把「还没消费到的消息」误判成少卖。

## 5. 关键设计点

1. **Lua = 临界区**：检查 + 扣减必须一次执行完，Redis 单线程保证；脚本要短，别做耗时操作。
2. **时间戳外部传入**：脚本确定性要求，避免主从复制不一致。
3. **双层幂等**：Redis `SADD`（抢购阶段）+ MySQL `seckill_key` 唯一键（落库阶段）。
   补偿重放和消息重复投递都靠它，不需要 `@Transactional` 包住跨进程的三层。
4. **三层兜底递进**：实时消费 → Pending 重放 → 对账补建，每层都可重复执行、互不覆盖。
5. **「只投不消费」**：8089 用 `mall.mq.consumer.enabled=false` 显式关闭本地消费，
   同一时刻只有 8091 在消费；业务进程发版重启不中断消费。

## 6. 依赖断开时会怎样

| 场景 | 对账 | 补偿 | `/job/health` |
|---|---|---|---|
| Redis 断 | `reconcileOne()` 里 `get(stockKey)` 抛异常、无 catch，整轮失败 | `compensate()` 第一句就调 `reconcileAll()`，同样炸，`XCLAIM` 执行不到 | `ping` 失败 → **503 DEGRADED**，`pendingNow=null` |
| MySQL 断 | `reconcileAll()` 第一行查活动表就抛 | 同上 | `getConnection()+isValid(2)` 失败 → **503 DEGRADED** |
| Redis 通、key 没了 | `stockValue == null` → `return null`，**静默跳过该活动** | 看不到差异 | `ping` 仍是通的 → `status=UP`、**全绿但什么都没检查** |

两张注意点：

- 三个指标更新都写在 `reconcileAll()` **之后**，异常时 `rounds` 不涨、`lastRunAt` 卡住。
  `@Scheduled` 默认吞异常进日志，进程不退出，下一轮继续试。
- 熔断目前只兜「慢」（超时），不兜「断」：`compensateMissingOrders()` 只 catch
  `SeckillOrderTimeoutException`，连接类异常会直接冒泡，`recordFailure()` 不会被调用。

恢复后下一轮自动补齐（三层幂等），不需要人工补数据。值班别只看 `status`：

```bash
curl -s localhost:8091/job/health | python -c \
  "import json,sys;d=json.load(sys.stdin);print(d['status'], d['reconcile'], d['consumer']['pendingNow'])"
```

更完整的推演见 `docs/第12期-MQ与定时任务独立进程.md`。

## 7. 现状 vs 文档（2026-12-21 已全部对齐：不再有待办项）

曾发现 `docs/deploy/STARTUP.md` 把 Redis 写成「登录锁定 / 限流 / JWT 黑名单 / 秒杀守卫」，
但当时代码里只有限流和秒杀两类。现在这些**都已真正实现**，文档与代码一致：

- 限流（`RateLimitService` + `ratelimit.lua`）
- 秒杀 Lua 预减与去重集合、抢购消息 Stream、对账/补偿读 `seckill:*`
- 登录失败锁定（`LoginGuardService`，`login:fail:*` / `login:lock:*`，见 `docs/登录防爆破改造.md`）
- token 撤销（两个进程各一份 `TokenGuardService`）：
  `jwt:blacklist:{jti}`（登出，TTL=剩余有效期）与
  `jwt:revokeBefore:{userType}:{userId}`（禁用/删除/重置密码/权限变更，毫秒时间点，TTL=30min+60s），
  见 `docs/token撤销与登出失效改造.md`；
- 双 token 续期：`jwt:refresh:{jti}`（值 `userType:userId:familyId`，一次性 `GETDEL` 轮换，TTL=7 天）与
  `jwt:refreshUser:{userType}:{userId}`（SET，`revokeAll` 一键清空），
  见 `docs/双token与refresh轮换改造.md`；
- refresh 复用检测：`jwt:refreshUsed:{jti}`（已消费留痕，TTL=7 天）与 `jwt:refreshFamily:{familyId}`
  （同一次登录的整族票），旧票重放 → 撤销整族 + `revokeAll`；
- 图形验证码：`captcha:{captchaId}` = 4 位明文（TTL=120s，一次性 `GETDEL`），`auth.captcha` / `member.captcha` 签发；
- IP 维度登录限流：`login:ipRate:{ip}`（60s 固定窗口，默认 30 次/分钟）、
  `login:fail:ip:{ip}` / `login:lock:ip:{ip}`（窗口内失败默认 15 次封禁该 IP）；
  见 `docs/refresh复用检测与登录防护改造.md`；
- 验证码发图频控：`login:captchaRate:{ip}`（60s 固定窗口，默认 60 次/分钟，与登录速率分开计数），
  见 `docs/自助改密与验证码频控改造.md`；
- 用户维度限流：`rate:user:{userId}:{serviceCode}` / `rate:user:anon-{ip}:{serviceCode}`
  （Hash `{tokens, ts}`，Redis Lua 令牌桶，TTL 3600s，fail-open），见 `docs/用户维度限流改造.md`；
- 设备维度限流：`rate:device:{deviceId}:{serviceCode}`（X-Device-Id 前端持久化，非法/缺失退化为 `ip-{ip}`，
  TTL 3600s，fail-open），见 `docs/A01归属覆盖与设备限流及响应脱敏改造.md` §二
- `mall-system-server` 也真正用上了 Redis（登录锁定 + token 撤销），不再是「配了没用」

**另一处同类错位**（本次未改，属于安全文档体系）：`docs/M2_CHECKLIST.md` 第 ② 项标「已验收」，
指向 `security/SecurityStore.java`、`cmd/system/LogoutCmd.java`、`RequestSignFilter.java`、`RateLimiter.java`——
这些文件在 `mall-pro-learn/backend/` 下都不存在，只在本体 `mall-pro/backend/src/main/java/com/mallpro/` 里。
`docs/FEATURE_STATUS.md` 的「M2 24 项全 PASS」和 `docs/SECURITY_HARDENING.md` 的 M2 清单同源，
同样是本体的验收结论抄进了学习版。这些文档要改成「本体已验收 / 学习版待做」分开写，或明确标注引用来源。

## 8. 文件速查

| 文件（相对仓库根） | 作用 |
|---|---|
| `backend/mall-server/src/main/resources/seckill.lua` | 原子预减 + 幂等，返回 1/0/-1 |
| `backend/mall-server/src/main/resources/seckill_compensate.lua` | XADD 失败后原子回补 |
| `backend/mall-server/src/main/resources/ratelimit.lua` | 令牌桶 Hash 读写 |
| `backend/mall-server/.../service/SeckillService.java` | 加载脚本、预热、执行预减、回补 |
| `backend/mall-server/.../service/RateLimitService.java` | 令牌桶入口 |
| `backend/mall-server/.../cmd/seckill/SeckillCmd.java` | 限流 → 预减 → XADD 的编排 |
| `backend/mall-server/.../cmd/seckill/SeckillActivityDetailCmd.java` | 读库存与 `joined` 给前端 |
| `backend/mall-server/.../mq/SeckillMqProducer.java` | 建消费组 + XADD（唯一生产者） |
| `backend/mall-job-server/.../config/SeckillMqConfig.java` | Stream 监听容器参数 |
| `backend/mall-job-server/.../mq/SeckillStreamRegistry.java` | 任务侧建组与 key 契约 |
| `backend/mall-job-server/.../mq/SeckillOrderConsumer.java` | XREADGROUP 消费 + ACK |
| `backend/mall-job-server/.../service/SeckillReconcileService.java` | 60s 对账读 Redis 与 MySQL |
| `backend/mall-job-server/.../service/SeckillCompensateService.java` | 120s 补单 + XCLAIM 重放 |
| `backend/mall-job-server/.../service/SeckillRedisKeys.java` | 任务侧 key 前缀常量 |
| `backend/mall-job-server/.../web/JobHealthController.java` | ping / XPENDING 自检 |
