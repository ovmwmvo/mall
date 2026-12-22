# 第 10 期：system-server 独立进程

> 2026-12-05 · mall-pro-learn
> 三架马车第一驾的**真正进程边界**：从单进程拆成两个 JVM。
> 前置：第 8 期上下文透传、第 9 期 api/server 分包、数据库分账号隔离。

---

## 一、拆完后的拓扑

```
前端（只连 8089）
    │
    ▼
┌─────────────────────────────────────┐
│ mall-server（8089）主服务            │
│  - goods/cart/order/seckill/address │
│  - member 登录注册（C 端）           │
│  - JwtAuthFilter（所有请求先鉴权）   │
│  - SystemGateway（按前缀转发）       │
└──────────────┬──────────────────────┘
               │ HTTP + X-Mall-* 内部头（ContextPropagation.apply）
               ▼
┌─────────────────────────────────────┐
│ mall-system-server（8090）          │
│  - cmd/system/*（auth + 用户/角色/菜单）│
│  - cmd/tenant/*（租户管理）          │
│  - cmd/audit/AuditListCmd           │
│  - Sys* 实体与 Mapper                │
│  - ContextPropagationFilter（校验令牌+还原上下文）│
└─────────────────────────────────────┘
               两个进程共享同一个 MySQL 库 mall_pro_learn，
               但用不同账号（mall_server / mall_system），权限由数据库把关。
```

---

## 二、关键设计决策

### 1. 网关转发靠 serviceCode 前缀

`SystemGateway.shouldForward()`：
- `system:` / `tenant:` / `audit:` 前缀 → 转发
- 精确匹配：`auth.login` / `auth.whoami` / `system.context.echo` → 转发

serviceCode 天然是 `域:动作` 格式（第 7 期 §六① 的观点），是最省事的路由键。
转发失败返回 502（与业务 4xx 区分）。

### 2. ThreadLocal 跨 JVM 靠前置件

第 8 期做的 `ContextPropagation` 这次派上用场：

```
主服务 JwtAuthFilter 解析 JWT → UserContext/TenantContext
    ↓ ContextPropagation.apply() 写 X-Mall-* 头
8090 的 ContextPropagationFilter 校验内部令牌 → 还原上下文
    ↓ JwtAuthFilter 见 ATTR_INTERNAL 跳过 JWT 解析
    ↓ TenantLineInnerInterceptor 按还原的 tenant_id 拼 SQL
```

**实测**：`system.context.echo` 经网关转发后回显
`tenantId=0, userId=1, username=admin, permissions=[...], platform=true` —— 完整透传。

本次补了一个前置件缺口：`X-Mall-User-Type` 头。原来只传 tenantId/userId/username/
permissions/roles，member token 转发后会丢失 userType（被误判为 admin）。两份
`ContextPropagation` + `ContextPropagationFilter` 都已补齐。

### 3. 审计双写：proxy + local

一个 `system:*` 请求产生两条审计，不是重复，是完整调用链：

```
id  service_code      source  tenant_id  username
1335 system:menu:list  local   0          admin    ← system-server 执行
1334 system:menu:list  proxy   0          admin    ← 主服务网关转发
```

`RequestEvent.auditSource` 由 `asProxy()` 标记；脱敏规则在 api 模块 `AuditMaskUtil`
共享，避免两边规则漂移写出明文口令。

### 4. 数据库隔离：共享库 + 分账号

| 表 | mall_server（8089） | mall_system（8090） |
|---|---|---|
| 业务表 | CRUD | 无权限（实测 1142 拒绝） |
| `sys_*` 管理表 | 仅 SELECT（已 REVOKE 写权） | CRUD |
| `sys_audit_log` | SELECT + INSERT | 仅 INSERT |

隔离发生在连接层——代码写错 Mapper 也越权不了。

### 5. 共享基础设施的取舍

system-server 复制了一份 `security/*`、`tenant/*`、`service/TenantAccessGuard`、
`event/AuditListener`、`cmd/BaseCmd`、`CmdRegistry`、`AppController`（精简版）等。

为什么不抽成 `mall-common` 模块？两个原因：
1. 依赖 mall-server 会把它的全部 Cmd Bean 扫进本进程，破坏边界；
2. 微服务的本意是"每个服务自治"——各自有一份运行时基础设施，共享的只有契约（mall-api）。

代价：两份代码要同步改。本次补 `X-Mall-User-Type` 就同时改了两份。

---

## 三、验证记录

### 自动化

| 模块 | 测试数 | 结果 |
|---|---|---|
| mall-server | 41 | 全绿 |
| mall-system-server | 19 | 全绿 |
| 合计 | **60** | `mvn -q test` exit=0 |

### 端到端实测（双进程同时运行）

| 场景 | 结果 |
|---|---|
| 登录经 8089 转发到 8090 | 200，token 正常 |
| `system:user:list` / `tenant:list` 经网关转发 | 200 |
| `goods:list` 主服务本地执行 | 200 |
| `system.context.echo` 上下文透传 | tenantId/userId/权限完整回显 |
| 直连 8090 伪造内部头 | 403 |
| 审计双写 | proxy + local 各一条 |
| **停掉 8090**：商品/订单 | **200（故障隔离生效）** |
| **停掉 8090**：system 域 | **502** |
| 权限收紧后 system 账号写 `sys_menu` | 成功（菜单新增 id=53，测试数据已清理） |
| 权限收紧后 mall_server 写 `sys_user` | 1142 拒绝 |

---

## 四、已知边界与新发现的问题

1. **真分库未做**：两个进程共享同一物理库，靠账号权限隔离。第 11 期 Gateway+Nacos 时再分库。
2. **租户停用缓存不同步**：`TenantAccessGuard` 的 5s 缓存两个 JVM 各自独立，主服务最多 5 秒软失效。
3. ~~**`system:user:list` 返回了 password 哈希**（本次发现，非本次引入）：`UserListCmd` 未做响应脱敏。
   属于既有 M1 检查表的漏项，建议下一轮补。~~ → **已修（第 11 期）**：`SysUser.password` 加 `@JsonIgnore`
   （只影响 JSON 输出，不影响 MyBatis 读写与登录验密）；2026-12-22 补 `UserListPasswordMaskTest` 回归用例，
   见 `docs/默认口令强制改密与按钮级权限改造.md` §五。
4. **8090 不应对外暴露**：目前靠内部令牌防伪造，但部署时应加网络策略只让 8089 访问。
5. **共享代码双份要同步**：`ContextPropagation` 等改一处必须同步另一处。

---

## 五、启动命令

```bash
# 1. 启动 system-server（8090）
MALL_DB_USER=mall_system MALL_DB_PASSWORD=123456 \
  java -jar backend/mall-system-server/target/mall-system-server-0.0.1.jar

# 2. 启动主服务（8089）
MALL_DB_USER=mall_server MALL_DB_PASSWORD=123456 \
  java -jar backend/mall-server/target/mall-server-0.0.1.jar
```

前端 `vite.config.js` 代理仍指向 8089，不用改。

---

## 六、下一步（第 11 期）

Gateway + Nacos：把 `SystemGateway` 的硬编码 URL 换成服务发现，真分库。
但按第 7 期 §9.3 闸门，这一步的收益（独立扩容/多团队）仍未出现，建议停在这里观察。
