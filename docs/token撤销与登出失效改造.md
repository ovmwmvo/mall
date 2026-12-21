# token 撤销与登出失效改造（2026-12-21）

> 对应 `docs/三端改进建议与开源对比.md` ①「登出无效：token 无法撤销」，
> 以及 `docs/验证-禁用用户后旧token是否可用.md` 坐实的缺口。
>
> 一句话：**登出/禁用/删除/重置密码后，旧 token 立刻失效**——不是靠 JWT 自然过期，
> 而是「Redis 撤销标记 + 过滤器每请求复核」两层兜住。

---

## 1. 改造前的问题

| 场景 | 改造前 | 改造后 |
|---|---|---|
| 前端点「退出」 | 只删 localStorage，旧 token 有效期内照常可用 | 调 `auth.logout` / `member.logout` 写黑名单 + 撤 refresh，下一请求 401 |
| 运维 SQL 把 `sys_user.status` 改 0 | 旧 token 权限照旧（登录被挡、已登录的挡不住） | 下一请求 401「账号已停用，请联系管理员」 |
| 后台「禁用/删除/重置密码」 | 旧 token 继续用 | 写用户级撤销时间点，旧 token 永久失效（重新启用也不复活） |
| 改角色菜单 / 改角色 roleKey / 改菜单权限码 / 删菜单 | 旧 token 里的 `permissions`/`roles` 是旧快照，有效期内仍生效 | 给受影响用户写撤销时间点（并清 refresh），下一请求 401，重新登录/续期拿到新权限 |
| 业主 `member_user.status` 改 0 | 旧 token 权限照旧 | 下一请求 401 |

根因：`JwtAuthFilter` 只验签名/过期，**不查用户状态、不查撤销标记**；JWT 里的
`permissions`/`status` 是签发时的快照。

---

## 2. 方案总览：三条独立的失效通道

```
请求带 Bearer token
        │
        ▼
  JwtAuthFilter 解析 claims（userId / tenantId / jti / iatMs / exp / userType）
        │
        ├─ ① 单 token 黑名单   jwt:blacklist:{jti}
        │     登出时写入，TTL = token 剩余有效期；只撤销「这一张」
        │
        ├─ ② 用户级撤销时间点  jwt:revokeBefore:{userType}:{userId}
        │     禁用/删除/重置密码时写入当前毫秒；凡 iatMs < 该时间的 token 全失效
        │     TTL = access 最长有效期(30min) + 60s，旧 token 全过期后键自动消失
        │     （revokeAll 同时清空该用户的 refresh 令牌 jwt:refreshUser:*）
        │
        ├─ ③ 每请求状态复核（不缓存，查最新状态）
        │     member token      → 本进程查 mall_pro_learn.member_user.status
        │     admin token（8090）→ 本进程查 mall_system_learn.sys_user.status / deleted
        │     admin token（8089）→ 真分库读不到 sys_user，走内部命令
        │                          system.internal.userState 回源 system-server
        │
        └─ 租户停用仍是独立一道 403（原有逻辑不动）
        │
   命中 ①② → 401 登录已失效，请重新登录
   命中 ③  → 401 账号已停用，请联系管理员
```

### 为什么是「黑名单 + 时间点」两条，而不是只用一种

- **黑名单按 jti**：只适合「当前这张 token」——登出天然知道自己的 jti；
  TTL 精确到剩余秒数，Redis 不用清理。
- **用户级用时间点**：禁用/删除/重置密码时，服务端**不知道**该用户手上有哪几张 token
  （可能多端登录），没法逐个拉黑。而 `iatMs` 签发时就固定了，
  一个时间点就能覆盖「此刻之前签发的全部 token」，且不需要给 `sys_user` 加 `tokenVersion` 字段、
  不改双库表结构。这就是改进文档里「tokenVersion」思路的无侵入实现。
- **权限变更复用同一机制（2026-12-21 补，改进建议 ⑥）**：
  - `RoleAssignMenuCmd`（角色重新分配菜单）→ 查 `sys_user_role` 得到该角色全部用户 → 逐个 `revokeAll`；
  - `RoleSaveCmd`（编辑角色）→ 只有 `roleKey` 或 `status` 变化才撤销（只改名/排序不踢人）；
  - `MenuSaveCmd`（编辑菜单）→ 只有权限码变化才撤销持有该菜单的用户（只改名/排序不踢人）；
  - `MenuDeleteCmd`（删除菜单）→ **删关联前**先查出通过该菜单持有权限的用户，删完撤销；
  - 查询统一排除 `role_key='super_admin'`：超管在 `AppController` 里角色直通、不依赖
    `sys_role_menu`，改菜单/角色不需要把运维自己踢下线。
  - 注意：撤销写在 `@Transactional` 方法内、提交之前（Redis 非事务）：若 DB 提交失败只是
    多强制一次重新登录，不影响数据正确性。

### 毫秒 `iatMs` 的坑

JWT 标准 `iat` 只有**秒**。如果用秒比较，禁用后同一秒内重新登录拿到的新 token 会
`iat == revokeBefore`，被误杀（实测环境同秒登录很常见）。所以：

- `JwtUtil.generate*` 额外写一个自定义 claim `iatMs`（`System.currentTimeMillis()`）；
- `TokenGuardService.isRevoked` 用 **严格小于** `issuedAtMs < revokeBefore`；
- 过滤器兼容没有 `iatMs` 的旧 token：退回 `claims.getIssuedAt().getTime()`（秒级精度）。

### 过滤器的 fail-open / fail-closed 边界

| 故障 | 行为 | 理由 |
|---|---|---|
| Redis 异常（黑名单/撤销查询抛错） | 过滤器 `catch` 记 `JWT 解析失败` 后按已解析身份放行 | 与限流 fail-open 同一策略：缓存故障不拖垮全站 |
| system-server 不可达 / 超时（admin token 在 8089 域） | `SystemUserStateClient` 记 warn `[userState] 回源失败 ... 暂按可用放行`，返回 true | 可用性优先；后台域请求仍会被 8090 自己的过滤器按库状态拦截 |
| `member_user` / `sys_user` 查不到（含逻辑删除） | 403/401 拒绝（`isActive=false`） | 删除用户必须立即失效 |

回源客户端超时：connect 500ms / read 1000ms；请求头带
`X-Mall-Internal-Token` + `Tenant-Id` / `UserId` / `Username`，
由 system-server 的 `ContextPropagationFilter` 还原上下文后执行命令。

---

## 3. 接口与协议变更

| serviceCode | 进程 | 说明 | 约束 |
|---|---|---|---|
| `auth.logout` | system-server 8090 | 把当前 token 的 jti 写黑名单 | 登录即可调，无 permission；返回 `{logout:true}` |
| `member.logout` | mall-server 8089 | 业主登出，同一机制 | 仅 `userType=member` 可调，且已加入 `AppController.MEMBER_ALLOWED` |
| `system.internal.userState` | system-server 8090 | 内部回源查用户是否可用 `{userId, active}` | **只能查当前上下文里的同一个 userId**；网关**故意不暴露** |

- `ServiceCodes` 新增 `AUTH_LOGOUT` / `MEMBER_LOGOUT` / `SYSTEM_INTERNAL_USER_STATE`。
- 网关 `mall-gateway` 的 system 路由 predicates 增加 `/app/auth.logout`
  （原来只枚举了 auth.login / auth.whoami，不加会落到业务域 → 404）。
  `system.internal.userState` 不加进路由：`/app/system:*` 通配只匹配 `system:` 前缀，
  内部命令走 `system.` 点号，外部访问落到业务域 → 404。
- 两个前端 `codes.js` 同步新增码；`frontend-admin` 的 `store/user.js#logout` 改为
  `await logout()` 成功（失败也清本地）后跳登录；`frontend-mall` 的 `MallLayout.vue`
  新增「退出」按钮（仅业主显示）。

---

## 4. 改动文件清单

**公共（mall-api）**
- `common/ServiceCodes.java`：新增 3 个码。

**system-server（8090）**
- `security/JwtUtil.java`：签发时写 `jti`（UUID）与 `iatMs`。
- `security/LoginUser.java`：新增 `jti` / `issuedAtMs` / `expiresAt`。
- `service/TokenGuardService.java`（新）：`blacklist` / `isBlacklisted` / `revokeAll` /
  `revokeBefore` / `isRevoked` / `normalizeUserType`。
- `service/UserStateGuard.java`（新）：`selectById` 查 `sys_user`，`status==1` 且未逻辑删除才算可用。
- `security/JwtAuthFilter.java`：解析后三道复核 + 统一 `writeJson`。
- `cmd/system/LogoutCmd.java`（新）：`auth.logout`。
- `cmd/system/InternalUserStateCmd.java`（新）：内部回源命令。
- `cmd/system/UserSaveCmd.java`：编辑时 `status != 1` → `revokeAll("admin", id)`。
- `cmd/system/UserDeleteCmd.java`：删除后 → `revokeAll`。
- `cmd/system/UserResetPwdCmd.java`：重置密码后 → `revokeAll`。
- `mapper/system/SysUserMapper.java`：新增 `queryUserIdsByRole` / `queryUserIdsByMenu`（排除 super_admin）。
- `cmd/system/RoleAssignMenuCmd.java`：分配菜单后给该角色全部用户写撤销。
- `cmd/system/RoleSaveCmd.java`：改 roleKey/status 时撤销该角色用户。
- `cmd/system/MenuSaveCmd.java`：改权限码时撤销持有该菜单的用户。
- `cmd/system/MenuDeleteCmd.java`：删菜单前查受影响用户，删后撤销。

**mall-server（8089）**
- `security/JwtUtil.java` / `LoginUser.java`：同上（两个进程各自一份，保持同构）。
- `service/TokenGuardService.java`（新）：与 system 侧同构。
- `service/MemberStateGuard.java`（新）：查 `member_user`。
- `service/SystemUserStateClient.java`（新）：admin token 回源，fail-open。
- `security/JwtAuthFilter.java`：同上三道复核。
- `cmd/member/MemberLogoutCmd.java`（新）：`member.logout`。
- `config/AppController.java`：`MEMBER_ALLOWED` 加 `member.logout`（不加会被三端隔离挡成 403）。
- `resources/application.yml`：新增 `mall.system-server.base-url`
  （`${MALL_SYSTEM_SERVER_URL:http://127.0.0.1:8090}`）。

**gateway / 前端**
- `mall-gateway/.../application.yml`：system 路由加 `/app/auth.logout`。
- `frontend-admin`：`api/codes.js`、`api/auth.js`、`store/user.js`、`layout/index.vue`。
- `frontend-mall`：`api/codes.js`、`api/member.js`、`store/user.js`、`layout/MallLayout.vue`。

**测试**
- `mall-system-server/src/test/.../security/TokenRevocationTest.java`（新，4 例）：
  登出只撤当前 token / SQL 禁用下一请求 401 / 命令禁用永久撤销且新登录可用 / 重置密码撤销旧 token。
- `mall-server/src/test/.../cmd/member/MemberLogoutTest.java`（新，3 例）：
  `member.logout` / SQL 禁用业主 / admin token 在业务域被 Redis `revokeBefore` 拦截
  （`@TestPropertySource` 把回源地址指到不可达端口，顺带验证 fail-open 不误杀）。
- `mall-system-server/src/test/.../cmd/system/PermissionChangeRevocationTest.java`（新，5 例）：
  分配角色菜单撤销 / 改菜单权限码撤销 / 只改菜单名不撤销 / 删菜单撤销 /
  只改角色名不撤销但改 roleKey 撤销。

---

## 5. 验收结果（2026-12-21 实测）

### 5.1 自动化测试

```
TokenRevocationTest            Tests run: 4, Failures: 0, Errors: 0   （mall-system-server）
PermissionChangeRevocationTest Tests run: 5, Failures: 0, Errors: 0   （mall-system-server）
MemberLogoutTest               Tests run: 3, Failures: 0, Errors: 0   （mall-server）
docs/deploy/run-tests.ps1：mall-server OK / mall-system-server OK / mall-job-server OK
```

### 5.2 端到端（经网关 48080，重新打包重启后）

后台（shopadmin / tenant 1）：

| 步骤 | 操作 | 实测 |
|---|---|---|
| 1 | 登录后调 `order:merchantList` | `200 success` |
| 2 | `POST /app/auth.logout` | `200 {"logout":true}` |
| 3 | 拿**同一张**旧 token 再调 | `401 登录已失效，请重新登录` |
| 4 | 重新登录拿新 token | `200 success` |
| 5 | SQL `status=0`（`mall_system_learn.sys_user`）后旧 token 再调 | `401 账号已停用，请联系管理员` |
| 6 | SQL 禁用状态下重新登录 | `500 账号已停用` |
| 7 | SQL 恢复 `status=1`，**旧 token 又能用** | `200 success`（SQL 禁用只靠状态复核，不写 revokeBefore，属预期） |

业主（临时注册，测完已删）：

| 步骤 | 实测 |
|---|---|
| 注册 → 登录 → `address:list` | `200 success` |
| `POST /app/member.logout` | `200 {"logout":true}` |
| 旧 member token → `address:list` | `401 登录已失效，请重新登录` |
| 重新登录新 token | `200 success` |
| SQL `member_user.status=0` 后旧 token | `401 账号已停用，请联系管理员` |

清理确认：临时 `member_user` 已删除（COUNT=0）；`shopadmin.status=1`。

### 5.3 回归

- `mvn -DskipTests package` 全模块通过；
- `start-all.ps1` 四服务启动 + 健康检测通过，`health-check.ps1` 退出码 0（10 端口 + 5 探活全 OK）；
- 三模块存量测试全量通过（`run-tests.ps1`）。

---

## 6. 踩坑记录

1. **测试里 `@Autowired JdbcTemplate` 拿到的是共享库，不是主库**
   本进程有两个 `DataSource`，但只显式声明了 `sharedJdbcTemplate` 一个 `JdbcTemplate` Bean，
   Boot 的 `JdbcTemplateAutoConfiguration` 因 `@ConditionalOnMissingBean` 退避 →
   容器里唯一的 `JdbcTemplate` 就是 `sharedJdbcTemplate`（`mall_pro_learn`）。
   而 `mall_pro_learn` 里恰好也有一张遗留 `sys_user`，`shopadmin` id 同样是 2 ——
   `UPDATE` 命中 1 行、`SELECT` 也是 0，但 mapper 读的 `mall_system_learn` 纹丝不动，
   表现为「`UserStateGuard.isActive` 死活返回 true」。
   修：测试里显式 `@Qualifier("systemDs") DataSource` 构造 `JdbcTemplate`（见测试类注释）。
   **排查口诀：双数据源进程里，先确认 `JdbcTemplate` 到底绑的哪个库。**
2. **`member.logout` 返回 403「业主账号无权访问」**
   `AppController` 的 `MEMBER_ALLOWED` 白名单是**默认拒绝**，新加的 member 命令必须同步加进去。
3. **`iat` 秒级精度误杀同秒新 token** → 增加 `iatMs` 毫秒 claim，严格小于比较。
4. **网关 system 路由是枚举式 predicates**，新增 `auth.*` 命令要同步加路径，否则静默落到业务域 404。
5. **内部回源命令的安全边界**：`system.internal.userState` 强制
   `userId == UserContext.userId`，避免被拿来枚举其他账号启停状态；内部令牌由
   `ContextPropagationFilter` 校验，伪造头外部请求直接 403。

---

## 7. 已知边界与后续

- **权限变更已即时生效（⑥ 已补）**：改角色菜单 / 改 roleKey / 改菜单权限码 / 删菜单会给
  受影响用户写撤销时间点（排除 super_admin），见 §2。残留场景：
  直接 SQL 改 `sys_role_menu` / `sys_user_role` 不经命令不会写撤销（靠每请求查库只管启停，
  不管权限快照）——这类变更请走命令或手动清对应用户的 `jwt:revokeBefore` 之外再让其重登。
- **双 token 已落地（④ 已补，2026-12-21）**：access 30 分钟 + refresh 7 天一次性轮换，
  见 `docs/双token与refresh轮换改造.md`；`revokeAll` 已连带清空 refresh，登出带 refreshToken 精确撤销。
- **前端路由守卫已本地校验 exp + userType（② 已补）**：两端 `router.beforeEach` 解析 JWT payload，
  过期/格式坏/身份不匹配直接清本地回登录页；被撤销但未过期的 token 仍能进页面，
  下一接口 401 由 `api/request.js` 拦截器跳登录。前端校验只是体验优化，边界仍是后端。
- **SQL 直改 `status` 不写 `revokeBefore`**：恢复启用后旧 token 会复活——
  这是有意区分「临时停用（可恢复）」与「命令禁用/删除/重置密码（永久撤销）」。
- **Redis 故障时撤销检查 fail-open**：与限流同一策略，安全性依赖 Redis 可用。

相关文档：`docs/验证-禁用用户后旧token是否可用.md`（含修复后复测）、
`docs/deploy/STARTUP.md`（Redis 现状）、`docs/REDIS_CODE_GUIDE.md` §7、
`docs/deploy/变更记录模板.md` 台账。
