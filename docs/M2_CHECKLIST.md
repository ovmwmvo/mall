# M2 落地检查表（外层壳）

> 整理日期：2026-12-03
> 对应：`SECURITY_HARDENING.md` §5-M2 / §6 自查清单
>
> **适用边界（2026-12-23 订正）**：本文是**本体 `mall-pro`** 的 M2 验收记录
> （`SecurityStore.java`、`application-prod.yml`、`m2-scan` profile、8090/8091 实例），
> 不是练习版 `mall-pro-learn` 的实现清单。learn 的安全实现走的是另一条线
> （`TokenGuardService` / `LoginGuardService` / `DefaultPasswordGuard` / Boot 4 + `owasp-suppressions.xml`），
> **未实现 HSTS**：2026-12-10 本地 HTTPS 演练实测全 `backend/` 搜不到 `Strict-Transport-Security`，
> 详见 `docs/deploy/本地HTTPS演练.md` 与 `docs/强制改密闸门防御与兜底.md`。
> 因此下面 §4 验收记录第 99 行「仅 HTTPS 下额外带 HSTS」等结论**不可直接套用到 learn**。
> 原则：**不改任何业务 Cmd**。全部挂在 Filter 链 / 配置 / 前端拦截器上，Cmd 层零改动（仅 `AppController` 统一入口的匿名集合与告警埋点）。
> 每个新类的类注释都标了 `M2-①`~`M2-⑦` 条目号，便于对照。

---

## 0. 检查表（源自 §5-M2，逐条落地）

| # | 检查项 | 落地文件 | 状态 |
|---|---|---|---|
| ① | `RequestSignFilter`（HMAC-SHA256 + timestamp ±5min + Redis nonce SETNX）+ 前端签名拦截器 | `security/RequestSignFilter.java`、`frontend/src/api/request.js` | 已验收 |
| ② | 登录失败锁定；JWT 缩短 + refresh 轮换 + `jti` 黑名单 | `security/SecurityStore.java`、`security/JwtUtil.java`、`security/JwtAuthFilter.java`、`cmd/system/{LoginCmd,RefreshCmd,LogoutCmd}.java` | 已验收 |
| ③ | 用户维度 + 设备维度限流（Redis Lua 令牌桶） | `security/RateLimiter.java`、`security/RateLimitFilter.java` | 已验收 |
| ④ | HTTPS + HSTS + 安全响应头复核；`useSSL=true` | `SecurityConfig.java`（复核，M0 已配）、`application-prod.yml` | 已验收 |
| ⑤ | 密钥全部外置并轮换；关 `StdOutImpl`；关生产 Actuator/Swagger | `application.yml`、`application-prod.yml`、`.env.example`、`.gitignore` | 已验收 |
| ⑥ | `dependency-check` + `npm audit` | `pom.xml`（`m2-scan` profile）、实跑命令 | 已验收 |
| ⑦ | 安全事件告警规则 | `security/SecurityEventService.java` + 各拒绝点埋点 | 已验收 |

---

## 1. 请求链顺序（M2 新增的两个 Filter 挂在哪里）

```
① TraceIdFilter            M0，order=MIN        写 X-Trace-Id / MDC
② ContextPropagationFilter 已有，order=MIN     识别内部调用，写 ATTR_INTERNAL
③ RateLimitFilter          M2-③，order=MIN+10  IP / 用户 / 设备 / 登录 四桶，先挡洪水
④ RequestSignFilter        M2-①，order=MIN+20  timestamp ±5min + nonce + HMAC 验签
⑤ springSecurityFilterChain（order=-100）
     └ JwtAuthFilter       M2-②                 typ=access 校验 + jti 黑名单
⑥ DispatcherServlet → AppController（统一入口）
```

要点：③④ 都是 `@Component + @Order` 的普通 servlet Filter，排在 Security 链之前；
因此它们**读不到 `UserContext`**，用户维度限流由 Filter 自己从 `Authorization` 头轻量解析 JWT 取 userId。
两个 Filter 都跳过 `OPTIONS` 预检和 `ATTR_INTERNAL` 内部调用，避免破坏 CORS 与三架马车的服务间透传。

---

## 2. 签名规范（前后端必须逐字一致）

```
method   = GET | POST（大写）
uri      = 请求路径，不含 query，例如 /app/goods.list
params   = 全部业务参数（GET: axios config.params；POST: config.data 的 URLSearchParams）
           排除签名专用头（它们在 header 里，不进参数表）
sorted   = params 按 key 升序，"k=v" 用 "&" 连接；值取 String(v)，不做 URL 编码
canonical = method + "\n" + uri + "\n" + sorted + "\n" + timestamp + "\n" + nonce
key      = 当前 access token 原文（登录/刷新接口无 token，故豁免）
sign     = lowercase_hex( HMAC-SHA256(key, canonical) )
```

请求头：`X-Mall-Sign` / `X-Mall-Timestamp`（毫秒）/ `X-Mall-Nonce`（UUID 去横线）。

**为什么用 token 当 HMAC key**：不下发静态密钥、不硬编码进前端 bundle、每会话不同，
且攻击者拿到 token 本来就等于拿到凭证，不降低安全边界。这是「提高攻击成本」，不是安全边界
（见 `SECURITY_HARDENING.md` §4）。

**豁免**：`OPTIONS`、`/error`、非 `/app/*`、`auth.login`、`auth.refresh`、合法内部调用。
**开关**：`mall.sign.enabled`（默认 true）、`mall.ratelimit.enabled`（默认 true），方便压测/回归时临时关闭。

---

## 3. §6 自查清单逐条对照

| §6 项 | 本轮落点 | 验收方式 |
|---|---|---|
| 未带 token → 401 | M0 已有 | curl 无 Authorization |
| 普通用户调管理 Cmd → 403 | M0/M1 已有 + ⑦ 告警 | shopadmin 调 `system.user.list` |
| 同租户 A 拿 B 的 orderId → 查不到 | M1 已有 | 回归复测 |
| 塞 `tenant_id=2` → 拒绝 | M0 已有 | 回归复测 |
| 故意 500 → 不含 SQL/类名 | M0 已有 | 回归复测 |
| 非白名单 Origin → 被拒 | M0 已有 | 回归复测 |
| **同一请求重放两次 → 第二次被 nonce 拦截** | **M2-①** | 同 nonce 连打两次 |
| **登录连错 5 次 → 锁定** | **M2-②** | 连续错误口令 |
| **登出后旧 token → 失效** | **M2-②** | logout 后带旧 token |
| **`curl -I` 能看到 HSTS 与安全响应头** | **M2-④** | 启 `prod` profile + SSL 后 curl -k |
| 依赖扫描无高危 CVE | **M2-⑥** | `npm audit --omit=dev` / `mvn -Pm2-scan ...` |
| 源码 / 前端 bundle 里搜不到真实密钥 | **M2-⑤** | `grep -RniE` 占位符检查 |

---

## 4. 验收记录（2026-12-03 实测）

编译：`mvn -q -DskipTests compile` exit 0；前端 `vite build` exit 0（1688 模块）。
验收实例：8090（HTTP）、8091（HTTPS 自签证书，验 HSTS），均 `--server.port` 覆盖，8088 旧实例未动。
验收脚本：`backend/target/m2_verify.py`（临时产物，不进 Git），用 Python 标准库复刻签名算法。

**24 项全通过（PASS 24 / FAIL 0）**

| 组 | 结果 |
|---|---|
| M2-① | 无签名 / 伪造签名 / 过期时间戳 → HTTP 401；正确签名 → 200；POST 表单参数参与签名 → 200（坐实 `getParameterMap()` 合并 query+form）；签名后改 `orderId=1→2` → 401；同一 nonce 重放 → 401 |
| M2-② | 登录返回 access(1800s)+refresh；refresh 轮换成功、旧 refresh 复用 → 401；登出后旧 token → 401（黑名单）；refresh 当 access 用 → 401（typ 校验）；admin 连错 5 次 → 429 锁定、正确口令也被拒，清 key 后恢复 200 |
| 回归 | shopadmin 调 `system.user.list` → 403；塞 `tenantId=2` → 400（M0/M1 未被破坏） |
| M2-③ | 连打 `auth.whoami` 第 79 次触发 HTTP 429（Redis Lua 令牌桶按 IP/用户/设备三维桶） |
| M2-④ | HTTP 与 HTTPS 下 Filter 提前拒绝的响应**都带** `X-Trace-Id` / `nosniff` / `X-Frame-Options: DENY` / CSP / `Referrer-Policy` / `Permissions-Policy`；仅 HTTPS 下额外带 `Strict-Transport-Security: max-age=31536000 ; includeSubDomains`（**本体 mall-pro 口径；learn 未实现 HSTS，见顶部适用边界**）；恶意 Origin 预检 403、白名单 Origin 200 且允许 `X-Mall-Sign/Timestamp/Nonce`、`X-Device-Id` |
| M2-⑤ | 密钥全改 `${ENV:dev-default}` 占位；`application-prod.yml` 里 `MALL_JWT_SECRET` / `MALL_INTERNAL_TOKEN` / `MALL_CORS_ORIGINS` **无默认值**，缺失即启动失败；前端源码与 bundle 无静态签名密钥（key = access token）；`.gitignore` 排除 `.env`/`*.p12`/`*.jks`/`*.pem`/`*.key` |
| M2-⑥ | `npm audit --omit=dev` → **found 0 vulnerabilities**；`mvn -Pm2-scan validate` → BUILD SUCCESS（profile 可解析）。完整的 `dependency-check:check` 需联网拉取 NVD 漏洞库（数百 MB，首次较慢），建议放 CI 并配 `NVD_API_KEY`，本轮未实跑 |
| M2-⑦ | Redis 小时计数里 11 类事件全部落账：SIGN_MISSING / SIGN_MISMATCH / SIGN_TIMESTAMP / SIGN_REPLAY / LOGIN_FAILED / LOGIN_LOCKED / REFRESH_REUSED / TOKEN_TYPE_MISMATCH / TOKEN_BLACKLISTED / PERMISSION_DENIED / RATE_LIMITED；日志统一 `[SECURITY] type=... traceId=... ip=... uri=... userId=... detail=...` |

**途中修掉的两个真实问题**

1. **XML 注释含 `--` 导致 POM 不可解析**：`npm audit --omit=dev` 写进 `<!-- -->` 触犯 XML 规范（comment 里不允许连续两个连字符），`Non-parseable POM`。改成文字描述。
2. **冷启动首个请求 500**：服务空闲约 5 分钟后首个请求，Lettuce 空闲连接已失效，`RateLimitFilter` 里未捕获的 Redis 异常冒泡成 500（后续重建连接即正常）。修复：限流 **fail-open**（`RATE_LIMIT_DEGRADED` 告警，限流组件故障不能拖垮全站）、防重放 **fail-closed**（`SIGN_DEGRADED`，Redis 挂了宁可拒绝也不让重放绕过）、黑名单查询 fail-open（`TOKEN_CHECK_DEGRADED`）。重启后冷启动重跑 24 项全绿。
3. **安全响应头在 Filter 提前拒绝时缺失**：M2 的签名/限流 Filter 排在 Spring Security 之前，被它们直接 401/429 的请求到不了 `headers()`。修复：把 6 个头提到最外层 `TraceIdFilter` 用 `setHeader` 统一写一遍（覆盖语义，与链内同值不重复），HSTS 按 `request.isSecure()` 条件下发。

**环境清理**：8090/8091 实例已停，自签测试证书删除，Redis `mall:*` 测试 key 清空；MySQL 业务数据一行未改（本轮不落库），8088 旧实例未动。按惯例未回写 `SECURITY_HARDENING.md` 的状态。

---

## 5. 本轮明确不做（避免膨胀，留给 M3 / 后续）

- 验证码 / 人机验证（§5-M2 的「锁定 / 验证码」取前者；滑块/极验属接入层）
- 多点登录互踢、异地登录提醒（需 Redis 会话表，属会话治理）
- 权限变更后强制所有旧 token 失效（refresh 时已重查权限，做到「续期即生效」，但已签发的 access 在 30min 内仍有效）
- AES-GCM 全量 body 加密（`SECURITY_HARDENING.md` §4 方案 B，只当反爬手段）
- 真实证书签发、Nginx/WAF、容器非 root、备份演练（M3 运维）
