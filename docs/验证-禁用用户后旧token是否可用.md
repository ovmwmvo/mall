# 验证：账号禁用后，旧 token 是否还能用

> 对标 macrozheng/mall 2026-09-14 的 commit `9bfc2fd`（在 `validateToken` 加 `userDetails.isEnabled()`）。
> 本文给你一套**可照抄执行**的步骤，验证我们项目是否存在同类缺口。
> 实验对象用 `shopadmin`（tenant 1），不动 `admin`（平台超管），且每步带恢复语句。
>
> **状态（2026-12-21）：缺口已修复。** 下方第 1~4 步是修复前的复现记录（保留作教学对照）；
> 修复后的复测结果见文末「修复后复测」。实现说明见 `docs/token撤销与登出失效改造.md`。

## 前置条件

服务已起（48080 网关、8089/8090 后端、MySQL 3306、Redis 6379）。
下面所有命令在项目根目录 `D:\file_java\mall-pro-learn` 下执行（bash）。

**先设置密码变量**（密码在 `.env.local`，已被 git 忽略，不要写进文档或提交）：

```bash
cd /d/file_java/mall-pro-learn
DBP=$(grep '^MALL_DB_ROOT_PASSWORD=' .env.local | cut -d= -f2)
# ★ 关键：登录查的是 system-server 的库 mall_system_learn，不是 mall_pro_learn！
# 真分库架构下两个库都有 sys_user 表，改错库会导致"以为禁用了其实没有"。
MYSQL="mysql -h127.0.0.1 -P3306 -uroot -p$DBP mall_system_learn"
```

验证连接：

```bash
$MYSQL -e "SELECT 1;" && echo "DB OK"
```

> **踩坑记录（已实测）**：第一版文档写的是 `mall_pro_learn`，结果改完后重新登录仍返回 200，
> 一度以为 status 校验失效。根因是 system-server 的 `application.yml` 里 datasource 指向
> `mall_system_learn`（第 33 行 `MALL_SYSTEM_DB_URL`），登录查的是那个库。
> 两个库都有 `sys_user` 且都有 id=2 的 shopadmin，极易改错——**务必用 `mall_system_learn`**。
> 用 root 是因为要改 `sys_user`（`mall_server`/`mall_system` 两个业务账号权限受限）。

---

## 第 0 步：先记下原始数据（回头恢复用）

```bash
$MYSQL -e "SELECT id,tenant_id,username,status FROM sys_user WHERE username IN ('admin','shopadmin');"
```

记下 `shopadmin` 的 `status`（正常应为 `1`）。**这就是恢复时要改回的值。**

---

## 第 1 步：登录拿 token（此时账号还是正常的）

```bash
G='http://localhost:48080/app'
ST=$(curl -s --noproxy '*' "$G/auth.login?username=shopadmin&password=123456" \
     | python -c "import sys,json;print(json.load(sys.stdin)['data']['token'])")
echo "token 前 20 位: ${ST:0:20}..."
```

**确认 token 现在可用**（应该 `code 200`）：

```bash
curl -s --noproxy '*' -H "Authorization: Bearer $ST" \
  "$G/order:merchantList?pageNum=1&pageSize=1" \
  | python -c "import sys,json;r=json.load(sys.stdin);print('禁用前 ->',r['code'],r.get('msg'))"
```

---

## 第 2 步：禁用账号（SQL）

```bash
$MYSQL -e "UPDATE sys_user SET status=0 WHERE username='shopadmin' AND tenant_id=1; SELECT ROW_COUNT() AS affected;"
```

`affected` 应该是 `1`。如果 `0`，说明条件没匹配上——回第 0 步核对 `tenant_id`。

---

## 第 3 步：★ 用刚才那张旧 token 再调一次命令

**token 是第 1 步拿的，禁用之前签发的。**

```bash
curl -s --noproxy '*' -H "Authorization: Bearer $ST" \
  "$G/order:merchantList?pageNum=1&pageSize=1" \
  | python -c "import sys,json;r=json.load(sys.stdin);print('禁用后 ->',r['code'],r.get('msg'),'total',(r.get('data') or {}).get('total'))"
```

### 实测结果（2026-12-21，修复前复现）

```
禁用前 -> code 200 success total 14
禁用后 -> code 200 success total 14   ← 账号已禁用，旧 token 照样能用！
```

**缺口坐实**（当时），与 macrozheng/mall 2026-09 修的问题一模一样。
> 修复后同样步骤第 3 步应得到 `401 账号已停用，请联系管理员`，见文末复测。

### 对照实验：禁用后**重新登录**应该失败

```bash
curl -s --noproxy '*' "$G/auth.login?username=shopadmin&password=123456" \
  | python -c "import sys,json;r=json.load(sys.stdin);print('重新登录 ->',r['code'],r.get('msg'))"
```

实测 `code 500 账号已停用`。**登录挡得住，旧 token 挡不住**——这就是缺口所在：
状态校验只在"登录那一刻"做了一次，之后的请求全靠 JWT claim，不查库。

---

## 第 4 步：恢复（★ 必做，别把账号留成停用）

```bash
$MYSQL -e "UPDATE sys_user SET status=1 WHERE username='shopadmin' AND tenant_id=1;"
```

再确认恢复成功：

```bash
curl -s --noproxy '*' "$G/auth.login?username=shopadmin&password=123456" \
  | python -c "import sys,json;r=json.load(sys.stdin);print('恢复后登录 ->',r['code'])"
```

预期 `code 200`。

---

## 原理对照（为什么他们修一行就好）

macrozheng/mall 的过滤器**每次请求都查一次用户**：

```java
UserDetails userDetails = userDetailsService.loadUserByUsername(username); // 每次请求查最新状态
if (jwtTokenUtil.validateToken(authToken, userDetails)) { ... }
```

而 `validateToken` 那次修的就是加了一句 `&& userDetails.isEnabled()`。
token 里只有用户名，账号状态从库里现取——所以禁用立刻生效。

修复前我们的 `JwtAuthFilter` 只解析 claim，**不查 `sys_user.status`**（只查了租户状态
`tenantGuard.isActive`），所以签出去的 token 在 24h 内一直有效；修复后已改为每请求复核（见下）。

## 实测结论（2026-12-21，修复前）

实验已跑完，账号已恢复（`mall_system_learn.sys_user` id=2 的 status=1，登录 code 200）。
结论：**修复前缺口真实存在**，且复现了 macrozheng/mall 修的那类问题。

同时暴露一个更隐蔽的坑：**真分库架构下两个库都有 `sys_user` 表**——
`mall_pro_learn`（业务库，8089 用）和 `mall_system_learn`（系统库，8090 用）。
登录查的是后者。第一版文档写错库，导致"改了 status 却还能登录"的假象，
一度怀疑 status 校验失效。排查口诀：**改用户状态前先确认 system-server 的 datasource 指向哪个库**。

## 修复思路（已按「对标版 + 完整版」落地）

在 `JwtAuthFilter` 里加一次"用户状态复核"（对标他们，但我们是双进程，
`sys_user` 在 8090 system-server，要通过内部调用或本地缓存）：

- **教学友好版**（未采用）：登录时把 `status` 也写进 JWT claim，过滤器里判断——但这是"快照"，
  禁用后旧 token 仍带 `status=1`，**没用**。别走这条路。
- **对标版**（已采用）：过滤器每请求查一次最新状态（不缓存），
  member 查本地 `member_user`；admin 在 8090 查 `sys_user`，在 8089 经内部命令
  `system.internal.userState` 回源（不可达时 fail-open）。
- **完整版**（已采用）：Redis 撤销——`jwt:blacklist:{jti}`（登出）+
  `jwt:revokeBefore:{userType}:{userId}`（禁用/删除/重置密码，毫秒时间点），
  额外解决"登出撤销"；残留的"改角色权限时效"见改造文档 §7。

## 修复后复测（2026-12-21，重新打包重启后经网关 48080 实测）

| 步骤 | 操作 | 修复前 | 修复后 |
|---|---|---|---|
| 1 | 登录后 `order:merchantList` | 200 success | 200 success |
| 2 | `POST /app/auth.logout` | 无此命令 | 200 `{"logout":true}` |
| 3 | 同一旧 token 再调 | 200 success | **401 登录已失效，请重新登录** |
| 4 | 重新登录新 token | 200 success | 200 success |
| 5 | SQL `status=0` 后旧 token 再调 | 200 success | **401 账号已停用，请联系管理员** |
| 6 | SQL 禁用状态下重新登录 | 500 账号已停用 | 500 账号已停用 |
| 7 | SQL 恢复 `status=1` 后旧 token | — | 200 success（SQL 禁用只靠状态复核，不写 revokeBefore，属预期） |

账号已恢复：`mall_system_learn.sys_user` id=2 `status=1`。
自动化回归：`TokenRevocationTest` 4/4、`MemberLogoutTest` 3/3、`run-tests.ps1` 三模块 OK。

## 注意事项

- 全程别动 `admin`（tenant 0）：平台超管被停用会影响租户管理、实测脚本和后续操作。
- 如果中途 curl 报连接拒绝，先查服务还在不在：`netstat -ano | grep -E ':(48080|8089|8090)\b'`。
- `python -c` 需要 python3；没有的话把响应直接贴出来肉眼判断 `code` 字段即可。
- 验证完**务必执行第 4 步恢复**，否则后面所有用 shopadmin 的测试都会失败。
