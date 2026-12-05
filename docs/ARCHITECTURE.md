# mall-pro 系统架构

> **2026-12-03 更正**：早期版本声称有 `bmo/` `smo/` `dao/` 四层包，**实际从未创建**。
> 当前真实结构是 Cmd → Mapper 两层，事务写在需要事务的 Cmd 的 `doCmd()` 上。
> 完整度盘点见 [FEATURE_STATUS.md](FEATURE_STATUS.md)。

融合三个项目的知识：

| 来源 | 借鉴什么 | 在本项目里落地为 |
| --- | --- | --- |
| MicroCommunity | `/app/{serviceCode}` 统一入口、Cmd 两段式、事件链、多租户思想 | `AppController`、`cmd/`、`event/`、`tenant/`（**未照搬四层包**） |
| 小柒商城 spring-boot-seckill | 原子扣减、幂等、限流、防超卖 | `cmd/seckill/`、`seckill/SeckillStockGuard` + 双 JVM 压测脚本 |
| ruoyi | RBAC、登录认证、后台管理前端 | `security/` JWT 认证、RBAC 表体系、Vue3 + Element Plus 管理端 |

## 技术栈

**后端**：Spring Boot 3.2.5 / Java 21 / MyBatis-Plus 3.5.5 / MySQL 8 / Redis / Spring Security 6 / JJWT 0.12

**前端**：Vue 3 / Vite 5 / Element Plus 2 / Pinia / Vue Router 4 / Axios

**端口**：后端 8088，前端 5173（Vite 代理 `/app` 到 8088）

## 分层职责

```
前端 Vue ──签名 axios──> /app/{serviceCode} 统一入口
                              │
   Filter 链：TraceId → 上下文识别 → 限流 → 验签 → Security/JWT
                              │
                    AppController（参数闸门 → 权限 → 事件发布 → 分发）
                              │
                    CmdRegistry 按 serviceCode 查表
                              │
        Cmd（validate 校验 / doCmd 业务 + @Transactional）─→ Mapper（MyBatis-Plus）
```

- **Filter 链**：横切关注点全在这里——限流 fail-open、验签 fail-closed、内部头防伪造、安全响应头统一下发。
- **Cmd**：`validate()` 过全部入参，`doCmd()` 写业务；需要原子性的方法自己加 `@Transactional`。
- **状态机 / 规则**：集中在 `OrderStateMachine`、`ActivityStateMachine`、`AddressDefaultPolicy` 等类，不散落在 Cmd 里。
- **Mapper**：纯 `BaseMapper` + 少量 `@Update`/`@Delete`，不写 `tenant_id`（租户插件自动拼）。

## 多租户方案（第 2 期已落地）

每个业务表带 `tenant_id` 字段。登录后从 JWT 解析 tenantId 放入 `TenantContext`（ThreadLocal），
**由 MyBatis-Plus `TenantLineInnerInterceptor` 自动拼 `WHERE tenant_id = ?`**——
业务 Mapper 一律不写租户条件，忘了写也不会漏数据。

三种例外（详见 `docs/MULTI_TENANT_NOTES.md`）：

| 情况 | 处理 |
|---|---|
| 登录时还没 token | `JwtAuthFilter` 标 `TenantContext.setIgnore(true)`；`SysUserMapper` 三个方法加 `@InterceptorIgnore` |
| 平台超管 tenant_id=0 | `isPlatform()` 放行，看全部租户 |
| 平台级/内部表 | `mall.tenant.ignore-tables`：sys_tenant / sys_menu / sys_audit_log |

未登录且未标忽略时 `getTenantId()` 返回 **-1**（fail-closed），查不到任何业务数据。

## 命令级权限（第 2 期已落地）

`@MiniCmd(permission = "xxx")` 声明权限标识，`AppController` 在分发前统一拦截：
未登录 401、超管放行、有权限放行、否则 403。
权限和角色由 `LoginCmd` 查库后签进 JWT claims，`JwtAuthFilter` 解析还原到 `LoginUser`。
**统一入口的好处：一个拦截点管住所有命令，不用每个 Controller 加注解。**

取舍：权限放 JWT = 变更要等 token 过期；生产应改 Redis 会话（Sa-Token / OAuth2 令牌表）。

## 开发顺序（现状）

1. ✅ 系统架构：目录、pom、配置、统一入口、JWT 骨架
2. ✅ 权限 + 多租户：RBAC 校验（按钮级）、数据隔离、命令级权限
3. ✅ 安全四批 M0 → M1 → M2 → M3
4. ✅ 订单 + 购物车、秒杀、地址三个业务域
5. ⬜ 后台管理 CRUD（用户/角色/菜单/审计查询）+ 5 个前端占位页
6. ⬜ 商品管理 + 分类 + 订单履约（发货/收货/退款）
7. ⬜ 三架马车的进程边界（在 `mall-pro-learn` 上拆）

完整对照见 [FEATURE_STATUS.md](FEATURE_STATUS.md)。每一期完成后都会跑通最小闭环再进入下一期。
