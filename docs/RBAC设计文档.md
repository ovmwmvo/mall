# mall-pro-learn：多租户 RBAC 权限设计

> 这份文档记录的是**你自己从零敲出来的**权限系统——从登录闭环到用户 CRUD，
> 再到实测中发现并修复的三个安全问题。每一个设计决策都标注了“为什么”，
> 因为理解 why 比记住 what 重要得多。
>
> 配套代码：`D:\file_java\mall-pro-learn\`（原 mall-pro 是参考答案）

---

## 一、整体设计：认证与授权分离

整个系统的权限体系建立在一个核心分界上：

```
┌─────────────────────────────────────────────┐
│  认证（Authentication）：你是谁？            │
│  → Spring Security + JWT 过滤器             │
│  → 结果：SecurityContext + UserContext      │
├─────────────────────────────────────────────┤
│  授权（Authorization）：你能做什么？         │
│  → @MiniCmd.permission + AppController      │
│  → 结果：放行 or 403                        │
└─────────────────────────────────────────────┘
```

**为什么分开**：认证是“一次性”的（登录时验证密码，之后靠 token），授权是“每次请求”的（不同命令要不同权限）。混在一起会导致每请求都查密码，或者权限写死在过滤器里。

**多租户叠加在两者之上**：每个用户属于一个 `tenant_id`，数据按租户隔离，角色也按租户隔离（同名角色各租户都有一份）。

---

## 二、数据库模型：六张表

### 2.1 表关系（ER）

```
sys_tenant（租户）
    │ 1
    │
    │ N
sys_user（用户） ──N:M── sys_role（角色） ──N:M── sys_menu（菜单/按钮）
    │                       │
    │ tenant_id             │ tenant_id
    └────── 全部业务表都带 tenant_id ──────┘
```

### 2.2 关键表字段

| 表 | 关键字段 | 说明 |
| --- | --- | --- |
| `sys_tenant` | id, tenant_code | 0 = 运营平台（可跨租户），1 = 示例商户 |
| `sys_user` | tenant_id, username, password, status, deleted | 唯一键 `(tenant_id, username)`——不同租户可同名 |
| `sys_role` | tenant_id, role_key | `super_admin`/`shop_admin`/`normal_user` |
| `sys_menu` | permission, menu_type | 权限码 `system:user:list`，M目录/C菜单/F按钮 |
| `sys_user_role` | user_id, role_id, tenant_id | 用户↔角色关联，三列联合唯一 |
| `sys_role_menu` | role_id, menu_id, tenant_id | 角色↔菜单关联 |

### 2.3 踩过的坑：`deleted=1` 导致登录失败

`findByUsername` 的 SQL 用了 INNER JOIN：

```sql
SELECT u.* FROM sys_user u
JOIN sys_user_role ur ON u.id = ur.user_id AND u.tenant_id = ur.tenant_id
JOIN sys_role r ON ur.role_id = r.id AND ur.tenant_id = r.tenant_id
WHERE u.username = #{username} AND u.deleted = 0 AND r.status = 1
```

**INNER JOIN 意味着用户必须有角色才能被查到**。新增用户没分配角色 → 查不到 → “用户名或密码错误”（其实是没角色）。这是本项目最有价值的一次排错：从“密码错”的表象挖到“RBAC 数据不完整”的根因。

**修复**：新增用户时自动分配 `normal_user` 角色（见第六节）。

---

## 三、认证链：JWT 如何自包含

### 3.1 登录时：签发 token

`LoginCmd.doCmd()` 五步：

```
查库 findByUsername → BCrypt.matches 比对密码 → status 检查
→ queryPermissions + queryRoles 查 RBAC
→ jwtUtil.generate(userId, tenantId, username, permissions, roles)
```

**关键修复**：`generate()` 最初只签了 userId/tenantId/username，权限和角色只在登录响应里给了前端。结果带 `permission` 的命令一调用就 NPE（`getRoles()` 为 null）。

**原则：JWT 要自包含——前端能拿到的权限，后端自己也得能从 token 恢复出来。**

token 里现在装了 5 类信息（token 从 188 字符涨到 381 字符）：

```java
claims.put("userId", userId);
claims.put("tenantId", tenantId);
claims.put("username", username);
claims.put("permissions", permissions);   // 权限码列表
claims.put("roles", roles);               // 角色标识列表
```

### 3.2 每次请求：JwtAuthFilter 注入上下文

```
Authorization: Bearer <token>
   ↓ substring(7) 去掉前缀
jwtUtil.parse() 验签 + 取 claims
   ↓
SecurityContext（框架用）：UsernamePasswordAuthenticationToken
UserContext（业务用）：LoginUser{userId, tenantId, username, permissions, roles}
TenantContext（业务用）：tenantId
   ↓
try { chain.doFilter(...) } finally { 两个 Context.clear() }
```

**两个必须记住的点**：

1. **条件必须是 `header != null && header.startsWith("Bearer ")`**——用 `&&` 不是 `||`。你在这个判断上错过两次（`!startsWith`、`== null ||`），导致带 token 的请求跳过解析或不带 token 的进解析块 NPE。
2. **finally 里必须 clear()**——线程池复用线程，不清会让下一个请求读到上一个用户的身份（多租户系统的致命 bug）。

### 3.3 ThreadLocal 快照

`UserContext` / `TenantContext` 都用 `static final ThreadLocal` 存当前请求的用户/租户。这样 Cmd 层任何地方都能 `UserContext.getUserId()` 拿身份，不用层层传参。

**但异步线程读不到 ThreadLocal**——这是事件链（审计日志）踩过的坑，见第五节。

---

## 四、授权链：权限码从数据库到菜单

权限码（如 `goods:list`）贯穿五处，一处拼错全链失效：

```
① sys_menu.permission 表定义
   "system:user:list"
        ↓
② 登录时 LoginCmd 查 RBAC → R.data.permissions[]
        ↓
③ 前端 store/user.js 存 info.permissions + localStorage
        ↓
④ 菜单 v-if="hasPermission('system:user:list')" → 决定显示
   hasPermission: 超管 roles 含 super_admin 直接 true；否则 permissions.includes(码)
        ↓
⑤ 后端 AppController 按 @MiniCmd(permission="...") 再校验一遍 → 决定放行
```

**为什么前端隐藏菜单还不够**：用户手敲 URL 或直接调接口能绕过前端。所以后端 `AppController.dispatch()` 必须再校验一次：

```java
MiniCmd meta = registry.meta(serviceCode);
if (meta != null && !meta.permission().isEmpty()) {
    if (!UserContext.isLogin()) throw new BizException(401, "请先登录");
    List<String> roles = UserContext.get().getRoles();
    if (!UserContext.hasPermission(meta.permission())
            && (roles == null || !roles.contains("super_admin"))) {
        throw new BizException(403, "没有权限：" + meta.permission());
    }
}
```

**踩过的坑**：
- `meta == null` 写成 `==` 而非 `!=` → 每个请求 NPE；
- `/app/auth.login` 写成 `/app/auth.log` → 登录接口被 Security 拦死；
- `seckill:config：list` 混了中文冒号 `：` → 字符串不匹配，菜单不显示；
- `getRoles()` 为 null → JWT 没带权限（见 3.1）。

---

## 五、命令模式：统一入口如何分发

### 5.1 结构

```
前端 call('system:user:list') → GET /app/system:user:list
   ↓ Vite 代理（开发）/ Nginx（生产）→ localhost:8089
AppController @GetMapping("/app/{serviceCode}") → dispatch()
   ↓
CmdRegistry.find("system:user:list") → UserListCmd 对象
   ↓
cmd.validate(params) → cmd.doCmd(params) → R.ok(data)
```

### 5.2 三个组件

| 组件 | 职责 | 关键机制 |
| --- | --- | --- |
| `Cmd` 接口 | 定义 `validate` + `doCmd` 两段式 | 校验失败时业务代码一行不执行 |
| `@MiniCmd` 注解 | 贴标签：`serviceCode` + `permission` | 运行时保留，Spring 反射读取 |
| `CmdRegistry` | 启动时扫描带注解的 Bean，建查找表 | `getBeansWithAnnotation` → `Map<String,Cmd>` |

**为什么用命令模式**：加新功能不用加 Controller，只要写一个 `@MiniCmd` 类，注册表自动发现。后端全站只有 `/app/{serviceCode}` 一个 URL。

### 5.3 BaseCmd 工具方法

`require(params,key)`（缺参数抛错）、`requireLong`（转数字）、`requireLogin`（没登录抛 401）。子类 validate 里一句话搞定校验。

---

## 六、三个实战增强（从实测发现的洞）

### 6.1 删除保护（不能删自己/超管）

`UserDeleteCmd.doCmd()`：

```java
Long id = Long.parseLong(params.get("id"));
if (id.equals(UserContext.getUserId()))          // 保护①
    throw new BizException(403, "不能删除当前用户");
List<String> roles = userMapper.queryRoles(id);
if (roles != null && roles.contains("super_admin"))  // 保护②
    throw new BizException(403, "不能删除超级管理员");
userMapper.deleteById(id);
```

**Java 坑**：`Long` 用 `.equals()` 不用 `==`——包装类 `==` 比对象地址，超过 127 会误判。
**设计要点**：业务规则放 `doCmd()`，`validate()` 只管参数格式。

### 6.2 自定义密码修改

不再写死 123456：

- 后端：`validate` 加 `require(params,"newPassword")`，`doCmd` 用 `encoder.encode(params.get("newPassword"))`；
- 前端 `api/system.js`：`resetPwd(id, newPassword)` → `call('system:user:resetPwd', {id,newPassword}, 'post')`；
- 弹窗：`ElMessageBox.prompt()` 带输入框，返回 `{ value }` 用对象解构取出。

**JS 坑**：函数签名漏参数却在函数体用 → ReferenceError（JS 运行时才报）；正则 `/\${6,}/` 把 `$` 转义成字面字符，应是 `/\S{6,}/`（正则字面量和模板字符串的 `${}` 是两套语法）。

### 6.3 新增用户自动分配角色（最小权限原则）

```
UserSaveCmd 新增分支：
  userMapper.insert(user)            → MyBatis-Plus 回填自增 id
  roleId = queryRoleIdByKey(tenantId, "normal_user")   → 按租户+role_key 查
  if (roleId != null) insertUserRole(tenantId, user.getId(), roleId)
```

**设计要点**：
- 分配 `normal_user` 而不是 `super_admin`——**最小权限原则**；
- 按 `tenant_id + role_key` 联合查角色——多租户下同名角色按租户隔离；
- `roleId != null` 防御——角色没配好时跳过而非 NPE；
- `@Insert` 注解写 INSERT（用 `@Select` 会拼成 `SELECT INSERT INTO...` 语法错误）。

数据库给两个租户各加了 `normal_user` 角色（id=3 属租户0，id=4 属租户1）。

---

## 七、事件链：审计日志与可插拔监听器

```
AppController.dispatch
   ↓ 把 tenantId/userId/username 从 ThreadLocal 取出做快照
publisher.publishEvent(new RequestEvent(...))
   ↓
AuditListener @Async → 算耗时 → insert sys_audit_log
PerfListener  @Async → log.info 打印耗时
```

**异步线程读不到 ThreadLocal**，所以身份字段必须装进事件对象传过去——这就是 `RequestEvent` 带 tenantId/userId/username 快照的原因。

**三个开关缺一不可**：`App.java` 加 `@EnableAsync`、`AppController` 注入 `ApplicationEventPublisher`、事件对象带快照字段。

**可插拔性**：注释掉任一监听器的 `@EventListener`，对应功能消失但主流程完全不受影响——这就是事件机制比硬编码调用强的地方。

---

## 八、踩坑速查表（血的教训）

| 现象 | 根因 | 修法 |
| --- | --- | --- |
| 登录 500，`getRoles()` null | JWT 没签权限/角色 | generate 加两个 claims，filter 恢复 |
| 带 token 仍 401 | `header == null \|\| startsWith` 判断反了 | `!= null && startsWith` |
| 每个请求 500 | `meta == null` 还调 `meta.permission()` | 改成 `!= null` |
| 登录接口 401 | 放行路径写成 `auth.log` | 核对每个字符串 |
| 菜单不显示 | 中文冒号 `：` 混进权限码 | 全英文冒号 |
| 用户删了还能访问 | 逻辑删除只改 `deleted=1` | 正常设计；需定期清理或物理删除 |
| 新增用户登录失败 | 没分配角色，INNER JOIN 查不到 | 自动分配 normal_user |
| 改密码后登录失败 | testuser 被删 + 无角色 | 恢复 deleted + 补角色 |
| selectPage 不分页 | 没配分页插件 Bean | MybatisPlusConfig 注册拦截器 |
| `userMapper` 为 null | 字段声明了但没构造器注入 | `private final` + 构造器赋值 |

**贯穿全局的教训**：
1. **手敲英文单词是 bug 温床**——`redicet`/`rediect`/`onMounter`/`defalut-active`/`auth.log`，从骨架注释复制粘贴；
2. **编译能过、运行才炸的错最阴险**——布尔条件反了、字符串漏字符、字段没注入，靠“打包→启动→端到端验证”这套流程兜底；
3. **改完必须重打包前先停进程**——Windows 不允许重命名被占用的 jar。

---

## 九、复习要点（面试向）

能用大白话讲清这几个问题，RBAC 就真懂了：

1. **JWT 为什么无状态？** 服务端不存登录态，身份全在 token 里，天然支持水平扩展；代价是权限变更要等 token 过期（或加 Redis 黑名单）。
2. **为什么用 ThreadLocal？** 请求级隔离身份，Cmd 层随用随取不用层层传参；代价是异步线程读不到，要手动做快照。
3. **RBAC 三表关系？** 用户 N:M 角色 N:M 菜单，中间两张关联表；本项目还叠了 tenant_id 做隔离。
4. **为什么前端鉴权不算数？** 用户可以绕过前端直接调接口，后端必须按 `@MiniCmd.permission` 再校验。
5. **逻辑删除的好处？** 数据可恢复、审计可追溯；代价是查询要带 `deleted=0`，唯一索引要包含 deleted 列。
6. **命令模式解决了什么？** 统一入口 + 命令注册表，新增功能零 Controller 改动。

---

*最后更新：2026-11-30 · C1 用户管理 + 三个增强全部验证通过*
