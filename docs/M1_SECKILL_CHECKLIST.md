# M1 秒杀域落地检查表（业务功能）

> 整理日期：2026-12-03
> 对应：`SECURITY_HARDENING.md` §5-M1（随每个功能顺手做的 7 条检查表）
> 原则：**M1 不是独立任务，是每个新 Cmd 自带的属性**。本轮用「秒杀域」当载体，5 个新 Cmd
> 逐个把 7 条检查表焊进去；沿用 `M2_CHECKLIST.md` 的模板：建记录 → 实现 → 编译 →
> 起实例真实验收 → 清理 → 回填。
> **业务 Cmd 之外的既有代码零改动**：只新增类，外加 `BaseCmd` 补两个通用校验工具、
> 两个 Mapper 加物理删除方法、`RedisKeys` 登记一个前缀、`application*.yml` 加秒杀开关。

---

## 0. 检查表（7 条逐条落地）

| # | 检查项 | 本轮落点 | 状态 |
|---|---|---|---|
| ① | `validate()` 覆盖所有入参的类型 / 范围 / 枚举 | `requirePositive` / `requirePageNo` / `requirePageSize` / `requireText(正则)` / **新增** `requireMoney`（金额白名单）/ **新增** `requireDateTime`（固定格式） | 已验收 |
| ② | 涉及订单 / 地址 / 购物车：强制 `user_id = 当前用户` | `seckill.buy` 的 `userId` 只取 `UserContext`，幂等键里带 userId；`seckill.reset` 的删除前缀带 tenantId，租户插件额外拼 `tenant_id` | 已验收 |
| ③ | 金额取数据库价，不读 params 里的 `price` | 下单实付只取 `seckill_activity.seckill_price`；`price`/`amount` 已被 M0 闸门拒收。配置接口的 `seckillPrice` 是**写库价**，与下单读价是两回事 | 已验收 |
| ④ | 写操作有幂等键 | `uk_seckill_key`：`sk:{tenantId}:{activityId}:{userId}`，一人一单 + 网络重试幂等二合一；配置接口靠 `uk_tenant_spu` | 已验收 |
| ⑤ | 状态流转符合状态机 | 新增 `ActivityStateMachine`（未开始 / 进行中 / 已结束 / 已停用），订单初始态复用 `OrderStateMachine.CREATED`；Cmd 里不散落时间窗判断 | 已验收 |
| ⑥ | `@MiniCmd(permission=...)` 已声明 | 5 个 Cmd 全部声明，按语义复用 seed 里已有权限，不改线上权限数据 | 已验收 |
| ⑦ | 响应里手机号等字段已脱敏 | 5 个 Cmd 统一 `view`/`LinkedHashMap`，不含 `tenantId` / `userId` / `seckillKey` / `deleted` | 已验收 |

---

## 1. 秒杀请求链

```
前端 Config.vue → call() 自动带 JWT + M2 签名 + X-Device-Id
   ↓
① TraceIdFilter / ② ContextPropagationFilter       M0 / M2
③ RateLimitFilter       M2-③  压测时关掉，否则先被 429 挡住
④ RequestSignFilter     M2-①  HMAC + timestamp + nonce（压测全程开启）
⑤ springSecurityFilterChain → JwtAuthFilter        M2-② 还原 userId / tenantId / 权限
   ↓
AppController 统一入口：参数闸门 → 登录校验 → 权限校验 → validate() → doCmd()
   ↓
seckill.buy
   ├─ ActivityStateMachine.requireRunning()        M1-⑤
   ├─ SeckillStockGuard.tryDeduct()  Redis Lua     ① 可降级挡板（削峰，非真相源）
   ├─ GoodsSpuMapper.deductStock()  DB 原子扣减    ② 唯一裁判，绝不超卖
   ├─ trade_order.insert(uk_seckill_key)           ③ 唯一索引幂等（一人一单）
   └─ finally 补偿 Redis 名额（DB 未真正消耗库存时）
```

---

## 2. 三层并发防线（对应 mini-mall 五件套的正式版）

| 层 | 机制 | 失败时的行为 | 为什么需要 |
|---|---|---|---|
| ① Redis Lua 挡板 | `mall:seckill:stock:{t}:{a}` 原子 `GET + 判定 + DECR` | key 不存在 / Redis 抖动 → 返回 -1 降级，直接走 DB | 明确「已抢完」后不再打 DB，削峰；**不是**库存真相源 |
| ② DB 原子扣减 | `UPDATE goods_spu SET stock=stock-1 WHERE stock>=1` | 返回 0 → 409 库存不足 | 挡板失效时仍保证不超卖（呼应 M2 的 fail-open/fail-closed 降级经验） |
| ③ 唯一索引幂等 | `trade_order.uk_seckill_key` | `DuplicateKeyException` → 还库存 + 返回原订单 | 一人一单 + 跨实例并发只成 1 单 |

**与 mini-mall 的差异**：mini-mall 的 `buyer` 是请求参数，随便传就能模拟多用户；
mall-pro 的 `userId` 来自 JWT，所以压测要预先准备测试账号（见 §5）。

**为什么不做「Redis 预扣 + MQ 异步落库」**：那是 `SECKILL_PORTING.md` §6 的生产级方案，
会引入 Redis/DB 一致性、可靠消息、对账补偿三套复杂度。本轮是 M1 检查表载体，
保持「DB 为唯一真相源」，把并发坑讲清楚即可；演进路线见 §7。

---

## 3. 幂等键与租户（SECKILL_PORTING.md §4 的两个坑）

- 幂等键 `sk:{tenantId}:{activityId}:{userId}` **首段带 tenantId**。
  `uk_seckill_key` 是全局唯一（不是 `(tenant_id, seckill_key)` 联合唯一），
  忘了带 tenantId 会让不同租户互相误判「已抢过」。
- Redis 挡板 key、删除前缀同样带 tenantId；SQL 侧的 `tenant_id` 一律交给
  `TenantLineInnerInterceptor` 自动拼（M1 已实测该插件连 INSERT 都补）。

**踩坑：逻辑删除会占死唯一索引**。全局配了 `logic-delete-field: deleted`，
`deleteById` 只把 `deleted` 置 1、行还在表里，`uk_seckill_key` 仍被占用 ——
压测复位后同一用户再抢会永远返回「已抢过」。所以 `seckill.reset` 走两个
**物理删除**方法（`physicalDeleteBySeckillPrefix` / `physicalDeleteByOrderId`），
且只删 `state=1000` 待支付的秒杀订单，已支付的真实交易一律不动。

---

## 4. 逐 Cmd 对照表

| Cmd | permission | ① validate | ② 归属 | ③ 定价 | ④ 幂等 | ⑤ 状态机 | ⑦ 脱敏 |
|---|---|---|---|---|---|---|---|
| `seckill.activity.list` | `goods:list` | pageNo/pageSize 封顶 | 租户插件 | 读库展示 | 读操作 | `of()` 推导 state | 无内部字段 |
| `seckill.activity.detail` | `goods:list` | activityId 正整数 | 租户插件 + 404 不区分 | 读库 | 读操作 | `of()` + `canBuy` | 无内部字段 |
| `seckill.activity.create` | `seckill:config:list` | 5 参全覆盖 + 金额白名单 | 租户插件补 INSERT | 写库价 ≤ 原价 | `uk_tenant_spu` | `of()` | 无内部字段 |
| `seckill.buy` | `order:list` | activityId 正整数 | userId 取上下文 | 实付取活动表 | `uk_seckill_key` | 双状态机 | 统一 `view()` |
| `seckill.reset` | `seckill:config:list` + 开关 | activityId 正整数 | 前缀带 tenantId | — | 物理删释放键 | 只复位 1000 | 无内部字段 |

> 权限复用说明：`data.sql` 里商户管理员（role 2）已有 `goods:list` / `order:list` /
> `seckill:config:list`，按语义借用即可，**不改线上权限数据**。
> 生产应拆出 `seckill:buy` / `seckill:activity:create` 等细粒度标识。

---

## 5. 验收准备

- 后端实例另起 **8090**（8088 旧实例不动），启动参数加
  `--mall.ratelimit.enabled=false`（压测用，签名与 nonce 全程开启）。
- 压测账号（验收前用 mysql 插入，验收后删除）：
  `bench_u1` ~ `bench_u6`，`tenant_id=1`，密码 BCrypt 同 `123456`，
  关联 `sys_user_role(tenant_id=1, role_id=2)` 以获得 `order:list` 权限。
- 压测脚本：`docs/loadtest/seckill_bench.py`（Python 标准库，复刻 M2 签名算法）。

---

## 6. 验收环境与方式

- 编译：`mvn -q -DskipTests compile` exit 0；前端 `vite build` exit 0（1688 模块，
  秒杀页产物 `Config-*.js`）。
- 实例：**8090**（HTTP，`--mall.ratelimit.enabled=false`，M2 签名 / nonce 全程开启）、
  **8092**（`--mall.seckill.reset-enabled=false`，验证生产开关）；**8088 旧实例未动**。
- 基础验收：`backend/target/m1_seckill_verify.py`（20 项，临时产物已删除），
  复用 `seckill_bench.py` 的签名 Client 走真实 M2 链路。
- 补充边界：`backend/target/m1_extra_verify.py`（4 项，临时产物已删除）——
  M1 普通下单并发重提 / 挡板降级 DB 兜底 / M2 防重放回归 / 复位开关。
- 并发压测：`docs/loadtest/seckill_bench.py` → 报告 `docs/loadtest/seckill-report.md`。

---

## 7. 本轮明确不做（避免膨胀）

- **一人 N 件限购**：当前 `limit_per_user` 固定 1，字段预留。做 N>1 需要
  Redis 计数 + DB 计数双保险，还要处理计数成功但落单失败的补偿，属独立一轮。
- 独立活动库存列 / Redis 预扣 + MQ 削峰 / 雪花订单号（`SECKILL_PORTING.md` §6 生产级）
- 订单超时未支付自动关单（三架马车的定时任务，在 `mall-pro-learn` 里是成品）
- 秒杀资格预约、验证码、排队号
- 前端其他占位页（商品 / 订单 / 系统管理仍是占位，本轮只把秒杀页做成真实页面）

---

## 8. 验收结果（2026-12-03 实测）

**基础功能 20/20 PASS**：未登录 401；登录拿到 token；活动列表三态（RUNNING / NOT_STARTED /
ENDED）；详情 `seckillPrice=599` / `originalPrice=1000` / `canBuy=true`；不存在的活动统一 404；
塞 `tenantId=2` → 400；无签名头 → HTTP 401；未开始 / 已结束活动 → 409；创建活动成功、
同商品重复创建 → 409、秒杀价高于原价 → 400、结束早于开始 → 400；抢购实付 599 且响应无
`userId`/`seckillKey`/`tenantId`；重复抢 `repeated=true`；商户调 `system.user.list` → 403；
未知命令 404 无堆栈；内部调用 tenant=2 看不到 tenant=1 的活动（0 条）；伪造内部头 → 403；
`seckill.reset` 复位成功（清 1 单、还 1 件库存）。

**补充边界 4/4 PASS**：
- M1 普通下单同一 `requestNo` 10 并发 → 10 个 200、返回**同一 orderId**、无 500；
- 清掉 `mall:seckill:stock:1:1` 挡板 key 后 6 并发 → 恰好按 DB 当前库存放行
  （4 成功 + 2「库存不足(DB)」），**挡板降级后 DB 仍是最终裁判，不超卖**；
- 同一 nonce 连打两次 → 首次 200、重放 401（M2 防重放未被破坏）；
- 8092 实例 `--mall.seckill.reset-enabled=false` → `seckill.reset` 返回
  `404 命令不存在`，同时 `seckill.activity.list` 仍正常返回 3 条。

**并发压测**（6 个测试用户，userId 来自 JWT；报告见 `seckill-report.md`）：

| 场景 | 结果 | 剩余库存 |
|---|---|---:|
| 多用户 6 并发抢库存 5 | 5 抢购成功 + 1「已抢完(挡板)」，**0 超卖**，平均 86ms | 0 |
| 复位后同一用户 10 并发 | 1 抢购成功 + 5 幂等命中 + 4「已抢完(挡板)」，**只成 1 单**，平均 101ms | 4 |
| 未开始 / 已结束活动 | 均 409 状态拒绝 | — |
| 清理复位后 | 订单物理删除、库存恢复 | 5 |

### 途中修掉的真实问题

1. **【核心】RR 快照读导致幂等回查失败**：首次压测场景 2 有 4 个请求返回
   `500 幂等键冲突但订单不存在`。根因是 MySQL 默认 `REPEATABLE READ` 下，事务开头的
   `selectById(活动)` 就建立了 ReadView，之后撞 `uk_seckill_key` 时那条普通 `SELECT`
   看不到「另一个并发事务刚提交」的订单（InnoDB 唯一键冲突会让冲突事务等对方提交后才报错，
   所以数据其实已在，只是快照读不到）。
   **修复**：`SeckillBuyCmd` 与 M1 的 `OrderCreateCmd` 一并改成
   `@Transactional(isolation = Isolation.READ_COMMITTED)`，每条语句重建视图即可读回原订单，
   且 RC 减少 gap lock 更适合秒杀。复测：4 个 500 → 5 个幂等命中，无错误。
   > 这正是 M1 顺序重提（第二次请求时第一次已提交）测不出来的并发竞态，压测才暴露。
2. **逻辑删除占死唯一索引**：全局 `logic-delete-field=deleted` 让 `deleteById` 只置
   `deleted=1`，`uk_seckill_key` 仍被占用，复位后同一用户永远「已抢过」。
   改为两个 `@Delete` 物理删除方法，且只删 `state=1000` 待支付订单。
3. **压测脚本流程缺陷**：场景 1 抢光库存后场景 2 会被挡板全挡、测不到幂等。
   改为每个并发场景前独立 `seckill.reset`，最后再复位一次清理产物。
4. **验收脚本自身两处**：固定 nonce 撞上一轮 5 分钟 TTL（改随机）、
   场景 B 期望值没算上 A 阶段普通订单占用的 1 件库存（改成动态读 DB 库存）。
5. **前端时间展示**：`LocalDateTime` 序列化成 ISO（带 `T`），前端加 `fmtShow()`
   做展示格式化，不改后端 Jackson 配置（避免影响 M1 订单等既有响应）。

### 环境清理

8090 / 8092 实例已停；测试订单、明细、购物车、压测账号、id>3 的活动全部删除；
库存恢复 `1:5, 2:3, 3:20, 4:10`；Redis 压测 key 清掉 70 个
（`mall:seckill:*` / nonce / rate / event / login:*，`mall:refresh:*` 按惯例保留——注：2026-12-21 订正，双 token 后 refresh / 黑名单键前缀已统一为 `jwt:refresh*` / `jwt:blacklist:*`，
本条为当时历史键名；不影响已有会话）；两个临时验收脚本已删除；**8088 旧实例未动**。
按惯例未回写 `SECURITY_HARDENING.md` 的状态。

### 跨 JVM 压测（2026-12-03 补充，已实跑）

起 **8090 / 8091 两个 JVM**，连同一 MySQL + Redis，压测脚本加 `--base-urls` 轮询分发
（报告 `docs/loadtest/seckill-report-dual.md`，含每个实例承接的请求数）：

| 场景 | 结果 | 结论 |
|---|---|---|
| 6 用户并发抢库存 5 | 5 成功 + 1「已抢完(挡板)」，库存 0 | **跨 JVM 仍 0 超卖**，平均 47ms |
| 复位后同一用户 10 并发 | 1 成功 + 4 幂等命中 + 5 挡板拒绝 | **跨 JVM 仍只成 1 单**，平均 85ms |
| 请求分发 | 8090 承接 11 次 / 8091 承接 22 次 | 确实打到两个进程，Redis 挡板是全局共享的 |

这补齐了 mini-mall 五大压测对照里最关键的一维：**本地令牌桶双实例放行翻倍、
Redis 全局令牌桶不翻倍**；mall-pro 的 Redis Lua 挡板 + DB 唯一索引在双 JVM 下同样成立。

> 小坑：种子活动的时间窗是「初始化时刻 ± N 小时」算出来的，实例跑久了
> 「未开始」活动会自然过期成「已结束」。再次压测前刷新活动 2 的 `start_time/end_time`
> 到未来即可（本轮已刷新，场景 3 复验通过）。

### 未实跑（诚实标注）

- 完整激活 `prod` profile（需真实证书 + 全套无默认值环境变量），本轮只验证了其中
  `reset-enabled=false` 这一个开关的效果；
- 一人 N 件限购、Redis 预扣 + MQ 削峰（§7）。
