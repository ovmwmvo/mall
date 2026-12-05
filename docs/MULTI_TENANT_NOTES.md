# 多用户改造说明（第 2 期：租户隔离 + 命令级权限）

> 本期落两件事：**MyBatis-Plus 租户插件自动隔离**、**命令级权限真正生效**。
> 参考对象：ruoyioffice（yudao-cloud）的 `TenantDatabaseInterceptor` / `TenantSecurityWebFilter`。
> 对应设计讨论见 `docs/SECKILL_PORTING.md` 第 7 节。

---

## 1. 改造前的两个真问题

| 问题 | 现象 | 根因 |
|---|---|---|
| 租户隔离靠手写 | `SysUserMapper` 里每个 `@Select` 自己拼 `tenant_id`，业务表一多必漏 | 没有框架级拦截，注释里已经出现"菜单是平台级、关联表按租户"的特例 |
| 权限校验是摆设 | `AppController` 有 `hasPermission()` 判断，但 `JwtAuthFilter` 只塞了 userId/tenantId/username | `LoginUser.permissions` / `roles` 永远是 null，`hasPermission()` 恒 false，`getRoles().contains()` 还会 NPE |

第二个是典型"骨架写了、数据没接上"——和 mini-mall 里 `CartDao.items()` 那个 500 是同一类问题：
**接口看起来对了，但没人验证过它真的跑通。**

---

## 2. 租户插件（自动拼 tenant_id）

### 新增文件

| 文件 | 作用 |
|---|---|
| `tenant/MallTenantLineHandler.java` | 实现 MP `TenantLineHandler`，从 `TenantContext` 取 tenantId 拼进 SQL |
| `config/MybatisPlusConfig.java` | 注册 `TenantLineInnerInterceptor` + 分页插件（顺序：租户在前） |

### 三种不拼条件的情况

```
1. TenantContext.isIgnore()          → 跨租户操作（登录查账号）
2. TenantContext.isPlatform()        → 平台超管(tenant_id=0) 看全部租户
3. 表在 mall.tenant.ignore-tables    → 平台级/内部表
```

`application.yml`：

```yaml
mall:
  tenant:
    enabled: true
    ignore-tables: sys_tenant,sys_menu,sys_audit_log
```

| 忽略表 | 为什么 |
|---|---|
| `sys_tenant` | 本身没有 `tenant_id` 列，拼了会 `Unknown column` |
| `sys_menu` | 平台级共享菜单（tenant_id=0），商户要靠它取权限 |
| `sys_audit_log` | `@Async` 线程没有 ThreadLocal，且实体已自带 tenantId，插件再拼会重复列 |

### fail-closed 设计

`getTenantId()` 在 `TenantContext.get() == null` 时返回 **-1**（不是 0）。
返回 0 会让未登录请求看到平台数据；-1 保证查不到任何业务数据。

### 显式例外：`@InterceptorIgnore`

`SysUserMapper` 的三个方法加了 `@InterceptorIgnore(tenantLine = "true")`：

- `findByUsername` —— 登录时还没 token，必须跨租户找账号
- `queryPermissions` / `queryRoles` —— RBAC 元数据按 userId 查，不该被租户条件干扰

> yudao 的做法是过滤器对 `tenant.ignore-urls` 调 `TenantContextHolder.setIgnore(true)`；
> 这里用方法级注解更精确：只有这三条 SQL 豁免，其余一律走插件。
> 两套机制都保留了：`JwtAuthFilter` 对 `/app/auth.login` 也会 `setIgnore(true)`。

### 业务表从此不写 tenant_id

`GoodsSpuMapper` 里一个租户条件都没有，`selectList(null)` 直接被插件改写：

```sql
-- shopadmin (tenant_id=1)
SELECT ... FROM goods_spu WHERE deleted = 0 AND tenant_id = 1

-- admin (tenant_id=0，平台超管)
SELECT ... FROM goods_spu WHERE deleted = 0
```

实测：插入一条 `tenant_id=2` 的商品后，shopadmin 仍只看到 3 件，超管看到 4 件。

---

## 3. 命令级权限（401 / 403 / 200）

### 数据流

```
LoginCmd 查库拿 permissions/roles
   ↓ 签进 JWT claims
JwtAuthFilter 解析 token → 还原完整 LoginUser（含权限）
   ↓
AppController 按 @MiniCmd(permission) 统一拦截
   ↓
超管放行 / 有权限放行 / 否则 403
```

改动文件：`JwtUtil.java`（generate 增加权限参数）、`LoginCmd.java`、
`JwtAuthFilter.java`（还原权限 + 白名单忽略租户）、`UserContext.java`（加 `hasRole` 防 NPE）、
`AppController.java`（用 `hasRole` 替代 `getRoles().contains`）。

### 新增验证命令

| serviceCode | permission | 用途 |
|---|---|---|
| `goods.list` | `goods:list` | 验证租户插件自动隔离 |
| `system.user.list` | `system:user:list` | 验证 403 分支 |

### 实测结果

```
未登录 goods.list                       → 401 请先登录
admin 登录                              → 6 权限 / super_admin
shopadmin 登录                          → 3 权限 / shop_admin
shopadmin → system.user.list            → 403 没有权限：system:user:list
admin     → system.user.list            → 200，count=2（超管看全部租户）
shopadmin → goods.list                  → 200，count=3（只见 tenant 1）
```

---

## 4. 已知的取舍（写清楚，别当没有）

1. **权限放 JWT 里 = 权限变更要等 token 过期**（当前 24h）。生产应改 Redis 会话：
   RuoYi-Vue-Plus 用 Sa-Token，yudao 用 OAuth2 令牌表，都能即时踢人/刷新权限。
2. **平台超管看全部租户**是 `isPlatform()` 一刀切。真实项目要按"数据范围"精细控制
   （yudao 的 `data-permission` starter、MC 的 `dataPrivilege` 表），不能所有请求都放开。
3. **异步线程没有租户上下文**：审计日志靠 `RequestEvent` 快照 + 忽略表解决。
   将来加 MQ 消费者，必须照抄这个模式（消息体带 tenantId，消费端手动 set/clear）。
4. **登录按 username 全局查**：现在 `(tenant_id, username)` 唯一，同名账号跨租户会取第一条。
   生产要加 `tenantCode` 参数或按域名解析租户。

---

## 5. 三个参考项目里，多用户该抄谁

| | MicroCommunity | ruoyioffice (yudao-cloud) | RuoYi-Vue-Plus |
|---|---|---|---|
| 技术栈年代 | 老（Eureka / fastjson / tk.mybatis / JSONObject） | 新（Nacos / Gateway / MP / Spring Security） | 新（Sa-Token / Redisson / MP） |
| 租户隔离 | 业务字段 `storeTypeCd` + `dataPrivilege` 表，手工 | **MP 租户插件自动拼 + 越权过滤器** | MP 租户插件 |
| 双端用户 | 无 | admin 端 / app 端两套 | sys_user + 客户端管理 |
| 结论 | 只抄服务拆分边界 | **多用户抄它** | 抄会话/限流，别整套换认证 |

本期实现完全按 yudao 的思路，因为它和 mall-pro 技术栈最接近（都是 MP + Spring Security）。
MC 的价值不在代码，在"13 个 service 怎么划边界"；RuoYi-Plus 是单体框架，
本地 `ruoyiplus/` 也只是笔记，没有微服务源码可参考。
