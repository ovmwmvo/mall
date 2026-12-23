# 请求签名 + nonce 防重放改造（2026-12-23）

## 一、背景

本体 `mall-pro` 在 M2-① 做过 `RequestSignFilter`（HMAC-SHA256 + timestamp ±5min + Redis nonce），
learn 一直缺这一层。它防的是「抓包后改 orderId/price/tenantId 再重放」和「原样重放」，
与 JWT 认证、权限校验、归属检查构成纵深：签名管「请求未被篡改且未重放」，
后端 `AppController` 管「是谁、有没有权限、是不是你的数据」。

## 二、实现

两进程各一份 `com.mallpro.security.RequestSignFilter`（`@Order(HIGHEST_PRECEDENCE + 20)`），
并在两进程 `SecurityConfig` 中**显式挂入 `SecurityFilterChain`**（Boot 4 下仅靠 `@Component`
不会进 MockMvc / Security 过滤链，这是本轮踩的主要坑）。

规范串（与两端 `frontend-*/src/api/request.js` 逐字对齐）：

```
canonical = METHOD + "\n" + URI + "\n" + sortedParams + "\n" + timestamp + "\n" + nonce
sign      = lowercase_hex(HMAC-SHA256(key = access token 原文, canonical))
```

用 access token 当 HMAC key：前端 bundle 不塞静态密钥、每会话不同、服务端零额外状态；
`request.getParameterMap()` 同时覆盖 query 和 `application/x-www-form-urlencoded` 表单体。

校验顺序：

1. 三要素齐全 + 格式（`nonce` 8~64 位 `[A-Za-z0-9_-]`，`sign` 64 位 hex）
2. 时间戳窗口 ±5 分钟（`mall.sign.timestamp-tolerance-ms: 300000`）
3. **nonce 原子去重**：Redis `sign:nonce:{nonce}` `SETNX` TTL 300s；必须早于 HMAC 计算，
   且 Redis 不可用时 **fail-closed**（宁可拒绝，也不让重放绕过）
4. 从 `Authorization: Bearer` 取 token 原文作 HMAC key
5. `MessageDigest.isEqual` 常量时间比较；失败统一回 `401 {"code":401,"msg":"请求签名校验失败"}`，
   不回显 canonical / 期望签名 / 参数细节

**免签仅限确实没有 access token 的 7 个命令**：`auth.login`、`auth.captcha`、`auth.refresh`、
`member.login`、`member.captcha`、`member.refresh`、`member.register`；此外 OPTIONS、`/error`、
非 `/app/*`、合法内部调用（`ContextPropagation.ATTR_INTERNAL`）跳过。
`auth.whoami` / `auth.logout` 等带登录态的命令**都要签名**。

## 三、开关与前端

```yaml
mall:
  sign:
    enabled: ${MALL_SIGN_ENABLED:false}
    timestamp-tolerance-ms: 300000
    nonce-ttl-seconds: 300
    exclude-codes: auth.login,auth.captcha,auth.refresh,member.login,member.captcha,member.refresh,member.register
```

默认关（开发/测试照常用 curl 与既有用例），**生产用 `MALL_SIGN_ENABLED=true` 打开**。
前端始终带三要素头（后端关时忽略即可），用 Web Crypto `crypto.subtle` 计算 HMAC，
401 自动续期后**必须用新 token 重算签名**再重放——因为 HMAC key 是 access token 原文，
沿用旧签名会再次 401。

## 四、验证

- 新增 `RequestSignTest` 4 例、`MemberRequestSignTest` 1 例（打开开关的 `@TestPropertySource`）：
  正常签名、缺头、过期时间戳、篡改参数、nonce 重放、POST 表单参数参与签名、免签命令
- `run-tests.ps1` 三模块全绿：**182 例 0 失败 0 错误**（107 / 70 / 5）；两端 `npm run build` 通过
- 停服 `clean package`、四服务带 `MALL_SIGN_ENABLED=true` 重启；经网关 48080 端到端
  （`logs/e2e_sign.py`）16 项全通过：登录/验证码免签、正确签名 200、缺头/过期/篡改/重放 401、
  POST 漏签表单参数 401、业主端同构；测试 nonce 与临时业主已清理
- 恢复默认配置重启四服务 + 两前端，`health-check.ps1` 退出码 0（ES 9200 可选跳过）

## 五、已知边界

- **Web Crypto 需要安全上下文**：localhost / HTTPS 可用；局域网 HTTP 访问时 `crypto.subtle` 缺失，
  前端会打印明确错误，后端开关打开时将拒绝请求——局域网开发应走 HTTPS 或关闭开关
- **防不住浏览器内调试器**：F12 在签名函数下断点可绕过，这是所有纯 Web 前端的共同边界
- **后端签名开关默认关**：上线前必须显式打开，否则该层不生效；CI 可在部署检查中加一条校验
- **nonce TTL 5 分钟**与时间戳容忍窗口一致；超过窗口的旧请求会被时间戳或 nonce 双重挡住
- **不影响 ES 降级**：`goods:list` 的 ES 查询与 MySQL 降级都在签名校验之后，签名只管入口完整性
