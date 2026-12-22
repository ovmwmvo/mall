# refresh 令牌改 httpOnly Cookie（2026-12-22）

## 一、为什么要改

双 token 体系里 refresh 令牌一直存 `localStorage.mall_refresh_token`，有效期 7 天。
XSS 一旦注入页面，JS 能直接读走它，**即使 access 过期也能持续换发新令牌**，泄露窗口远大于 30 分钟的 access。
改成 httpOnly Cookie 后 JS 读不到，XSS 即使拿到 access 也无法长期续期。

## 二、实现：入口层统一处理，Cmd 保持纯净

Cmd 是命令模式、不依赖 Servlet，所以 Cookie 读写放在**两进程统一入口 `AppController.dispatch()`**：

| 时机 | 入口层动作 |
|---|---|
| 登录 / 续期成功 | 返回 Map 里含 `refreshToken` → `Set-Cookie: mall_refresh=...; HttpOnly; SameSite=Strict; Path=/app; Max-Age=604800` |
| `auth.refresh` / `member.refresh` | 参数里没有 `refreshToken` 时，从 Cookie 读取并补进 params，Cmd 照旧按参数取 |
| `auth.logout` / `member.logout` | **无论成功失败**都下发 `Max-Age=0` 清 Cookie |

新增 `com.mallpro.service.RefreshCookieService`（两进程各一份），配置：

```yaml
mall:
  refresh:
    cookie:
      secure: ${MALL_REFRESH_COOKIE_SECURE:false}   # 生产 HTTPS 置 true
      same-site: Strict
```

**双轨兼容**：请求里显式带 `refreshToken` 参数仍优先（老客户端 / curl / 既有单测不受影响），
响应体里也仍返回 `refreshToken`。真正的安全边界是「不再落 localStorage + httpOnly」。

**顺带补审计脱敏**：Cookie 里的值会被补进 params，若 `AuditMaskUtil` 不打码就会把 7 天有效的
refresh 明文写进审计表——已把 `refreshToken`、`captchaCode` 加入 `SENSITIVE_KEYS`。

## 三、前端改造

两端同步（`frontend-admin` / `frontend-mall`）：

- `store/user.js`：不再写 `mall_refresh_token`；`clearLocal()` 仍 `removeItem` 一次，清历史遗留 key；
- `api/request.js` 的 401 单飞续期：裸 axios 直接 POST `auth.refresh` / `member.refresh`，**不带参数**，
  浏览器自动带 Cookie；不再读写 localStorage；不再用「localStorage 有 refresh」作为能否续期的判断；
- `api/auth.js` / `api/member.js`：`refreshToken()` / `memberRefresh()` 不再收参数，`logout()` 不再传 refreshToken；
- `router/index.js`：JS 读不到也无法预判 Cookie 有效性，守卫改为「本地 access 能解析且身份匹配就放行」，
  access 过期由拦截器静默续期，续期失败才清本地跳登录（多一次请求，但安全边界全在后端）。

本地 Vite 代理下浏览器访问的是 5174/5175 同源 `/app`，Cookie 由浏览器按 `Path=/app` 自动携带并经代理转发；
生产若前端与网关不同域，需同源部署或 CORS `credentials: include` + 相应 Cookie 域配置。

## 四、验证

- 新增单测 `RefreshCookieTest` 5 例、`MemberRefreshCookieTest` 5 例（走 MockMvc 完整入口）：
  登录 Set-Cookie 属性、只带 Cookie 续期、无参数无 Cookie 返回 400、登出 `Max-Age=0`、显式参数双轨；
- `run-tests.ps1` 三模块全绿：**171 例 0 失败 0 错误**（103 / 66 / 2），两端 `npm run build` 通过；
- 停服重打包、四服务用新 jar 重启；`health-check.ps1` 退出码 0；
- 经网关 48080 端到端（`logs/e2e_cookie.py`）全通过：
  - 登录下发 Cookie 且含 `HttpOnly / SameSite=Strict / Path=/app / Max-Age=604800`；
  - 只带 Cookie 续期 200 并轮换出新 Cookie，新 access 可用；
  - 旧 Cookie 复用 → 401 复用文案（复用检测与整族撤销仍生效）；
  - 显式参数仍可用；登出 `Max-Age=0`；业主端同构通过；
  - 本次 e2e 产生的 jti/Redis 键精确清理，临时业主删库，未动历史会话键。

## 五、已知边界

- **CSRF**：Cookie 自动携带，但 `SameSite=Strict` 阻止跨站请求带上它；refresh 是匿名接口且攻击者读不到响应，
  最坏情况是诱导用户掉线（DoS），不是令牌窃取。生产跨子域部署时 SameSite 需重新评估。
- **登录响应体仍返回 refreshToken**：XSS 若恰好在登录瞬间执行仍能读到一次；彻底消除需改成"只 Set-Cookie、
  响应体不返回"，会破坏现有 API 兼容性，留给后续版本。
- **生产 HTTPS 必须设 `MALL_REFRESH_COOKIE_SECURE=true`**，否则 Cookie 不带 Secure 标记；
  本地 http 保持 false，否则浏览器不存。
- **Cookie Path=/app**：所有 `/app/*` 请求都会带上它，略增流量；换独立路径需保证登录与续期路径都被覆盖。
- 前端不再预判 refresh 有效性，access 过期时会有一次「401 → 续期 → 重放」的额外往返，用户无感。
