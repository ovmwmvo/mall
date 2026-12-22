# 双 token 与 refresh 轮换改造（④）

> 2026-12-21。对应 `docs/三端改进建议与开源对比.md` 的 ④：「JWT 无 refresh，24h 到期强制重新登录」。
> 前置：`docs/token撤销与登出失效改造.md`（① 的 jti 黑名单 + 用户级撤销时间点，本次直接复用）。

## 1. 改之前是什么样

- 登录只发一张 **access token，有效期 24 小时**（`mall.jwt.expiration-ms: 86400000`）。
- 过期后前端随便调个接口拿 401 → `request.js` 清本地 → 跳登录页重新输密码。
- 没有续期手段：要么有效期长（泄露窗口 24h），要么到期就踢人（体验差），二选一。

## 2. 改成了什么

| | access token | refresh token |
|---|---|---|
| 用途 | 每个业务请求的 `Authorization: Bearer` | 只用于 `auth.refresh` / `member.refresh` 换新令牌 |
| 有效期 | **30 分钟**（`expiration-ms: 1800000`） | **7 天**（`refresh-expiration-ms: 604800000`） |
| claims | `userId/tenantId/username/permissions/roles/typ=access/iatMs/jti` | `userId/tenantId/username/userType?/typ=refresh/iatMs/jti`（**不带权限**） |
| 服务端存储 | 无状态（靠 Redis 黑名单 / 撤销时间点事后拦） | **有状态**：Redis 有记录，用过即删 |
| 失效方式 | 登出黑名单、禁用/删改权限撤销时间点、30 分钟自然过期 | 登出撤销、`revokeAll` 清空、**一次性消费**（轮换） |

核心规则：

1. **refresh 不能当 access 用**：`JwtAuthFilter` 见到 `typ=refresh` 直接 401；
   `auth.refresh` / `member.refresh` 见到 `typ!=refresh` 也 401。
2. **refresh 一次性轮换**：每次刷新先用 `GETDEL` 消费旧 `jti`，再签新的一对；旧 refresh 再拿来用 → 401。
   并发两个请求同时刷同一张 refresh，只有一个能 `GETDEL` 到值（Redis 单线程原子），另一个 401。
3. **refresh 续期时重新查库**：新 access 的 `permissions/roles` 是刷新那一刻查的；
   账号停用、租户停用、用户被删都在续期前复核（401 账号已停用 / 403 租户已停用）。
4. **撤销是全链路的**：`revokeAll`（禁用/删除/重置密码/改角色菜单等）会连带 `revokeAllRefresh`，
   否则 access 30 分钟后还能靠旧 refresh 续出一条命。

### Redis 键（前缀 `jwt:refresh`；2026-12-21 补 reuse-detection 后共 4 类）

| key | value | TTL | 写入时机 |
|---|---|---|---|
| `jwt:refresh:{jti}` | `"{userType}:{userId}:{familyId}"` | refresh 有效期（7 天） | 登录 / 每次刷新签新 refresh（轮换续同一 `familyId`） |
| `jwt:refreshUser:{userType}:{userId}` | SET of jti | refresh 有效期 + 60s | 同上，供 `revokeAllRefresh` 一键清 |
| `jwt:refreshUsed:{jti}` | `familyId` | refresh 有效期（7 天） | 票被消费后留痕，同一 jti 再出现即判定「复用」 |
| `jwt:refreshFamily:{familyId}` | SET of jti | refresh 有效期 + 60s | 同一次登录轮换出的整族票，复用命中时整族撤销 |

> 复用检测（2026-12-21 补做）：旧 refresh 已消费过又出现 → 撤销整族 refresh + `revokeAll` 该用户全部会话，
> 返回 401「检测到刷新令牌被重复使用，已撤销全部登录会话，请重新登录」。
> 详见 `docs/refresh复用检测与登录防护改造.md` §1。

### 轮换时序

```
登录  ──► 签 access(30min) + refresh(7d)
          存 jwt:refresh:{jti1}=admin:2 ；SADD jwt:refreshUser:admin:2 jti1
请求  ──► access 过期 → 401
        ──► 前端拦截器：POST auth.refresh { refreshToken: R1 }
        ──► 后端：验签 → typ=refresh → isRefreshActive(jti1) → 查状态 → GETDEL(jti1) → 签 A2 + R2 → 存 jti2
        ──► 前端：localStorage 换 A2 / R2 → 带 A2 重放原请求（业务无感）
复用 R1 ──► GETDEL 拿不到，但 jwt:refreshUsed:{jti1} 留痕命中 → 复用检测
        ──► 撤销整族（R2 也作废）+ revokeAll（A2 也失效）→ 401 检测到刷新令牌被重复使用…
普通失效 ──► GETDEL 拿不到且无留痕（过期/登出撤销/被 revokeAll）→ 401 登录已失效，请重新登录
```

## 3. 接口协议

### 登录返回（`auth.login` / `member.login`）新增字段

```json
{ "token": "A1", "refreshToken": "R1", "expiresIn": 1800, "userId": 2, "tenantId": 1, ... }
```

原字段一个没删、含义没变；`expiresIn` 是 access 有效秒数（前端按需预判）。

### `auth.refresh`（8090） / `member.refresh`（8089）

- 方法：POST，表单参数 `refreshToken`；**`allowAnonymous = true`**——access 过期时带不了有效
  `Authorization`，身份凭证就是参数里的 refresh。匿名 ≠ 无校验，校验在命令里逐项做。
- 成功返回结构与登录一致（`token / refreshToken / expiresIn / userId / tenantId / nickname / ...`）。
- 错误码：

| 情况 | code | msg |
|---|---|---|
| refresh 验签失败 / 已过期（7 天） | 401 | 刷新令牌无效或已过期，请重新登录 |
| `typ!=refresh`（拿 access 当 refresh） | 401 | 刷新令牌无效，请重新登录 |
| 业主 refresh 调 `auth.refresh`（或后台 refresh 调 `member.refresh`） | 401 | 刷新令牌无效，请重新登录 |
| 旧 refresh 复用（`jwt:refreshUsed:{jti}` 留痕命中） | 401 | 检测到刷新令牌被重复使用，已撤销全部登录会话，请重新登录（并撤销整族 + 全部会话） |
| `jwt:refresh:{jti}` 不存在且无留痕（过期 / 登出撤销 / 被 revokeAll） | 401 | 登录已失效，请重新登录 |
| 账号已停用（`status!=1`） | 401 | 账号已停用，请联系管理员 |
| 租户已停用 | 403 | 租户已停用，请联系平台管理员 |

路由：`auth.refresh` 加进网关 `system-domain` 的精确路径清单（→ 8090）；
`member.refresh` 走 `/app/**` 兜底到 8089，并加入 `AppController.MEMBER_ALLOWED` 白名单。

### 登出（`auth.logout` / `member.logout`）

- 新增可选参数 `refreshToken`：带了就精确撤销那一张（`jwt:refresh:{jti}`）；
- 没带（旧客户端）→ 兜底 `revokeAllRefresh`，保证「点退出 = refresh 也死」。

## 4. 前端接入（两端同构）

`frontend-admin/src/api/request.js` / `frontend-mall/src/api/request.js`：

- **响应拦截器**收到 `code===401` 时：
  1. 若本地有 `mall_refresh_token` 且本次请求未重试过（`config._retried`）：调对应 refresh 命令；
  2. 成功 → 写回 `mall_token` / 新 `mall_refresh_token` → `request(config)` 带新 token 重放原请求；
  3. 失败 → 清 `mall_token / mall_refresh_token / mall_user_type` 并 `router.push('/login')`。
- **单飞（single-flight）**：页面并发 5 个请求同时 401，只发 1 次 refresh，其余等同一个 Promise。
- refresh 用**裸 axios** 发（`/app/auth.refresh` 而不是 `call()`），不走本实例拦截器，避免 401→refresh→401 递归。
- **路由守卫**（`router/index.js`）：access 有效或「access 过期但 refresh 仍有效」都放行；
  两者都不可用才清本地回登录页。access 过期后的第一个接口由拦截器静默续期，用户无感。
- `store/user.js` 登录存 `mall_refresh_token`、退出清掉；`api/auth.js` / `api/member.js` 的 logout 带上 refreshToken。

## 5. 文件清单

后端（两个进程各一份，保持同构）：
- `security/JwtUtil.java`：access 加 `typ=access`；新增 `generateRefresh(...)`、`getExpirationMs()`、`getRefreshExpirationMs()`；`refreshExpirationMs` 配置。
- `service/TokenGuardService.java`：`storeRefresh / isRefreshActive / consumeRefresh / revokeRefresh / revokeAllRefresh`；`revokeAll` 顺带 `revokeAllRefresh`。
- `security/JwtAuthFilter.java`：`typ=refresh` 直接按 tokenRejected 处理（401 登录已失效）。
- `cmd/system/LoginCmd.java`、`cmd/member/MemberLoginCmd.java`：登录多发 refreshToken + expiresIn 并登记 Redis。
- `cmd/system/LogoutCmd.java`、`cmd/member/MemberLogoutCmd.java`：带 refreshToken 精确撤 / 不带兜底撤销全部。
- 新增 `cmd/system/RefreshCmd.java`（auth.refresh）、`cmd/member/MemberRefreshCmd.java`（member.refresh）。
- `mall-api/.../ServiceCodes.java`：`AUTH_REFRESH` / `MEMBER_REFRESH`（前端 `codes.js` 同步，31 个）。
- `mall-gateway/src/main/resources/application.yml`：system 路由加 `/app/auth.refresh`。
- `mall-server/.../config/AppController.java`：`MEMBER_ALLOWED` 加 `member.refresh`。
- 两进程 `application.yml`：`expiration-ms: 1800000`、`refresh-expiration-ms: 604800000`。

前端：
- 两端 `src/api/request.js`（401 单飞续期 + 重放）、`src/router/index.js`（守卫认 refresh）、
  `src/store/user.js`、`src/api/auth.js` / `api/member.js`、`src/api/codes.js`。

测试：
- `mall-system-server/src/test/.../security/RefreshTokenTest.java`（新，6 例）：
  轮换 + 旧 refresh 复用 401 / refresh 当 access 401 / access 当 refresh 401 /
  登出带 refreshToken / 登出不带 refreshToken 兜底 / 命令禁用连带撤销 refresh。
- `mall-server/src/test/.../cmd/member/MemberRefreshTest.java`（新，5 例）：
  业主轮换 + 复用 401 / 业主 refresh 当 access 401 / 后台 refresh 调 member.refresh 401 /
  业主登出撤销 refresh / SQL 禁用后 refresh 401 账号已停用。

## 6. 验证记录（2026-12-21）

```
RefreshTokenTest         Tests run: 6, Failures: 0, Errors: 0   （mall-system-server）
MemberRefreshTest        Tests run: 5, Failures: 0, Errors: 0   （mall-server）
docs/deploy/run-tests.ps1：三模块全绿
前端 vite build（两端）：成功
```

端到端（重打包重启后经网关 48080，见提交说明与实测记录）：
- 登录返回 access（`exp-iat=1800s`）+ refresh；
- `POST /app/auth.refresh` 换到新的一对，新 access 可调 `auth.whoami`；旧 refresh 再用 → 401；
- 业主 `member.login` → `member.refresh` → 新 token 可调 `address:list`；旧 refresh 再用 → 401；
- 登出带 refreshToken → 该 refresh 立刻不可用。

## 7. 踩坑 / 设计取舍

1. **`expiration-ms` 必须两个进程一致**：access 由 8090 签、业务域 8089 也验；不一致会一边认一边不认。
   改完用实测 `exp-iat` 确认没有 Nacos 配置覆盖（Nacos 配的是占位符，值仍来自本地 yml）。
2. **refresh 不能走 `call()`**：`call()` 走同一个 axios 实例，401 会再次触发拦截器 → 递归。
   用裸 axios + `CODES.AUTH_REFRESH`。
3. **只自动重试一次**（`config._retried`）：防止「refresh 成功但业务仍 401」时无限重放。
4. **先校验再消费**：`consumeRefresh` 放在状态复核之后；否则账号停用时会先把 refresh 吃掉，
   浪费一次「恢复后还能续」的机会，也会让 401 文案不准确。
5. **`revokeAll` 必须连带清 refresh**：只写 `revokeBefore` 的话，access 过期后 refresh 仍有效，
   禁用形同虚设（要等 refresh 7 天过期）。这是双 token 接入撤销体系时最容易漏的一环。
6. **`GETDEL` 要求 Redis ≥ 6.2**：本机 Redis 8.10，可用；更老版本要换 Lua 脚本。

## 8. 已知边界与后续

- ~~**refresh 存在 localStorage**：XSS 可偷。生产更稳是 httpOnly + SameSite Cookie 或
  BFF 模式；教学项目沿用 localStorage 以与现有拦截器一致，风险点在此记录。~~
  → **2026-12-22 已改 httpOnly Cookie**：`mall_refresh`，入口层统一 Set-Cookie / Cookie 补参 /
  登出清除，前端不再落 localStorage；见 `docs/refresh令牌改httpOnlyCookie改造.md`。
- **reuse-detection 整族撤销（2026-12-21 已完成）**：旧 refresh 复用 → 撤销整族 + `revokeAll`
  该用户全部会话（保守：其它设备也下线），文案「检测到刷新令牌被重复使用…」。
  详见 `docs/refresh复用检测与登录防护改造.md` §1；残留边界（非原子微秒窗口、7 天留痕 TTL）见该文档 §7。
- **access 30 分钟内的权限快照**：改角色/菜单已经通过 `revokeAll` 即时撤销（① ⑥），
  直接 SQL 改权限表仍不会触发（与 ① 相同边界）。
- **refresh 只按 jti 一次性**：没有绑定设备/IP/UA（多点登录各自一份，互不影响）；
  登出没带 refreshToken 会撤销该用户全部 refresh（多端一起掉），属于兜底语义。
