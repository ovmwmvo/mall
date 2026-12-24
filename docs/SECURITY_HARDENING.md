# mall-pro 安全加固手册

> 整理日期：2026-12-02
> 适用范围：`D:\file_java\mall-pro`（Spring Boot 3.2.5 + Vue 3 + MySQL + Redis）
> 关联文档：`ARCHITECTURE.md`、`MULTI_TENANT_NOTES.md`、`SECKILL_PORTING.md`、`TRI_CARRIAGE_PLAN.md`

---

## 0. 先回答「项目完工再加，还是加完再继续」

**结论：两个都不选。既不要等完工统一加，也不要现在一次性全加。按「返工成本」拆成四批，绑到功能里程碑上。**

| 批次 | 时机 | 内容性质 | 为什么是这个时机 |
|---|---|---|---|
| **M0** | **现在立刻** | 横切地基：异常脱敏、输入校验框架、默认拒绝、安全响应头 | 后补要改**所有** Cmd/Controller，返工量随功能数线性增长。现在只有 5~6 个命令，是成本最低的窗口 |
| **M1** | **随每个功能顺手做** | 对象级越权、幂等、金额/库存校验、状态机 | 这些不是独立任务，是「每个功能自带的属性」，不可能事后统一补 |
| **M2** | **功能完工后集中加** | 请求签名 + nonce、限流、HTTPS/HSTS、密钥外置、依赖扫描 | 全是**外层壳**，靠 Filter / `ResponseBodyAdvice` / Nginx 挂上去，不改业务代码，晚加零返工 |
| **M3** | **部署上线前** | 证书、最小权限账号、备份、渗透自查、应急预案 | 运维与合规动作，跟代码无关 |

**三条决策依据**

1. **返工成本曲线**：横切关注点（异常结构、参数校验、权限判定入口）一旦定型，后面每加一个命令都要按它的规矩写。等做完秒杀、订单、支付再改，改动点翻倍。你现在恰恰已经把 `AppController` 统一入口、`CmdRegistry`、`BaseCmd` 搭好了 —— **这是加横切层最理想的时刻，一个点管住所有命令**。
2. **外层盔甲可以后穿**：签名验签、限流、响应头、HTTPS 都挂在过滤器链或网关上。用 `HttpServletRequestWrapper` 解密 / 验签后把参数塞回 request，`@RequestParam Map<String,String>` 和全部 Cmd 一行都不用动。所以 M2 完全不存在"早加更省事"的理由。
3. **学习节奏**：本项目定位是「参考实现 + 文档」，主线是学架构与代码审计。一次性塞 40 条安全措施会把主线打断。M0 只有 4 项，做完马上回到功能开发，M1 变成写新 Cmd 时的肌肉记忆。

> 一句话记法：**横切地基现在打，逐个功能随手补，外层盔甲完工穿，上线之前做运维。**

---

## 1. 现状核查（对当前代码逐条审计）

### 1.1 已经做对的，别重复造轮子

| 项 | 位置 | 说明 |
|---|---|---|
| 密码哈希 | `LoginCmd.java:49`、`db/data.sql` | BCrypt（`encoder.matches`），没有明文/MD5 |
| 认证与授权 | `JwtAuthFilter` + `AppController:64-73` | JWT 无状态、权限/角色签入 claims 并还原、`@MiniCmd(permission)` 统一拦截 |
| JWT 算法锁定 | `JwtUtil.java:55` | `verifyWith(SecretKey)` 按密钥类型锁定 HMAC，天然拒绝 `alg:none` 与算法混淆 |
| 多租户隔离 | `MallTenantLineHandler` + `MybatisPlusConfig` | SQL 自动拼 `tenant_id`，平台超管放行，平台表忽略 |
| 内部调用防伪 | `ContextPropagationFilter` | 非法内部令牌直接 403，外部伪造 `X-Mall-*` 头被拒 |
| ThreadLocal 清理 | `JwtAuthFilter:83-86` | `finally` 里 clear，避免线程池复用串号 |
| 异常统一收口 | `GlobalExceptionHandler` | 前端永远拿到 `R{code,msg,data}` 结构 |
| 校验依赖 | `pom.xml:47-50` | `spring-boot-starter-validation` 已引入（**但还没用起来**） |
| 并发防护 | `SECKILL_PORTING.md` 规划中 | 原子扣减、Redis 锁、唯一索引幂等、Redis 全局令牌桶 |

### 1.2 待修清单（按风险从高到低）

| # | 风险 | 位置 | 问题 | 建议 |
|---|---|---|---|---|
| 1 | **高** | `SecurityConfig.java:49-52` | `AllowedOriginPatterns("*")` + `allowCredentials(true)` 是最危险的 CORS 组合，任意站点可带凭证跨域读数据 | 改成显式白名单（`http://localhost:5173` 等），生产只放正式域名 |
| 2 | **高** | `SecurityConfig.java:40` | `anyRequest().permitAll()` 是**默认允许**。任何没标 `@MiniCmd(permission)` 的命令都裸奔；以后新增非 `/app/**` 端点也全放行 | 改**默认拒绝**：`/app/**` 走 Cmd 层校验，其余 `authenticated()`；新命令强制要求声明权限 |
| 3 | **高** | `AppController.java:90`、`GlobalExceptionHandler.java:29` | `"系统异常：" + e.getMessage()` 把异常信息回显给前端，可能带出表名、SQL、包路径 | 后端 `log.error` 记全文 + traceId，前端只回固定文案 |
| 4 | **高** | `application.yml:9-10, 36, 41` | 数据库 `root/123456`、JWT secret、内部调用 token 全部明文硬编码（内部 token 还是 `change-me`） | 环境变量 / 配置中心注入；内部 token 必须换掉并定期轮换 |
| 5 | **中** | `LoginCmd.java:40-51` | 登录接口无失败锁定、无验证码、无限流 → 可暴力破解 | 同一用户名/IP 失败 N 次锁定 + 渐进延迟，Redis 计数 |
| 6 | **中** | `application.yml:37` | JWT 有效期 24h，且无 refresh、无登出黑名单、权限变更不即时生效（`JwtUtil.java:34-35` 注释已自认） | 缩短到 15~30min + refresh token 轮换；登出写 `jti` 黑名单；或改 Redis 会话 |
| 7 | **中** | `BaseCmd.java:11-28` | 只有「非空」和「能转 long」，缺长度、范围、枚举、白名单、格式校验 | 补 `requireRange` / `requireEnum` / `requirePattern` / `maxLength`，或改用 Bean Validation DTO |
| 8 | **中** | `application.yml:23` | `StdOutImpl` 把全量 SQL（含参数）打到 stdout，生产日志会泄露手机号、金额 | 生产关掉，改文件日志 + 脱敏 |
| 9 | **中** | `application.yml:8` | `useSSL=false`，应用到本地 MySQL 的链路不加密 | 生产改 `useSSL=true` + `requireSSL` + 证书校验 |
| 10 | **中** | `db/data.sql:16,20` | 两个账号共用同一个固定 BCrypt 哈希（复制粘贴），且默认口令 `123456` | 每用户独立 salt（BCrypt 本身已随机 salt，别复用）；生产强制首登改密 |
| 11 | **低** | `SecurityConfig.java:34` | `csrf.disable()` 目前**合理**（无状态 JWT + 不依赖 Cookie），但前提要写清 | 若以后把 token 放 Cookie，必须重开 CSRF 或改用 SameSite + 双提交令牌 |
| 12 | **低** | 全局 | 无 traceId、无安全事件告警、无依赖漏洞扫描 | 见 §2-H |

### 1.3 实战复核：mall-pro-learn（2026-12-09）

> 本节不覆盖上面的原始清单。§1.2 写于 12-02、适用 `mall-pro` 本体，行号也与 learn 不一致；
> learn 经过第 9–12 期改造后，部分结论已失效，同时出现了清单没记下来的新风险。
>
> **复核方法**：不读文档结论，直接读源码 + `curl` 实测。先 `grep` 定位 → 读实现 → 对可疑项实际打请求验证。

#### 🔴 P0 新发现：默认允许不是理论风险，已被三个命令坐实

漏洞链路（四层都"合理"，叠在一起就成了洞）：

```
1. SecurityConfig.java:64     anyRequest().permitAll()       → 请求全部放行
2. JwtAuthFilter.java:76-88   无 Authorization 头时静默跳过   → 不拦截、不报错
3. AppController.java:114-124 仅当 permission 非空才查登录     → 空 permission = 匿名直达 doCmd()
4. @MiniCmd 未声明 permission → doCmd() 直接执行
```

统计：47 个 `@MiniCmd` 中 **28 个未声明 permission**，其中 23 个连 `requireLogin()` 都没有。

实测（2026-12-09，经网关 48080，`curl` 不带任何认证头）：

```
GET /app/seckill:reconcile   → {"code":200,"data":[],"msg":"success"}   ← 匿名对账成功
GET /app/system:user:list    → {"code":401,"msg":"请先登录"}            ← 对照组（有 permission）
```

三个完全不设防的命令（无 permission、无 `requireLogin`、`doCmd` 不读 `UserContext`）：

| serviceCode | 实际执行 | 影响 |
|---|---|---|
| `seckill:reconcile` | `service.reconcileAll()` | 经营数据暴露（只读） |
| `seckill:compensate` | `service.compensate()` | **写库补单** |
| `seckill:warmUp` | `seckillService.warmUp(spuId)` | **写 Redis 缓存** |

订单 / 地址 / 购物车类命令虽然同样没标 permission，但 `doCmd` 把 `UserContext.getUserId()`（匿名时返回 `null`）拼进 SQL 的 `user_id = null`，靠查询不匹配挡住。这是 **fail-closed by accident（偶然安全）**，不是设计安全：任何新增的"不按 userId 过滤"的命令都会直接裸奔。

修复方向（M0）：在 `AppController.dispatch()` 入口统一 `requireLogin()`，只对白名单（登录 / 注册 / 内部回调）放行；**permission 为空的语义应是"登录即可"，而不是"匿名可调用"**。

#### 逐条复核结果

| # | 原结论 | 12-09 实测 | 处置 |
|---|---|---|---|
| 1 | CORS 通配 + 凭证 | 确认过；**已修 12-09**：两个 SecurityConfig 改 `setAllowedOrigins` + `@Value("${mall.cors.allowed-origins:...}")`，默认放本地 Vite 端口，生产用 `MALL_CORS_ORIGINS` 覆盖。实测合法源 200 带 allow-origin、evil.example 直接 403。**12-10 补 5175**：拆出业主端后忘同步白名单，浏览器点注册全 403——curl 不带 Origin 测不出来，必须带 `-H "Origin: ..."` 复现。新增前端应用时同步此处 | ✅ 已修 P1 |
| 2 | 默认允许 | 确认，且比原文描述更严重（见上 P0）；**已修 12-09**：两个 AppController 的 dispatch 加 `allowAnonymous` 闸门，默认必须登录；三个匿名命令显式开白名单。实测匿名调 seckill:compensate 从 200 变 401，带 token 恢复 200 | ✅ 已修 P0（文档 12-11 订正漏写的状态） |
| 3 | 异常回显 | 确认过；**已修 12-09**：真正的收口点是两个 `AppController.dispatch()` 的兜底 catch（比 GlobalExceptionHandler 更靠前，异常到不了它）—— `GlobalExceptionHandler` 也同步改了。日志记全文 + traceId，前端只回固定文案。实测超长 pageSize 返回 `系统异常，请联系管理员（traceId: xxxx）`，不再泄露 `For input string: "..."` | ✅ 已修 P1 |
| 4 | 明文硬编码口令 | **已修**（12-08 改强口令 + Nacos 配置中心 + `.env.local`） | 文档过时，关闭 |
| 5 | 登录可爆破 | **已修 12-11**：新增 `LoginGuardService`（两进程各一份），Redis 失败计数 + 临时锁定——连续错 N 次锁 M 分钟（默认 5 次/5 分钟，`mall.login.*` 可配）。锁定期内直接拒绝、不查库不比 BCrypt；登录成功清零；账号维度隔离（C 端 `tenantId:username`，后台 `username`）。接入 `auth.login` + `member.login`。**12-21 补完**：图形验证码（`auth.captcha`/`member.captcha`，SVG 零依赖，失败 2 次后必须带）+ IP 维度限流（`login:ipRate:{ip}` 30 次/分钟；`login:lock:ip:{ip}` 失败 15 次封禁；`ClientIpContext` 取 XFF 末段）；见 `docs/refresh复用检测与登录防护改造.md`。测试 7 + 7 例 | ✅ 已修 P2 |
| 6 | JWT 24h 无 refresh | 确认 `expiration-ms: 86400000`；**已修 12-21**：access 30 分钟 + refresh 7 天一次性轮换（`auth.refresh` / `member.refresh`，Redis `jwt:refresh:*`），前端 401 静默续期；见 `docs/双token与refresh轮换改造.md` | ✅ 已修 P2 |
| 7 | 参数校验弱 | **已修 12-11**：新增 `ParamValidator` 桥接（两个进程各一份），用 `DataBinder` 把 Map 绑到带 `jakarta.validation` 注解的 Req DTO，`BaseCmd.checkBean()` 一行调用。迁移了 CartAddReq（数量 1~999，堵住负数）、PageReq（pageSize 1~100，堵住超大分页撑爆）、MemberRegisterReq（@Pattern/@Size/@NotBlank）；违规统一 `BizException(400, 文案)` 走既有脱敏链路。DTO 放 server 模块，api 保持零依赖。测试 10 例 | ✅ 已修 P2 |
| 8 | StdOutImpl | 确认过；**已修 12-09**：三个服务的 yml 都改成 `Slf4jImpl`，需要看 SQL 时用 `--logging.level.com.mallpro.mapper=debug` 临时打开 | ✅ 已修 P1 |
| 9 | `useSSL=false` | 确认，本地内网链路 | 未修 P3（生产改） |
| 10 | data.sql 共用 hash + 默认口令 | 业务测试口令 `123456` **有意保留**（不是连接口令）；**已闭环 12-22**：两进程 `DefaultPasswordGuard` + claim + 入口闸门 + 续期重判（开关默认关、prod 打开），见 `docs/默认口令强制改密与按钮级权限改造.md` | ✅ 已闭环 |
| 11 | `csrf.disable()` | 确认合理（无状态 JWT） | 维持 |
| 12 | traceId / 依赖扫描 | traceId 已修 12-09；**依赖扫描 2026-12-22 已补**：父 pom 加 OWASP Dependency-Check 13.1.0（手动跑、failBuildOnCVSS=7），两端 `npm audit --omit=dev` 基线 0 漏洞，见 `docs/SpringBoot升级与依赖扫描.md` | ✅ 已修 P2 |

#### P1 修复时的补充发现（2026-12-09 当天）

改异常回显时踩到的坑：只改 `GlobalExceptionHandler` **不生效**——两个 `AppController.dispatch()`
的兜底 `catch (Exception e)` 位于更外层，异常在那儿就被 `R.fail(500,"系统异常："+e.getMessage())`
收口了，根本到不了 `@RestControllerAdvice`。

**审计教训**：看到"全局异常处理器"不要假定所有异常都经过它。要沿着调用栈找一遍所有 catch 块，
确认真正的最外层收口点在哪。实测验证也证明必要——改完 Handler 后打超长 pageSize，
响应仍是旧文案；改了两个 AppController 的 catch 才变成脱敏文案。

修复统一为：`log.error(... traceId, e)` 记全文 + `R.fail(500, "系统异常，请联系管理员（traceId: xxxx）")`。

#### §2 防护全景的两处订正

- **A01「对象级归属未做」结论过时**：`AddressListCmd`、`CartAddCmd`、`OrderDetailCmd` 等已用 `UserContext.getUserId()` 做归属过滤。但覆盖是否完整仍需逐个过一遍——审计方法是「列出所有接收 `id` 参数的 Cmd → 检查其 SQL 是否带 `user_id` 条件」。

  **2026-12-09 逐个核实完成（覆盖完整，无需补代码）**：17 个接收 `id` 的 Cmd 全部有归属约束，分三种写法——
  ① 地址域 4 个（`AddressDelete/Detail/SetDefault/Update`）经父类 `BaseAddressCmd.findOwned()` 统一校验 `user_id`；
  ② 订单域 6 个（`OrderDetail/Cancel/Pay/Finish/UpdateAddress/CartRemove/CartUpdate`）用 `user_id + user_type` 双条件，
     `OrderDeliverCmd` 是例外——商家发的是**买家**订单，按 `deliverByTenant(id, tenantId)` 隔离，语义正确；
  ③ system 域 5 个（`TenantDisable/Enable/Update`、`UserDelete/ResetPwd`、`MenuDelete`）是平台级操作，
     用 `requirePlatformAdmin()` 而非 user_id，符合权限模型。
  审计时 grep 单文件看到 `AddressDeleteCmd` 归属计数为 0 是假警报——校验在父类，子类只调 `findOwned(id)`。

  **2026-12-23 复核订正**：上面「覆盖完整，无需补代码」只适用于当时 17 个 Cmd。随着新命令加入，
  全量复核 68 个 `@MiniCmd` 后发现 7 个按 id 写命令缺租户归属（`UserSave/Delete/ResetPwd`、`RoleSave/AssignMenu/MenuIds`、`GoodsSave`），
  已用 `BaseCmd.requireSameTenant()` 统一修复并补回归用例；矩阵见 `docs/A01归属覆盖与设备限流及响应脱敏改造.md` §一。
- **A06「依赖漏洞扫描未做」确认属实**（2026-12-09 当时）：三个 pom 均无相关插件。
  → **2026-12-22~23 已闭环**：父 pom 加 OWASP Dependency-Check 13.1.0 + `owasp-suppressions.xml` 精确抑制，
  正式基线全 5 模块 `BUILD SUCCESS`（active=0）；Boot 4.0.11 升级后 OSV 0 命中、前端两端 `npm audit` 0 漏洞；
  `.github/workflows/security-scan.yml` 四道 CI 闸门已上线，见 `docs/SpringBoot升级与依赖扫描.md` §七。

---

## 2. 防护全景：8 层 × 4 阶段

标记：`[M0]` 现在 / `[M1]` 随功能 / `[M2]` 完工后 / `[M3]` 上线前

### A. 传输与接入层 —— 防「链路上的第三方」

| 手段 | 防什么 | 本项目落地点 | 阶段 |
|---|---|---|---|
| HTTPS + TLS 1.2/1.3，禁用弱套件 | 嗅探、中间人、篡改 | Nginx / 网关证书；`server.ssl.*` | M2 |
| HSTS (`max-age` + `includeSubDomains`) | 首次 HTTP 降级攻击 | Nginx 响应头 | M2 |
| 安全响应头：CSP、`X-Content-Type-Options: nosniff`、`X-Frame-Options: DENY`、`Referrer-Policy`、`Permissions-Policy` | XSS、点击劫持、MIME 嗅探 | `SecurityConfig` 的 `headers()` 或 Nginx | M0（成本低，先加） |
| CORS 白名单 + 禁通配凭证 | 跨域窃数据 | `SecurityConfig:47-55` | M0 |
| 网关 / WAF、IP 黑白名单、URI 频率限制 | 扫描器、爆破、CC | Nginx / Spring Cloud Gateway | M2 |
| 服务间 mTLS 或内网隔离 | 内网横向移动 | 三架马车拆微服务后 | M3 |

### B. 认证与会话层 —— 防「冒充别人」

| 手段 | 防什么 | 落地点 | 阶段 |
|---|---|---|---|
| BCrypt/Argon2 + 独立 salt | 拖库后口令被还原 | ✅ 已有 | — |
| 登录失败锁定 + 验证码 + 渐进延迟 | 暴力破解、撞库 | ✅ `LoginGuardService`（账号/IP 双维度 + IP 速率）+ `CaptchaService`（2026-12-21） | 已完成 |
| 短时 JWT + refresh 轮换 + `jti` 黑名单 | token 泄露、无法登出 | `JwtUtil` / `JwtAuthFilter` | M2 |
| 密钥外置 + 定期轮换 | 源码泄露导致全量伪造 token | `application.yml` → 环境变量 | M2 / M3 |
| 敏感操作二次验证（改密、支付、提现） | 会话被劫持后的高危操作 | 新增 Cmd 时 | M1 |
| 多点登录控制 / 异地登录提醒 | 账号共享、盗号 | Redis 会话表 | M2 |

### C. 授权与越权层 —— **Web 头号漏洞，最该花时间**

| 手段 | 防什么 | 落地点 | 阶段 |
|---|---|---|---|
| 垂直越权：权限标识 | 普通用户调管理接口 | ✅ `@MiniCmd(permission)` 已有 | — |
| **默认拒绝** | 漏标注解的接口裸奔 | `SecurityConfig:37-41` | **M0** |
| **水平越权：对象级归属校验** | 改 `orderId` 看别人订单、改 `addressId` 用别人地址 | 每个查询/更新 Cmd 强制 `AND user_id = UserContext.getUserId()` | **M1** |
| 租户隔离 + 禁止前端传 `tenant_id` | 跨租户数据 | ✅ 拦截器已有；但要拒绝 params 里的 `tenant_id` / `userId` 覆盖 | M0 |
| 接口级 + 数据级双层 | 只堵 URL 不堵数据 | 统一入口 + Mapper | M1 |
| 权限变更后旧 token 失效 | 降权后仍能操作 | Redis 会话 / 版本号 claims | M2 |

> 代码审计视角：`MallTenantLineHandler` 只保证"不跨租户"，**不保证"不跨用户"**。同一个租户里 A 用户查 B 用户的订单，租户拦截器是放行的。这是后续做订单模块时必须自己补的一刀。

### D. 输入与输出层 —— 防「注入与信息泄露」

| 手段 | 防什么 | 落地点 | 阶段 |
|---|---|---|---|
| 参数白名单：类型/长度/范围/枚举/正则 | 畸形参数、溢出、逻辑绕过 | `BaseCmd` 补工具方法 | **M0** |
| MyBatis 永用 `#{}` 禁 `${}` | SQL 注入 | 所有 Mapper XML | M1 |
| 输出编码 + CSP + 富文本白名单 | XSS | 前端 `v-text` / 后端转义 | M0 / M1 |
| 统一错误码 + 异常脱敏 + traceId | 泄露表名/SQL/堆栈 | `AppController:90`、`GlobalExceptionHandler:29` | **M0** |
| 响应字段脱敏（手机号、身份证、金额精度） | 敏感数据外泄 | ✅ 2026-12-23 完成：`MobileMaskSerializer` + `MobileMaskSerializerJ2`（Jackson 3/2 双注解），4 个实体 phone 响应打码、库内明文不动 | M1 |
| 上传：魔数校验、大小限制、隔离存储、禁执行 | 木马 getshell | 新增上传 Cmd 时 | M1 |
| 数组/批量长度上限 | 请求体 DoS | 统一入口 | M0 |
| 禁 `${}` 之外还需防：命令注入、路径穿越、SSRF、XXE、不安全反序列化 | RCE / 读文件 / 打内网 | 代码审计自查 | M1 |

### E. 业务逻辑与风控层 —— 秒杀场景最相关

| 手段 | 防什么 | 落地点 | 阶段 |
|---|---|---|---|
| 幂等：唯一索引 / 幂等 token | 重复下单、重复支付 | ✅ `uk_order_seckill` 已验证 | M1 |
| 防重放：timestamp + nonce + 签名 | 抓包重放 | 新增 `RequestSignFilter` + Redis | M2 |
| 限流：全局令牌桶 / 用户维度 / 设备维度 | 刷接口、CC | ✅ 用户维度 + 设备维度限流均完成（2026-12-23/24：`UserRateLimitFilter` 两进程同构 + Lua 桶 TTL，fail-open；`X-Device-Id` 前端持久化；2026-12-24 渗透自查实测 429 + `RATE_LIMIT_HIT`） | M2 |
| **服务端定价**：绝不信任前端传的 `price` | 改价漏洞 | 订单/结算 Cmd | **M1** |
| 库存原子扣减 + 锁 + 看门狗续期 | 超卖 | ✅ 已有 | — |
| 订单状态机合法性 | 跳过支付、重复退款 | 订单 Cmd | M1 |
| 人机验证 / 设备指纹 / 黑名单 | 黄牛、脚本 | 秒杀前置 | M2 |
| 金额与数量为非负、上限、精度校验 | 负数刷余额 | `BaseCmd` | M0 |

### F. 数据与存储层

| 手段 | 落地点 | 阶段 |
|---|---|---|
| 数据库最小权限账号（禁 DROP / FILE / 跨库） | MySQL 授权 | M3 |
| 敏感字段加密存储或脱敏 | 手机号、身份证 | M1 |
| `useSSL=true` 加密数据库连接 | `application.yml:8` | M2 |
| 审计日志不可篡改 + 独立留存 | `SysAuditLog` | M2 |
| 备份 + 恢复演练 | 运维 | M3 |

### G. 运行时与供应链

| 手段 | 落地点 | 阶段 |
|---|---|---|
| 依赖漏洞扫描（OWASP Dependency-Check / `npm audit`） | CI | M2 |
| 关闭生产 Actuator / Swagger / H2 Console 暴露 | `application.yml` | M2 |
| 关 SQL 全量日志、统一错误页、不暴露框架版本 | `application.yml:23` | M2 |
| 容器非 root、只读文件系统 | 部署 | M3 |
| 密钥不进 Git（含 `.env`、前端 bundle） | `.gitignore` | M0 |

### H. 监控与响应

| 手段 | 落地点 | 阶段 |
|---|---|---|
| 全链路 traceId（前端也能回传排查） | Filter + `R` | M0 |
| 安全事件告警：高频登录失败、越权 403、签名失败、异常 500 | `AuditListener` / 日志 | M2 |
| 限流降级开关、应急预案 | 配置中心 | M3 |
| 定期代码审计 + 渗透自查（自己练手） | — | M3 |

---

## 3. OWASP Top 10 (2021) 对照

| 编号 | 风险 | 本项目现状 | 主要防线 |
|---|---|---|---|
| A01 | 失效的访问控制 | ✅ 2026-12-23 全量复核 68 个 Cmd 并修复 7 个跨租户按 id 写缺口（`requireSameTenant`），见 `docs/A01归属覆盖与设备限流及响应脱敏改造.md` | C 层全部，M0 + M1 |
| A02 | 加密机制失效 | ⚠️ 口令已 BCrypt，但密钥明文、DB 连接不加密 | B / F，M2 |
| A03 | 注入 | ✅ 参数绑定为主，但 `${}` 需持续自查 | D，M0 + M1 |
| A04 | 不安全设计 | ⚠️ 默认允许、无威胁建模 | C / E，M0 |
| A05 | 安全配置错误 | ⚠️ **问题最集中**：CORS 通配、异常回显、SQL 日志、默认口令 | §1.2 前 10 条，M0 + M2 |
| A06 | 自带组件有漏洞 | ✅ 2026-12-23 已闭环：OWASP 全 5 模块 BUILD SUCCESS（active=0）+ OSV 0 命中 + 前端 npm audit 0 漏洞 + CI 闸门（`.github/workflows/security-scan.yml`；2026-12-24 起因未配 `NVD_API_KEY` 限流超时，OWASP 步临时非阻断，OSV/npm audit 仍阻断，配 key 后恢复） | G，已完成 |
| A07 | 身份识别与认证失效 | ✅ 失败锁定 + 验证码 + IP 维度限流；access 30min + refresh 7d 轮换 + 撤销 + 强制改密；refresh 改 httpOnly Cookie（2026-12-22） | B，已完成 |
| A08 | 软件与数据完整性失效 | ⚠️ 无签名、无依赖校验 | E 签名 / G，M2 |
| A09 | 安全日志与监测失效 | ⚠️ 有审计但无告警、无 traceId | H，M0 + M2 |
| A10 | SSRF | ✅ 当前无外链拉取功能；拆微服务/加支付回调后要防 | D，M1 |

> 结论：你当前最集中的失分项是 **A05 安全配置错误** 和 **A01 访问控制**，都不是靠"加密传输"能解决的。

---

## 4. 「传输加密」在这套体系里的准确定位

承接上一轮讨论：request/response 应用层加密属于 **G 类「提高攻击成本」**，不是安全边界。

| | 方案 A：签名 + nonce（推荐先做） | 方案 B：AES-GCM 加密 body（可选） |
|---|---|---|
| 真正挡住 | 重放、参数篡改 | 抓包看明文、脚本直接改参 |
| 挡不住 | 明文可见（但 Web 前端本来就守不住） | **客户端逆向**：F12 下断点读 JS 密钥 / Hook 加密函数 |
| 改动面 | 前端 `request.js` 拦截器 + 新增 `RequestSignFilter`，**Cmd 零改动** | `HttpServletRequestWrapper` + `ResponseBodyAdvice`，Cmd 零改动 |
| 副作用 | 几乎无 | GET 变长密文、审计日志看不到明文、压测脚本/curl 全废、调试困难、性能损耗 |
| 阶段 | **M2** | M2 之后，且只当反爬手段，别当安全手段 |

**HTTPS 已经解决了链路窃听**；Web 前端的 JS 和密钥是公开的，所以应用层加密本质是混淆（类比 Java 的 ProGuard），提高的是自动化攻击门槛，不是系统安全性。密文进 `AppController` 后必然还原成明文才进 `cmd.validate()`，注入和越权一个都没修掉。

---

## 5. 四批里程碑（可直接照着做）

### M0 — 现在，约半天（横切地基，会后补返工）

1. `GlobalExceptionHandler.java:29` / `AppController.java:90` → 固定文案 + traceId，异常全文只进日志
2. `SecurityConfig.java:37-41` → 改默认拒绝；`47-55` → CORS 白名单；补安全响应头
3. `BaseCmd.java` → 补 `requireRange` / `requireEnum` / `requirePattern` / `maxLength`；统一入口拒收 `tenant_id`、`userId`、`price` 等敏感参数
4. 新增 `TraceIdFilter`；`.gitignore` 排除 `.env`；`application.yml` 的密钥改为 `${MALL_JWT_SECRET:...}` 占位

**验收**：`curl` 打一个不存在的 Cmd 返回 401/404 而非业务数据；故意触发 500，响应里不含 SQL/类名；跨域用非白名单 Origin 被拒。

### M1 — 随每个功能（写新 Cmd 时的检查表）

- [ ] `validate()` 覆盖所有入参的类型/范围/枚举
- [ ] 涉及订单/地址/购物车：强制 `user_id = UserContext.getUserId()`
- [ ] 金额取数据库价，不读 params 里的 `price`
- [ ] 写操作有幂等键
- [ ] 状态流转符合状态机
- [ ] `@MiniCmd(permission=...)` 已声明
- [x] 响应里手机号等字段已脱敏（2026-12-23：`MobileMaskSerializer` / `MobileMaskSerializerJ2` 双注解，Jackson 3/2 兼容，4 个实体 phone，见 `docs/A01归属覆盖与设备限流及响应脱敏改造.md` §三）

### M2 — 功能完工后集中加（外层壳，零返工）

- [x] `RequestSignFilter`（HMAC-SHA256 + timestamp ±5min + Redis nonce `SETNX`）+ 两端 `request.js` 签名拦截器（2026-12-23 移植到 learn，开关 `MALL_SIGN_ENABLED` 默认关、生产开，见 `docs/请求签名与nonce防重放改造.md`）
- [x] 登录失败锁定 / 验证码 / IP 维度限流；JWT 缩短 + refresh + `jti` 黑名单 + refresh httpOnly Cookie（2026-12-21~22 完成，学习版）
- [x] 用户维度 + 设备维度限流（2026-12-23：`UserRateLimitFilter` 两进程同构，按「用户 + 命令」与「设备 + 命令」Lua 令牌桶；两端前端生成并持久化 `X-Device-Id`，见 `docs/用户维度限流改造.md`、`docs/A01归属覆盖与设备限流及响应脱敏改造.md` §二）
- [x] HTTPS + HSTS + 安全响应头复核；`useSSL=true`（2026-12-23：`SecurityHeadersFilter` 网关统一补 7 类头，HSTS 仅 `ssl` profile + scheme/Forwarded-Proto 确认为 https 时发；四处 datasource `useSSL=true`，本机 MySQL 8 实测 TLSv1.3。见 `docs/上线前配置收敛与安全事件告警.md` §二）
- [x] 密钥全部外置并轮换；关 `StdOutImpl`；关生产 Actuator/Swagger（2026-12-23 收口：`.env.local` + Nacos 占位符 + 轮转台账 + `check-secrets.ps1` 已有；`StdOutImpl` 早在 2026-12-09 P1 换成 `Slf4jImpl`；本轮新增 `SecretPreflight` 生产 fail-fast 自检与四模块 `application-prod.yml` 收敛 Actuator 为仅 health；项目从未引入 Swagger。见同上 §一）
- [x] `mvn org.owasp:dependency-check-maven:check`（父 pom 已配 13.1.0，按需手动跑）+ `npm audit --omit=dev`（两端基线 0 漏洞，2026-12-22）
- [x] 安全事件告警规则（2026-12-23：7 类 `[SECURITY_EVENT:XXX]` 代号埋点两进程共 14 处 + 11 条阈值规则 + `docs/deploy/security-alert.ps1` 只读扫描器，退出码 1 触发推送；见 `docs/上线前配置收敛与安全事件告警.md` §三）

> 至此 M2 十项全部打勾。M3 已落地证书 truststore 与最小权限 DB 账号（2026-12-23），
> 详见 `docs/M3-证书truststore与最小权限DB账号.md`；剩余：非 root 容器逐个 target 复测、
> 备份恢复演练、渗透自查实测与应急联络人填实（清单见 `docs/M3-渗透自查与应急预案清单.md`）。

### M3 — 部署上线前

- [x] 证书 truststore + 最小权限 DB 账号（2026-12-23：`verifyServerCertificate=true` 四 URL 生效、
  三账号表级授权 + `REQUIRE SSL`，正负向均实测，见 `docs/M3-证书truststore与最小权限DB账号.md`）
- [x] 非 root 容器（2026-12-24 learn 侧四镜像 `up -d --build` 实跑通过，`docker exec id` 四容器均 `uid=10001(mallpro)`、PID 1 为 `mallpro`；停宿主机四服务后容器网关 8443 HTTPS 独立承载六类请求与 ES IK 搜索全绿，见 `docs/deploy/M3_CHECKLIST.md`）；备份与恢复演练 ✅ learn 侧 2026-12-24 复演通过（两库 20 表逐表行数/列数/排序规则一致，临时库已清理）
- [x] 默认口令**强制首登**修改（2026-12-22 已完成：`DefaultPasswordGuard` / `mustChangePassword` claim / 两进程前置闸门 / 续期重判 / 前端不可关闭弹窗，见 `docs/默认口令强制改密与按钮级权限改造.md`）、内部令牌轮换（2026-12-03 已演练平滑轮换）
- [x] 渗透自查实测（2026-12-24：`docs/deploy/penetration-selfcheck.py` 经网关执行，签名段 47 项 / 基线段 41 项均 0 FAIL，覆盖越权、重放、签名、限流、注入、脱敏、TLS/账号/ES；详见 `docs/M3-渗透自查与应急预案清单.md` §4）；应急预案 11 场景清单已列，`INCIDENT_RESPONSE.md` §7 联络人仍为 TBD（上线前填实）

---

## 6. 验收自查清单

- [x] 任意接口未带 token → 401（2026-12-24 实测 1.1）
- [x] 普通用户调管理 Cmd → 403（2026-12-24 实测 2.5）
- [x] 同租户 A 用户拿 B 用户的 `orderId` → 查不到（2026-12-24 实测 2.1 订单 404、2.2 地址 404）
- [x] 请求参数里塞 `tenant_id=2` → 被忽略或拒绝（2026-12-24 实测 2.3）
- [x] 故意 500 → 响应不含 SQL / 类名 / 堆栈（2026-12-24 实测 5.1 固定文案）
- [x] 非白名单 Origin 带凭证跨域 → 被拒（2026-12-24 实测 5.2：403 且无 ACAO）
- [x] 同一请求重放两次 → 第二次被 nonce 拦截（learn 侧 2026-12-23 已实现，需开 `MALL_SIGN_ENABLED=true`）
- [x] 登录连错 5 次 → 锁定（2026-12-24 实测 1.6 验证码 + IP 5 分钟锁定）
- [x] 登出后旧 token → 失效（2026-12-24 实测 1.3）
- [x] `curl -I` 能看到 HSTS 与安全响应头（`ssl` profile 下含 HSTS；明文模式有其余 6 类头，2026-12-23 实测）
- [x] 依赖扫描无高危 CVE（2026-12-23：Boot 4.0.11 + OWASP suppression + OSV 0 命中 + 前端 npm audit 0 漏洞 + CI 闸门）
- [x] 源码 / 前端 bundle 里搜不到真实密钥（真值只在 `.env.local` / Nacos；`check-secrets.ps1` + `SecretPreflight` 双重断言）

---

## 附录：常用自查命令

```bash
# 后端依赖漏洞
mvn org.owasp:dependency-check-maven:check

# 前端依赖漏洞
npm audit --omit=dev

# 依赖树定位冲突
mvn dependency:tree | grep -i "mybatis\|jjwt"

# 检查响应头
curl -I https://你的域名/app/goods.list

# 源码里找硬编码密钥（提交前跑）
grep -RniE "secret|password|token.*=.*['\"][A-Za-z0-9_-]{16,}" backend/src/main/resources frontend/src
```

---

> 本文档只做清单与决策，不改动任何业务代码。落地时按 M0 → M1 → M2 → M3 推进，每批结束跑一遍 §6 的对应项。
