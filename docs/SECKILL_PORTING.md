# mini-mall 秒杀五件套 → mall-pro 移植清单

> 目标：把 mini-mall 里**已经压测验证过**的五件套搬进 mall-pro，作为阶段五的"可验证基线"。
> 定位：本文是**移植对照表 + 改造点清单**，不是完整代码。按陪练方式，骨架自己写、我帮你验证。
> 与 `SECKILL_DESIGN.md` 的关系见第 6 节：那篇是生产级重型方案（Redisson + RabbitMQ + k6），
> 本文是轻量级教学基线（手写锁 + Lua + Python 压测）。两者不冲突，先跑通本文再演进到那篇。

---

## 1. 五件套是什么（mini-mall 里已验证的版本）

| # | 能力 | 核心文件 | 已验证结论 |
|---|---|---|---|
| 1 | 原子扣减 | `GoodsDao.decreaseSafe()` | `UPDATE ... WHERE stock > 0`，40 并发不超卖 |
| 2 | 幂等一人一单 | `schema.sql` 的 `uk_order_seckill` + `SeckillBmo` 先建订单后扣库存 | 跨 2 实例 10 并发，1 成功 9 拦截 |
| 3 | Redis 分布式锁 + 看门狗 | `RedisLock.java` | TTL=2s 持锁 5s 不丢锁，跨 JVM 仍互斥 |
| 4 | Redis 全局令牌桶 | `RedisRateLimiter.java` | 双实例共放 3 单（本地桶会放到 5 单） |
| 5 | 并发压测脚本 | `benchmark_seckill.py` | 五版本对比，输出 Markdown 报告 |

**实测数据（2 实例 × 40 并发 × 库存 5）**

| 版本 | 成功 | 最终库存 | 超卖 | 平均耗时 |
| --- | ---: | ---: | ---: | ---: |
| 无锁先查后减 | 24 | -19 | 19 | 103 ms |
| 原子减库存 | 5 | 0 | 0 | 33 ms |
| 本地令牌桶 | 5 | 0 | 0 | 29 ms |
| Redis 锁 + 看门狗 | 5 | 0 | 0 | 966 ms |
| Redis 全局令牌桶 | 3 | 2 | 0 | 27 ms |

---

## 2. 两个项目的关键差异（移植前必须知道）

| 维度 | mini-mall | mall-pro | 移植影响 |
|---|---|---|---|
| 数据库 | H2 内存库，单实例 | MySQL 8，双实例共享 | SQL 方言、`AUTO_INCREMENT`、唯一索引写法 |
| ORM | `JdbcTemplate` 手写 SQL | MyBatis-Plus `BaseMapper` | 原子更新改 `@Update` 或 `UpdateWrapper` |
| 用户标识 | `buyer` 字符串参数 | JWT 里的 `userId` + `tenantId` | 幂等键从 `goodsId:buyer` 改成 `tenantId:spuId:userId` |
| 租户 | 无 | **所有业务表带 tenant_id** | Redis key、锁 key、限流 key、SQL 全都要带 tenantId |
| 返回 | 纯文本 String | `R<T>` JSON | Cmd 返回 Object，不拼字符串 |
| 异常 | `CmdException` | `BizException`（带 code） | 全部替换 |
| 命令注解 | `com.mall.cmd.MiniCmd` | `com.mallpro.cmd.MiniCmd`（多了 `permission`） | 包名 + 权限标识 |
| 命令名 | `mall.seckill*` | 建议 `seckill.*` | 前端/压测脚本要改 |
| 入口 | `/app/{serviceCode}` 8081 | 同形式 8088，但**带 JWT 和权限校验** | 压测脚本要带 `Authorization` 头 |
| 事务 | `@Transactional` 在 BMO | 同 | 锁必须放事务外层（mini-mall 已踩过坑） |

---

## 3. 逐文件移植对照表

| mini-mall 源文件 | mall-pro 目标位置 | 改造点（重点） |
|---|---|---|
| `RedisLock.java` (124行) | `seckill/RedisLock.java` | ① 包名改 `com.mallpro.seckill`；② 日志里的 `【mini-mall】` 改 `【mall-pro】`；③ `StringRedisTemplate` 已在依赖里，直接注入；④ **锁 key 加 tenantId**：`seckill:lock:{tenantId}:goods:{spuId}`；⑤ 看门狗线程池、`@PreDestroy` 原样保留 |
| `RedisRateLimiter.java` (55行) | `seckill/RedisRateLimiter.java` | ① Lua 脚本一字不改（已经是原子的）；② **限流 key 加 tenantId**：`rate:seckill:{tenantId}:goods:{spuId}`；③ `PEXPIRE` 逻辑保留 |
| `RateLimiter.java` (42行) | `seckill/LocalRateLimiter.java` | 仅作为"本地桶失效"的对照演示保留，正式版不用它。建议在注释里标明"多实例下放行量翻倍" |
| `dao/GoodsDao.java` | `mapper/GoodsSpuMapper.java` + `seckill/SeckillStockDao.java` | ① `decreaseSafe` 改成 `@Update("UPDATE goods_spu SET stock=stock-1 WHERE id=#{id} AND stock>0 AND tenant_id=#{tenantId}")`；② 注意 **MP 租户插件会自动拼 tenant_id**，手写时别重复；③ `decreaseUnsafe` 保留 50ms sleep 用于演示超卖 |
| `bmo/SeckillBmo.java` | `seckill/SeckillBmo.java` | ① `CmdException` → `BizException`；② 顺序仍是**先建订单（唯一索引幂等）→ 再扣库存**，别改回去；③ `DuplicateKeyException` 捕获不变；④ `createSeckill` 的幂等键生成规则改带 tenantId |
| `cmd/SeckillUnsafeCmd.java` | `cmd/seckill/SeckillUnsafeCmd.java` | `@MiniCmd(serviceCode="seckill.unsafe", permission="seckill:config:list")`；`buyer` 参数删掉，改从 `UserContext.getUserId()` 取 |
| `cmd/SeckillCmd.java` | `cmd/seckill/SeckillCmd.java` | 同上，安全版 `seckill.buy` |
| `cmd/SeckillLimitedCmd.java` | `cmd/seckill/SeckillLocalLimitCmd.java` | 本地令牌桶对照版，`permission` 同上 |
| `cmd/RedisLimitSeckillCmd.java` | `cmd/seckill/SeckillRedisLimitCmd.java` | key 拼接带 `TenantContext.get()` |
| `cmd/RedisLockSeckillCmd.java` | `cmd/seckill/SeckillRedisLockCmd.java` | ① `CmdException` → `BizException`；② `checkRange` 可换成 `BaseCmd` 里已有的工具；③ 锁 key 带 tenantId；④ `ttl`/`holdMs` 演示参数保留，用于验证看门狗 |
| `cmd/ResetCmd.java` | `cmd/seckill/SeckillResetCmd.java` | ① 清 Redis 时 `rate:seckill:*` 要覆盖新前缀；② **加 `permission="seckill:config:list"`**，别让压测接口裸奔；③ 生产用 SCAN 不用 KEYS |
| `benchmark_seckill.py` (246行) | `docs/loadtest/seckill_bench.py` | ① `--base-url` 默认改 `http://localhost:8088`；② 所有请求加 `Authorization: Bearer <token>`（先调 `auth.login` 拿）；③ `VERSIONS` 映射改成 `seckill.*` 命令名；④ 结果解析从纯文本改成 `R<T>` 的 `code`/`data`；⑤ `mall.reset` → `seckill.reset` 且带 token |

---

## 4. 数据库：mall-pro 已经具备的条件

`schema.sql` 里 `trade_order` 已有 `uk_seckill_key (seckill_key)` 唯一索引，`goods_spu` 已有 `stock`。
**幂等键和库存字段都不用改表结构**，这是当初设计时就留好的坑位。

但有两处要确认：

```sql
-- 1. 幂等键建议带上 tenantId，避免不同租户同一 spuId+userId 互相误拦
--    生成规则：tenantId + ":" + spuId + ":" + userId
--    mini-mall 是 goodsId + ":" + buyer
-- 2. 秒杀活动表（如果按 SECKILL_DESIGN.md 演进）要新建 seckill_activity，
--    带 tenant_id；纯五件套基线阶段可以不建，直接用 goods_spu.stock 演示
```

> 注意：`uk_seckill_key` 是**全局唯一**而不是 `(tenant_id, seckill_key)` 联合唯一。
> 只要键里带 tenantId 就没问题；如果忘了带，跨租户会误判"已抢过"。这是移植时最容易漏的一处。

---

## 5. 验证清单（移植完照这个跑）

| 步骤 | 命令 / 操作 | 期望 |
|---|---|---|
| 1 | `auth.login` 拿 admin token | 200，返回 6 个权限 |
| 2 | `seckill.reset` 带 token | 200，库存回 5、令牌清空 |
| 3 | 单实例 40 并发跑五版本 | 无锁版超卖、其余 0 超卖 |
| 4 | 起第二个实例 8089 连同一个 MySQL | 两实例共享库存 |
| 5 | 双实例 40 并发 | 本地桶放行量翻倍、Redis 全局桶仍只放 3 |
| 6 | `seckill.redisLock?ttl=2&holdMs=5000` | 持锁 5 秒仍成功，Redis 无锁残留 |
| 7 | 同一 userId 10 并发（跨实例） | 1 成功 9 拦截，订单表 1 条 |
| 8 | shopadmin 登录调 `seckill.*` | 有 `seckill:config:list` 权限 → 200；调系统管理命令 → 403 |
| 9 | 换租户插入一条商品 | 另一租户的 token 查不到它（验证租户插件生效） |

---

## 6. 与 `SECKILL_DESIGN.md` 的关系：分两阶段，不要混着做

| | 本文（五件套基线） | SECKILL_DESIGN.md（生产级） |
|---|---|---|
| 库存扣减 | DB `UPDATE ... WHERE stock>0` | Redis Lua `DECR` 预扣 + MQ 异步落库 |
| 锁 | 手写 `SET NX EX` + 看门狗 | Redisson `RLock`（自带 watchDog） |
| 限流 | Redis Hash + Lua 令牌桶 | 滑动窗口计数 Lua |
| 下单 | 同步事务 | RabbitMQ 削峰 + 延迟关单 |
| 订单号 | 自增 ID | 雪花 ID |
| 压测 | Python 标准库脚本 | k6，5000 QPS |
| 依赖 | 只需现有 Redis | 新增 Redisson + AMQP |
| 适合 | **学习 / 面试讲清楚每个并发坑** | 简历上写"高并发秒杀" |

**建议路线**：先按本文把五件套搬过来、压测报告跑出来（每个坑都有实测数据支撑），
再按 `SECKILL_DESIGN.md` 把 Redis 预扣和 MQ 加上去。这样两版数据放一起对比，
面试时能讲出"为什么从同步事务演进到异步削峰"，比只背一套架构有说服力得多。

对应到 `mall-pro-learn`：你已经实现了 MQ 版（`SeckillService` / `SeckillMqProducer` 等），
五件套正好可以作为**对照组**——同一套表结构、两种实现，压测数据直接比。

---

## 7. 移植时最容易踩的 5 个坑

1. **租户维度漏进 Redis key**：mini-mall 是单租户，key 里只有 goodsId；mall-pro 必须在
   `rate:seckill:` / `seckill:lock:` / 幂等键里都加 tenantId，否则跨租户串数据。
2. **MP 租户插件重复拼条件**：插件会自动给 SQL 加 `tenant_id=?`，手写 `@Update` 时
   如果又写了一遍，MySQL 不报错但逻辑冗余；跨租户的查询要用 `@InterceptorIgnore` 显式关闭。
3. **锁放事务内部**：mini-mall 踩过"超卖 101"的坑，锁必须在 Cmd 层包住 BMO 事务。
4. **权限校验假生效**：JWT 过滤器必须把 `permissions`/`roles` 塞进 `LoginUser`，
   否则 `AppController` 里的 `hasPermission()` 永远 false（本期已修，见 `MULTI_TENANT_NOTES.md`）。
5. **异步线程读不到 ThreadLocal**：审计监听器、MQ 消费者、看门狗线程都要靠
   "上下文快照"传 tenantId，不能直接在线程里读 `TenantContext`。

---

## 附：mini-mall 源文件绝对路径（方便对照阅读）

```
D:\file_java\mini-mall\src\main\java\com\mall\RedisLock.java
D:\file_java\mini-mall\src\main\java\com\mall\RedisRateLimiter.java
D:\file_java\mini-mall\src\main\java\com\mall\RateLimiter.java
D:\file_java\mini-mall\src\main\java\com\mall\bmo\SeckillBmo.java
D:\file_java\mini-mall\src\main\java\com\mall\dao\GoodsDao.java
D:\file_java\mini-mall\src\main\java\com\mall\cmd\Seckill*.java
D:\file_java\mini-mall\src\main\java\com\mall\cmd\Redis*SeckillCmd.java
D:\file_java\mini-mall\src\main\java\com\mall\cmd\ResetCmd.java
D:\file_java\mini-mall\benchmark_seckill.py
```
