# refresh 复用检测（reuse-detection）+ 验证码 + IP 维度登录限流（2026-12-21）

> 承接 `docs/双token与refresh轮换改造.md` §8「后续」里的两条：
> ① 旧 refresh 复用只是 401，没做整族撤销；② 登录只有账号维度计数锁定，没有验证码、没有 IP 维度限流。
> 本次一次补齐，两个进程（8090 后台 / 8089 业主）同构。

## 1. refresh reuse-detection：旧 refresh 复用 → 自动撤销整族

### 1.1 威胁模型

双 token 轮换下，每次 refresh 都是一次性票（`GETDEL`）。如果旧票 R1 被消费后又出现，
只有两种可能：

- 攻击者偷到了 R1 并抢先/事后重放（令牌泄露）；
- 客户端没存住新票（异常重试），或并发双刷输掉的那一方。

无论哪种，**服务端都无法分辨「谁是合法持有人」**，只能按最坏情况止损：令牌可能已泄露。

### 1.2 改之前为什么不够

旧实现里 `jwt:refresh:{jti}` 被 `GETDEL` 后不留痕，R1 再出现只能得到 401「登录已失效」：
**只拒绝了这一张旧票，但同一次登录轮换出来的新票（R1→R2，R2 还在有效期）照样能用**。
若攻击者已经拿到 R2，防守方毫无察觉，R2 可以继续续命 7 天。

### 1.3 改成了什么：令牌族（family）+ 使用留痕（used）

| Redis key | 值 | TTL | 作用 |
|---|---|---|---|
| `jwt:refresh:{jti}` | `"{userType}:{userId}:{familyId}"` | refresh 有效期（7 天） | 有效票，消费即 `GETDEL` 删除（**值从两段变三段**，多了族号） |
| `jwt:refreshUser:{userType}:{userId}` | SET of jti | 7 天 + 60s | 用户全部有效票索引，`revokeAllRefresh` 一键清 |
| `jwt:refreshUsed:{jti}` | `familyId`（老数据无族号为 `legacy`） | 7 天 | **使用留痕**：票被正常消费后写一条，之后同 jti 再出现即可判定「复用」 |
| `jwt:refreshFamily:{familyId}` | SET of jti | 7 天 + 60s | **令牌族**：同一次登录轮换出来的整条链（R1、R2、R3…） |

族号在**登录时新开**（`UUID`），**轮换时继承**（新票续用刚消费那张旧票的 `familyId`）。
所以「一次登录 = 一个族」，多设备登录各自一族；同族内任意一张旧票被重放，整族连坐。

### 1.4 判定流程（`TokenGuardService.consumeRefresh`）

```
refreshToken 进来
 ├─ 预检 isRefreshActive(jti) 失败
 │    ├─ detectReuse(jti)：jwt:refreshUsed:{jti} 命中？
 │    │      ├─ 命中 → 复用检测！
 │    │      └─ 未命中 → 普通失效（过期 / 登出撤销 / revokeAll）→ 401 登录已失效
 │    └─ 状态复核（账号/租户）通过后进入消费
 ├─ 消费 consumeRefresh(jti)（GETDEL）
 │    ├─ 取到值且归属正确 → 写 jwt:refreshUsed:{jti} 留痕 → OK(familyId)
 │    ├─ 取不到值 + used 留痕命中 → 复用检测！
 │    └─ 取不到值 + 无留痕 → INVALID → 401 登录已失效
 └─ 复用检测命中 → handleReuse(familyId)
       ① revokeFamily：删族内所有 jti 的 jwt:refresh + jwt:refreshUsed，删族集合
       ② revokeAll(userType, userId)：写 revokeBefore（当前 access 立即失效）+ 清该用户全部 refresh
       → 401「检测到刷新令牌被重复使用，已撤销全部登录会话，请重新登录」
```

设计要点：

1. **预检失败也要分复用/普通失效**：不能简单 `if (!isRefreshActive) 401`，否则旧票复用永远
   走不到留痕判断，复用检测形同虚设。`RefreshCmd` / `MemberRefreshCmd` 预检失败先调
   `detectReuse`，消费返回 `REUSED` 再兜一次（并发窗口）。
2. **`revokeAll` 而不是只删族**：族内 refresh 删干净只保住「续期链」，攻击者手里的 access
   还有最多 30 分钟；写 `revokeBefore` 让 access 立刻作废，保守但彻底。代价是该用户其它
   设备也一起下线（提示重新登录），这是「疑似泄露」场景下的合理取舍。
3. **登出不是复用**：`revokeRefresh` 只删 `jwt:refresh:{jti}`，不写 `used` 留痕。登出后再拿旧
   refresh 来换 → 普通失效文案，不触发整族撤销、不误伤同用户其它设备。
4. **老数据兼容**：上线前已签发的 refresh 值是两段 `"{userType}:{userId}"`（没有 familyId）。
   `consumeRefresh` 对两段值按 `familyId=null` 处理（正常消费、正常轮换，新票开新族）；
   复用命中 `legacy` 时只做 `revokeAll`，不按族删。无需清 Redis 迁移。
5. **一次性 + 复用检测的两步非原子**：`GETDEL` 与写 `used` 之间是微秒级窗口，极端并发下
   重放方可能读到「无值且无留痕」→ 落到普通失效 401（仍然被拒，只是文案不同、不触发整族撤销）。
   租约内正常双刷（前端单飞已避免）也因此不会被误判为攻击。若要严格原子可把这三步改成 Lua。

### 1.5 接口与文案变化

`auth.refresh` / `member.refresh` 的错误响应新增一种：

| 情况 | code | msg |
|---|---|---|
| 旧 refresh（已消费过）再次出现 | 401 | 检测到刷新令牌被重复使用，已撤销全部登录会话，请重新登录 |
| 普通失效（过期 / 登出撤销 / 被 revokeAll / 伪造） | 401 | 登录已失效，请重新登录（不变） |

前端不用改：拦截器对 `auth.refresh` / `member.refresh` 的调用本就走裸 axios，拿到非 200 即
清本地并跳登录页（用户重新登录即可）。

## 2. 图形验证码（auth.captcha / member.captcha）

### 2.1 接口

| 命令 | 进程 | 匿名 | 返回 |
|---|---|---|---|
| `auth.captcha` | 8090 | 是 | `{ captchaId, image: "data:image/svg+xml;base64,...", expireIn: 120 }` |
| `member.captcha` | 8089 | 是 | 同上 |

- 4 位大写字符（去掉易混 `0/O/1/I/L`），明文只存服务端 Redis：`captcha:{captchaId}`，TTL 120s；
- 图片是**零依赖 SVG**（浅底 + 干扰线 + 噪点 + 逐字符随机旋转），服务端不需要字体/AWT 环境；
- 校验 `GETDEL` 一次性：无论对错，校验一次即作废；比对忽略大小写；
- 网关 `system-domain` 路由加 `/app/auth.captcha`；`AppController.MEMBER_ALLOWED` 加 `member.captcha`。

### 2.2 什么时候要求（自适应，不打扰正常用户）

```
账号维度失败次数 >= mall.captcha.required-after-failures（默认 2）→ 必须带 captchaId + captchaCode
前端每次登录都带（页面上就显示验证码）→ captchaId 存在就校验
```

- 正常用户：前端总带，每次都在校验；
- 脚本 / 老客户端：首次登录（失败 0 次）不带也能过，**一旦开始猜密码，第 3 次起就必须过验证码**；
- 缺验证码（required 但没带）：`400 请输入验证码`，**不累计失败次数**；
- 验证码错 / 过期：`400 验证码错误或已过期，请刷新后重试`，**记一次失败**（防拿一张图穷举答案），且该 captchaId 已作废。

### 2.3 前端接入（两端同构）

- 登录页 `Login.vue`：进页 `onMounted` 拉一张验证码 → `<img :src="captchaImage">`，输入框 + 点击图片刷新；
- 登录失败（`catch`）后自动换一张（一次性作废）；
- `api/auth.js` / `api/member.js` 新增 `captcha()` / `memberCaptcha()`，`login` / `memberLogin` 透传
  `captchaId`、`captchaCode`；`store/user.js` 的 login 同步透传；`codes.js` 同步 33 个服务码。

## 3. IP 维度登录限流（两个维度）

之前只有账号维度「连续错 N 次锁 M 分钟」。它能防「猜某一个账号」，防不住两种真实攻击：

- **扫号/撞库**：每个账号只试 2 次（永远不触发账号锁定），换几千个账号继续；
- **高频刷登录**：每次都要查库 + BCrypt（故意的慢哈希），大量请求把线程池和 CPU 打满。

### 3.1 客户端 IP 从哪来：`ClientIpContext`（mall-api 公共模块）

`Cmd` 只收 `Map<String,String>` 参数，没有 `HttpServletRequest`；IP 也绝不能由前端参数传（可伪造）。
所以由唯一入口 `AppController.dispatch()` 解析后放进 `ThreadLocal`，命令层只读，`finally` 清理：

```
X-Forwarded-For 最后一段（网关追加的真实对端；客户端伪造的前缀被忽略）
  → X-Real-IP → remoteAddr
```

- 为什么取**最后一段**：Spring Cloud Gateway 默认的 `XForwardedHeadersFilter` 会把真实对端
  追加到 XFF 末尾；取第一段等于信任客户端自己填的 `X-Forwarded-For: 1.2.3.4`，限流可被绕过。
- 实测经网关 48080 登录后 Redis 出现 `login:ipRate:0:0:0:0:0:0:0:1`，确认头已透传、末段即对端。
- 非 HTTP 入口（单元测试直接调 Cmd）拿不到 IP → IP 维度检查自动跳过，旧测试不受影响。

### 3.2 两条 IP 规则（都在 `LoginGuardService`）

| 规则 | Redis key | 默认阈值 | 触发后 |
|---|---|---|---|
| ① 速率：每请求都计数（成功也计） | `login:ipRate:{ip}`（固定 60s 窗口） | `ip-limit-per-minute: 30` | 429「操作过于频繁，请 1 分钟后再试」（在查库/BCrypt/验证码之前就挡） |
| ② 失败封禁：窗口内累计失败 | `login:fail:ip:{ip}` / `login:lock:ip:{ip}`（复用现有 fail/lock 机制，`dimension=ip`） | `ip-max-failures: 15`（窗口 10 分钟，锁 5 分钟，共用 `lock-minutes` / `fail-window-minutes`） | 429「当前网络登录失败次数过多，请稍后再试 / 请 N 分钟后再试」 |

关键取舍：

- **IP 失败计数「成功不清零」**：账号维度成功后 `clear()`，IP 维度只清账号不清 IP——
  否则攻击者拿一个自己的正常账号每猜几次就登录一次，就能把 IP 的失败账洗白。
- **IP 维度阈值更高**（15 vs 5）：同一出口 IP 后面可能是整栋楼/整个公司 NAT，账号维度严、IP 维度宽；
- **失败计数按维度分流**：`recordFailure` 里 `limitOf(dimension)` 决定阈值；`recordFail()` 同时记
  账号与 IP 两个维度，返回文案优先级：IP 封禁 > 账号锁定 > 普通失败文案（均防枚举）。
- **没有复用 `RateLimitService` 令牌桶**：令牌桶在 mall-server 有、system-server 没有且语义是
  「放行速率」；这里两个维度都落在 `LoginGuardService`，两进程一份同构逻辑，不引入 Lua 依赖。

### 3.3 配置（两进程 `application.yml`）

```yaml
mall:
  login:
    max-failures: 5            # 账号维度：连续失败 N 次锁
    lock-minutes: 5            # 锁定时长（账号 / IP 共用）
    fail-window-minutes: 10    # 失败计数窗口
    ip-limit-per-minute: 30    # IP 速率：每分钟登录请求上限（成功失败都计）
    ip-max-failures: 15        # IP 失败封禁：窗口内累计失败上限
  captcha:
    ttl-seconds: 120           # 验证码有效期（一次性 GETDEL）
    required-after-failures: 2 # 账号失败达到此次数后登录必须带验证码
```

### 3.4 登录请求的完整闸门顺序（auth.login / member.login 同构）

```
① IP 速率（login:ipRate:{ip}，每次请求 +1，超 30/min → 429 操作过于频繁）
② IP 封禁（login:lock:ip:{ip} → 429 当前网络登录失败次数过多）
③ 账号锁（login:lock:{dim}:{account} → 429 失败次数过多）
④ 验证码（required 或带了 captchaId → 校验；缺 400 请输入验证码；错 400 验证码错误或已过期 + 记失败）
⑤ 查库 + BCrypt 比对 → 失败记两个维度；成功只清账号维度
⑥ 状态 / 租户 / 签发 access+refresh
```

## 4. 文件清单

**公共（mall-api）**
- 新增 `common/ClientIpContext.java`（ThreadLocal + XFF 末段解析）
- `common/ServiceCodes.java`：新增 `AUTH_CAPTCHA = "auth.captcha"`、`MEMBER_CAPTCHA = "member.captcha"`（共 33 个）

**mall-system-server（8090）**
- 改 `service/TokenGuardService.java`：refresh 值加 `familyId`；新增 `jwt:refreshUsed` / `jwt:refreshFamily`；
  `consumeRefresh` 返回 `RefreshConsumeResult(OK/INVALID/REUSED, familyId)`；新增 `detectReuse` / `handleReuse` / `revokeFamily`
- 改 `cmd/system/RefreshCmd.java`：预检复用判定 + 消费结果分流 + 新 refresh 续同族 + `REUSE_MSG`
- 新增 `service/CaptchaService.java`、`cmd/system/CaptchaCmd.java`
- 改 `service/LoginGuardService.java`：`tryAcquireIp`、`limitOf(dimension)`、IP 速率/失败阈值配置
- 改 `cmd/system/LoginCmd.java`：IP 速率 → IP 封禁 → 账号锁 → 验证码 → 查库；`recordFail` 双维度记录
- 改 `config/AppController.java`：`dispatch` 入口写 `ClientIpContext`，`finally` 清理
- 改 `application.yml`：`mall.login.ip-*`、`mall.captcha.*`

**mall-server（8089）**：与 8090 同构的上述改动（`TokenGuardService` / `LoginGuardService` / `CaptchaService` /
`MemberRefreshCmd` / `MemberLoginCmd` / `AppController` / `application.yml`）+ 新增 `cmd/member/MemberCaptchaCmd.java`；
`AppController.MEMBER_ALLOWED` 加 `member.captcha`

**mall-gateway**：`application.yml` 的 system-domain 路由 predicates 加 `/app/auth.captcha`

**前端（两端同构）**
- `src/api/auth.js`（后台）/ `src/api/member.js`（业主）：登录透传 `captchaId/captchaCode`，新增验证码接口
- `src/store/user.js`：login 透传两个验证码参数
- `src/views/Login.vue`：验证码输入框 + SVG 图片 + 点击刷新 + 登录失败自动换图
- `src/api/codes.js`：新增 `AUTH_CAPTCHA` / `MEMBER_CAPTCHA`（注释 31 → 33）

**测试**
- `mall-system-server/src/test/.../security/RefreshTokenTest.java`（改，8 例）：
  轮换 + 旧票复用→整族撤销（新 refresh / 新 access 都失效）、复用命中 revokeAll 连带其它设备、
  无重放连续轮换链 R1→R2→R3、refresh 当 access、access 当 refresh、登出带/不带 refresh、
  禁用用户连带撤销 refresh
- `mall-server/src/test/.../cmd/member/MemberRefreshTest.java`（改，5 例）：业主侧同上（含复用整族撤销 + 重新登录恢复）
- `mall-server/src/test/.../cmd/member/LoginBruteForceTest.java`（改，2 例）：失败达阈值后无验证码 400、
  带验证码继续猜错 → 锁定 → 正确密码也被拒
- `mall-system-server/src/test/.../security/LoginProtectionTest.java`（新，3 例）：
  验证码 SVG/4 位/一次性；失败 2 次后必须带验证码（缺 400、错 400 且记失败、对 200 并清零）；
  IP 速率第 6 次 429 + XFF 伪造前缀不算数
- `mall-system-server/src/test/.../security/IpFailureLockTest.java`（新，1 例）：
  同 IP 换用户名猜 3 次 → 封 IP；正确密码也 429；换 IP 正常
- `mall-server/src/test/.../cmd/member/MemberLoginProtectionTest.java`（新，3 例）：业主侧验证码 + IP 速率

## 5. 验证记录（2026-12-21）

```
run-tests.ps1（三模块）：
  mall-server OK / mall-system-server OK / mall-job-server OK（全绿）
前端 vite build（两端）：成功
health-check.ps1：10 端口 + 5 项探活全 OK，退出码 0
```

经网关 48080 端到端实测（`logs/e2e_protect.py`，重新打包并 `start-all.ps1` 重启后）：

| 场景 | 实测结果 |
|---|---|
| `auth.captcha` → 带验证码(小写) `auth.login` | 200，`expiresIn=1800`；Redis `jwt:refresh:{jti}` = `admin:2:<familyId>` |
| 网关 IP 透传 | Redis 出现 `login:ipRate:0:0:0:0:0:0:0:1`（XFF 末段=对端） |
| 验证码一次性 | 校验后 `captcha:{id}` 已被删 |
| R1 轮换 → R2 | 200；R2 与 R1 `familyId` 相同；R2 新 access 调 whoami 200 |
| 旧 R1 复用 | 401「检测到刷新令牌被重复使用，已撤销全部登录会话，请重新登录」 |
| 整族撤销 | R2 再 refresh → 401 登录已失效；A2 调 whoami → 401 登录已失效 |
| 失败 2 次后 | 密码正确不带验证码 → 400 请输入验证码；验证码错 → 400 验证码错误或已过期；新验证码+正确密码 → 200 |
| IP 失败封禁 | 同 IP 换用户名连猜，第 15 次失败（本脚本第 12 个新账号）触发 429 当前网络登录失败次数过多，请稍后再试；此后正确账号也 429 请 5 分钟后再试 |
| IP 速率 | 同 IP 连续 30 次登录放行，第 31 次 429 操作过于频繁，请 1 分钟后再试 |
| 业主侧 | `member.captcha` → 带验证码登录 200；`member.refresh` 轮换、旧票复用 401 复用文案、整族撤销（新 refresh / 新 access 都 401）；失败 2 次后必须带验证码 |

（E2E 脚本结束时已清理本次产生的 Redis 键与临时业主账号。）

## 6. 踩坑 / 设计取舍

1. **`BizException(String)` 默认 code 是 500**：验证码错误的 `recordFail` 最初直接 `new BizException(failMsg)`
   返回了 500，测试按 400 断言失败。修：`recordFail` 增加 `failCode` 参数，验证码分支显式 400，
   密码错误分支保持历史 500 不变（不破坏既有调用方与测试）。
2. **测试里 IP 封禁阈值和速率阈值会互相干扰**：`ip-limit-per-minute=5` 时，同 IP 还没攒到失败阈值
   就先被速率拦了。所以把「IP 速率/验证码」和「IP 失败封禁」拆成两个测试类、两套 properties 上下文。
3. **`captchaRequired` 的边界**：缺验证码直接 400 且**不**计失败次数，否则「脚本没带验证码」
   会把账号平白锁死；而验证码错误要计失败，否则可以拿同一张图无限试。
4. **网关 XFF 取末段**：验证时经 IPv6 回环访问，Redis 里是 `0:0:0:0:0:0:0:1`，说明拿到的是
   网关看到的对端地址而不是固定值；XFF 伪造前缀（`203.0.113.77, 真实IP`）在集成测试里验证仍归入真实 IP 桶。
5. **复用检测的副作用（已知）**：用户旧 refresh 复用会连带踢掉同用户其它设备（`revokeAll`），
   且若旧票在登出后很久被重放（used 留痕还在 7 天内）也会触发一次整族/全会话撤销并要求重登。
   这是「疑似泄露、宁可多踢一次」的保守策略。
6. **E2E 清理**：测试临时产生的 refresh 家族键与 `login:*` 计数在脚本末尾逐键 `DEL`（不用通配符全局清库），
   临时业主用 mysql `DELETE` 清理。

## 7. 已知边界与后续

- **图形验证码强度**：静态 4 位 SVG，能挡脚本/简单 OCR，挡不住打码平台；生产可换行为验证码/滑块。
  验证码接口本身匿名可调——~~未做「按 IP 的验证码获取频率限制」~~ → **2026-12-21 已补**：
  `login:captchaRate:{ip}` 固定 60s 窗口、默认 60 次/分钟，超限 429，见 `docs/自助改密与验证码频控改造.md` §2。
- **IP 识别依赖代理链**：只有「客户端→网关→后端」一层可信代理时取 XFF 末段安全；
  若后端 8089/8090 直接暴露公网，攻击者可自带 XFF 伪造来源 IP——仍需按部署文档用网络策略挡直连。
- **IPv6 / NAT**：按完整地址计数，同一 NAT 出口共享额度；对 IPv6 临时地址轮换无额外聚合（未做 /64 归并）。
- **`INCR + EXPIRE` 非原子**：与 `LoginGuardService` 原说明一致，极端并发下 EXPIRE 未设上由 lock TTL 兜底。
- **复用检测的 used 留痕 TTL 7 天**：与 refresh 有效期一致，过期自动清理；未做「同一族复用后把旧票全部转入永久黑名单」。
