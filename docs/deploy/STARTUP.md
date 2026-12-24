# 本地启动手册（Windows）

> 整理日期：2026-12-07 · 适用：第 11 期收口后的三进程架构（Gateway + Nacos + 真分库）
>
> 目标：从空环境到「前端能登录、六类请求全通」的最短路径。所有密码/令牌都不写进仓库。

## 1. 拓扑与端口

```
浏览器 -> Vite(5174) --/app--> Gateway(48080) --lb://--> mall-system-server(8090)  system 域
                                              \--lb://--> mall-pro-learn(8089)       业务域

                     mall-job-server(8091)  后台任务域（不接业务请求）
                       |-- Redis Stream 消费（抢购消息 -> trade_order）
                       |-- 60s 对账  /  120s 补偿 + Pending 认领

Nacos(8848 HTTP / 9848 gRPC)  <-- 四个服务注册 + 配置中心     |
MySQL(3306)  mall_pro_learn(业务+共享表) / mall_system_learn(sys_* 独占表)
Redis(6379)  限流 / 秒杀守卫 / 抢购消息 Stream / 登录锁定 / token 撤销（jti 黑名单 + 用户级撤销时间点）
```

| 服务 | 端口 | 说明 |
|---|---|---|
| MySQL | 3306 | 两个库，分账号（`mall_server` / `mall_system`） |
| Redis | 6379 | 限流、秒杀守卫、抢购消息 Stream、登录失败锁定、token 撤销与续期（`jwt:blacklist:*` / `jwt:revokeBefore:*` / `jwt:refresh:*` / `jwt:refreshUser:*`） |
| Nacos | 8848 / 9848 | 注册中心 + 配置中心（已开鉴权） |
| mall-system-server | 8090 | system/tenant/audit/auth.login 等 |
| mall-job-server | 8091 | **第 12 期**：MQ 消费 + 对账 + 补偿，只有 `/job/health` |
| mall-pro-learn | 8089 | 商品/订单/购物车/秒杀等（**已关闭本地消费与定时任务**） |
| mall-gateway | 48080 | 统一入口，按 serviceCode 前缀分流 |
| Vite | 5174 / 5175 | 两个独立应用：`frontend-admin`（管理后台）/ `frontend-shop`（业主商城），均代理 `/app` 到 48080 |
| Elasticsearch | 9200 | **可选**：`goods:list` ES 搜索与索引（单节点免鉴权，详见 `docs/ES搜索改造.md`）。停掉不影响启动，`goods:list` 自动降级回 MySQL |

> 为什么任务进程要单独一个端口：Nacos 注册需要一个端口，运维也需要一个地方问
> "你还活着吗、消费了多少条"。它不接任何 `/app` 业务命令。

### Redis 现状（2026-12-21 起 token 撤销已实现，不再有「待办」）

**全部已在代码里**：
- 令牌桶限流（`RateLimitService` + `ratelimit.lua`）；
- 秒杀 Lua 预减与去重集合（`SeckillService` + `seckill.lua`）；
- 抢购消息 Stream（`SeckillMqProducer` / job 侧消费）与对账补偿读取的 `seckill:*`；
- 登录失败锁定（两个进程各一份 `LoginGuardService`，
  key 为 `login:fail:{dimension}:{account}` / `login:lock:{dimension}:{account}`，
  见 `docs/登录防爆破改造.md`）；
- token 撤销（两个进程各一份 `TokenGuardService`）：
  - `jwt:blacklist:{jti}`：登出时写入，TTL = token 剩余有效期（`auth.logout` / `member.logout`）；
  - `jwt:revokeBefore:{userType}:{userId}`：禁用/删除/重置密码，以及改角色菜单 / 改 roleKey /
    改菜单权限码 / 删菜单（受影响用户，排除 super_admin）时写入毫秒时间点，
    TTL = 30min + 60s；过滤器按 `iatMs < revokeBefore` 拦截该用户此前全部 token；
  - `jwt:refresh:{jti}`（值 `userType:userId:familyId`）/ `jwt:refreshUser:{userType}:{userId}`：双 token 的刷新令牌登记
    （access 30 分钟、refresh 7 天，一次性 `GETDEL` 轮换；`revokeAll` 连带清空）。
    续期走 `auth.refresh`（8090）/ `member.refresh`（8089），前端 401 时自动续期并重放请求；
  refresh 本身不再落 localStorage——登录/续期由入口层下发 httpOnly Cookie `mall_refresh`
  （`SameSite=Strict`、`Path=/app`，生产置 `MALL_REFRESH_COOKIE_SECURE=true`），
  续期请求由浏览器自动携带、入口层补进 params，见 `docs/refresh令牌改httpOnlyCookie改造.md`；
  - `jwt:refreshUsed:{jti}` / `jwt:refreshFamily:{familyId}`：refresh 复用检测——旧票被消费后留痕，
    再次出现即判复用 → 撤销整族 + revokeAll 全部会话（见 `docs/refresh复用检测与登录防护改造.md`）；
  - 请求签名与防重放（2026-12-23）：`sign:nonce:{nonce}`（SETNX，TTL 300s，fail-closed）；
    配套 `MALL_SIGN_ENABLED=true` 打开 HMAC-SHA256 签名 + timestamp ±5min，见 `docs/请求签名与nonce防重放改造.md`；
  - 用户维度限流（2026-12-23）：`rate:user:{userId}:{serviceCode}`（已登录）、
    `rate:user:anon-{ip}:{serviceCode}`（匿名，取 XFF 末段），Redis Lua 令牌桶 TTL 3600s，fail-open；
    默认容量 120 / 每秒补 40，可用 `MALL_USER_RATE_LIMIT_ENABLED` / `MALL_USER_RATE_LIMIT_CAPACITY`
    / `MALL_USER_RATE_LIMIT_REFILL_PER_SECOND` / `MALL_USER_RATE_LIMIT_BUCKET_TTL_SECONDS` 覆盖，
    见 `docs/用户维度限流改造.md`；
  - 设备维度限流（2026-12-23）：`rate:device:{deviceId}:{serviceCode}`（X-Device-Id 由前端生成并持久化到
    `localStorage.mall_device_id`，非法/缺失退化为 `ip-{ip}`；默认容量 200 / 60 QPS，
    可用 `MALL_DEVICE_RATE_LIMIT_ENABLED` / `_CAPACITY` / `_REFILL_PER_SECOND` / `_BUCKET_TTL_SECONDS` 覆盖）；
  - 响应手机号脱敏（2026-12-23）：`MobileMaskSerializer`（Jackson 3）+ `MobileMaskSerializerJ2`（Jackson 2）
    双注解，4 个实体 phone 响应输出 `138****5678`，库内仍存明文；
  - 本机 MySQL 连接数（2026-12-24）：`SET PERSIST max_connections = 500` 已持久化到
    `performance_schema.persisted_variables`（重启生效；`my.ini` 仍是 151，因 Windows ACL 未改，
    备份 `my.ini.bak-20261223`）；否则全量测试多 Spring 上下文连接池叠加会报 Too many connections；
  - ES 启动（2026-12-24）：必须设 `$env:ES_JAVA_OPTS='-Xms1g -Xmx1g'`，默认 8GB 堆会挤爆 16GB 本机，
    导致 Redis/Nacos/四服务/Vite 全停；IK 插件 9.2.0 已装，mapping 与查询均为 ik_max_word，
    详见 `docs/ES搜索改造.md` §七。
- 登录防护补强（2026-12-21）：图形验证码 `captcha:{captchaId}`（TTL 120s，一次性 GETDEL）；
  IP 维度限流 `login:ipRate:{ip}`（60s 窗口，默认 30 次/分钟）与 `login:fail:ip:{ip}` / `login:lock:ip:{ip}`
  （窗口内失败默认 15 次封禁该 IP；成功不清零 IP 失败计数）。`AppController` 取 `X-Forwarded-For` 末段写 `ClientIpContext`；
- 验证码发图频控（2026-12-21）：`login:captchaRate:{ip}`（60s 窗口，默认 60 次/分钟，与登录速率分开计数）；
- 自助改密（2026-12-21）：`auth.changePassword`（8090）/ `member.changePassword`（8089），
  成功即 `revokeAll` 撤销全部 access+refresh；见 `docs/自助改密与验证码频控改造.md`；
- 默认口令强制改密（2026-12-22）：`mall.password.force-change.enabled` / 环境变量
  `MALL_FORCE_CHANGE_PASSWORD`（默认 `false`，生产置 `true`）——打开后用 `123456` 登录会签发
  `mustChangePassword` claim，业务命令 403「请先修改默认口令」，只放行改密/登出/whoami/续期；
  续期重判哈希、改密后 `revokeAll`，见 `docs/默认口令强制改密与按钮级权限改造.md`。
  本地端到端验证可用 `$env:MALL_FORCE_CHANGE_PASSWORD='true'` 后再调 `start-all.ps1`（子进程继承环境）。

配合过滤器的「每请求状态复核」（member 查本地 `member_user`，admin 在 8090 查
`sys_user`、在 8089 经内部命令 `system.internal.userState` 回源，回源不可达 fail-open），
登出与禁用/删除/重置密码后旧 token **立刻 401**。设计与实测见
`docs/token撤销与登出失效改造.md`，双 token 续期见 `docs/双token与refresh轮换改造.md`，
修复前后的对比实测见 `docs/验证-禁用用户后旧token是否可用.md`。

**注意**：`docs/M2_CHECKLIST.md` 中「已验收」的那套（`SecurityStore.java` / `LogoutCmd.java` 等）
属于本体 `mall-pro`，不在本仓库——核对时请认准 `backend/` 下的实际文件
（本仓库的登出命令是 `cmd/system/LogoutCmd.java` + `cmd/member/MemberLogoutCmd.java`，
机制是 jti 黑名单 + revokeBefore，不是本体那套 SecurityStore/refresh）。
详见 `docs/REDIS_CODE_GUIDE.md` §7。

## 2. 凭据：NACOS_PASSWORD

四个服务的 yml 里都是 `${NACOS_PASSWORD:}` **无默认值**，缺变量即 fail-fast（第 11 期有意去掉弱默认）。三种注入方式，任选其一：

| 方式 | 命令 | 生效范围 |
|---|---|---|
| **A. 用户级环境变量（推荐）** | `setx NACOS_PASSWORD "密码"` | 一次设置，之后所有新开的终端/进程自动继承；**当前已开的终端看不到，必须重开** |
| B. 本地 `.env.local` | 复制 `docs/deploy/.env.local.example` 到项目根，填入 `NACOS_PASSWORD=密码` | 启动脚本自动读取；已在 `.gitignore`，不进仓库 |
| C. 临时（当前会话） | `$env:NACOS_PASSWORD="密码"` | 只对当前 PowerShell 会话有效 |

其他变量按需覆盖：`NACOS_USER`(`nacos`)、`NACOS_ADDR`(`127.0.0.1:8848`)、`NACOS_NAMESPACE`(`dev`)。

> **M3 新增两个无默认值变量**：`MALL_DB_TRUSTSTORE_URL` 与 `MALL_DB_TRUSTSTORE_PASSWORD`
> （四个后端 datasource URL 直接引用，缺失即启动失败）。用 `start-all.ps1` 会自动从
> `.env.local` 加载；若手动 `java -jar`，必须自己先注入。生成方法见
> `docs/deploy/generate-db-truststore.sh`，实测记录见 `docs/M3-证书truststore与最小权限DB账号.md`。

临时连别的 Nacos：

```powershell
$env:NACOS_ADDR="192.168.1.10:8848"; $env:NACOS_NAMESPACE="test"
powershell -File docs/deploy/start-all.ps1
```

## 3. 启动

### 3.1 依赖服务（MySQL 若已在跑可跳过）

**Redis 用 Docker 容器**（2026-12-09 起）：本机 Windows 服务的账户是 `NETWORKSERVICE`，
`Start-Service` 一直报 `Cannot open Redis service`（ExitCode 1077），改为容器承载，
`restart=unless-stopped` 保证重启自动恢复。密码**只从 `.env.local` 读**，不写死在命令行之外的地方：

```bash
cd D:/file_java/mall-pro-learn
PW=$(grep '^REDIS_PASSWORD=' .env.local | cut -d= -f2)
docker run -d --name mall-redis --restart unless-stopped -p 6379:6379 \
  -v mall-redis-data:/data redis:7.2 \
  redis-server --appendonly yes --requirepass "$PW"
```

> 端口冲突提醒：`ruoyi-redis` 容器以前也占 6379（弱口令 `Redis123456`）。
> 已把它的 restart policy 改成 `no` 并停掉；如果它复活了，先 `docker stop ruoyi-redis`。
> 别再改 `D:\radis\...` 下的任何 conf——本机服务实际读的是 `RadisIms\redis.windows-service.conf`，
> 但那个服务起不来，那些 conf 现在是死配置。

**Nacos standalone**（8848 HTTP + 9848 gRPC 自动开）：

```powershell
Start-Process "D:\nacos-server\nacos324\bin\startup.cmd" -ArgumentList "-m","standalone" `
  -WorkingDirectory "D:\nacos-server\nacos324\bin" -WindowStyle Hidden
```

> Nacos 启动脚本是前台 + `pause`，非交互式调用会被回收。若 `Start-Process` 后进程消失，
> 用后台任务方式跑 `cmd /c "bin\startup.cmd -m standalone"`。

等 10~20 秒，确认端口：

```powershell
Get-NetTCPConnection -State Listen | Where-Object {
  $_.LocalPort -in 3306,6379,8848,9848
} | Select-Object -ExpandProperty LocalPort -Unique | Sort-Object
```

### 3.2 打 jar（改过代码才需要）

```powershell
cd D:\file_java\mall-pro-learn\backend
mvn -q -DskipTests package
```

### 3.3 四个服务一键启动

**重开终端后**（否则方式 A 的 `NACOS_PASSWORD` 不可见）：

```powershell
cd D:\file_java\mall-pro-learn
powershell -File docs/deploy/start-all.ps1
```

脚本行为：

- 按顺序起 `mall-system-server(8090)` → `mall-job-server(8091)` → `mall-pro-learn(8089)` → `mall-gateway(48080)`
- **业务进程带两个关闭开关**：`--mall.mq.consumer.enabled=false --mall.job.local-scheduling=false`。
  不加这两项，两个进程会同时消费、同时跑批（消费不会重复建单，但定时任务会各跑一遍）
- 端口已被占用就跳过，不会重复起
- 清掉 `SERVER__PORT` 这种会覆盖 `server.port` 的注入变量
- 日志写到项目根 `logs/<服务名>.out.log` / `.err.log`（`*.log` 已 gitignore）
- 缺 `NACOS_PASSWORD` 时明确报错退出，不静默用弱口令

> 只想单进程调试（不开 job-server）时，把 8089 的启动参数去掉即可回到第 11 期的行为——
> 两个开关默认都是 `true`，业务进程会自己消费、自己跑批。

### 3.4 前端（两个独立应用）

2026-12-10 起前端拆成两个独立 Vue 应用，各自有 `src` / `package.json` / `vite.config`，
可独立构建、独立部署、不同端口（不同 origin → localStorage 天然隔离）：

```powershell
# 管理后台（5174）
cd D:\file_java\mall-pro-learn\frontend-admin
npm run dev

# 业主商城（5175）——另开一个终端
cd D:\file_java\mall-pro-learn\frontend-mall
npm run dev
```

| 应用 | 端口 | 路由前缀 | 用途 |
|---|---|---|---|
| `frontend-admin` | 5174 | `/`、`/system/**`、`/goods/**` | 平台/商户后台 |
| `frontend-mall` | 5175 | `/mall/**` | C 端业主商城 |

两个应用的 Vite 代理都指向 Gateway 48080（`baseURL: '/app'`），后端分流方式不变。
原 `frontend/` 保留为历史单体版，**不再维护**——历史文档里的 `frontend/src/**` 路径指的是它。
详见《三端UI拆分说明.md》。

### 3.5 全套服务清单（含 8443 HTTPS 演练网关）

2026-12-10 实测的完整启动顺序与最终监听清单：

```
依赖层：MySQL 3306 · Redis 6379(Docker) · Nacos 8848/9848(native standalone)
后端层：mall-server 8089 · mall-system-server 8090 · mall-job-server 8091 · mall-gateway 48080
前端层：frontend-admin 5174 · frontend-mall 5175
可选层：mall-gateway 第二实例 8443（SPRING_PROFILES_ACTIVE=ssl，自签证书演练）
```

**启动顺序**：依赖层 → 打 jar（改过代码才需要）→ 四个后端 → 两个前端 → 可选 8443。

**健康判据**：

> ⚠️ **别用根路径 `/` 探活**。后端只注册了 `/app/{serviceCode}` 和 `/job/health`，
> 压根没有 `@GetMapping("/")`，所以打 `/` 得到 404 是**路由没匹配**，不是服务挂了。
> 更有迷惑性的是 8089：`GET /` 返回 HTTP 200，但 body 是 `{"code":500,"系统异常..."}`——
> 空 serviceCode 被通配接住后查不到命令。**404 和 200 都可能代表"这个路径不该打"**，
> 只有打明确注册过的端点才有意义。
>
> 另一个必须分清的点：**HTTP 状态码 ≠ 业务码**。本项目异常都收口成 `R` 对象，
> HTTP 恒 200，业务结果在 body 的 `code` 字段。所以：
> - 判断**服务通不通**：看 `curl -w "%{http_code}"` 不是 `000` 且有响应体
> - 判断**业务成不成功**：解析 body 的 `code`（200 成功 / 401 未登录 / 403 越权）
> - `000` 是 curl 自己的返回值（不是 HTTP 码），表示 TCP 连接都没建立：端口没监听、
>   防火墙拦截，或 `HTTPS_PROXY` 把 localhost 请求劫持了（用 `--noproxy '*'` 排除）

| 服务 | 判据（2026-12-10 实测） |
|---|---|
| Nacos 8848 | `GET http://localhost:8848/nacos/` → HTTP 200 |
| mall-server 8089 | **没有 actuator**（12-10 订正：以前 `/actuator/health` 的"200"其实是假象——静态资源找不到被通用异常处理转成 HTTP 200 + body `code:500`；现在修成正经 HTTP 404）。用 `GET /app/goods:list` → HTTP 200 + body `code:401 请先登录` 证明链路通。⚠️ 别用 `auth.login` / `auth.whoami` 探它——那是 system 域命令注册在 8090，直连 8089 会返回 `code:404 不认识这个命令`（第 11 期有意设计） |
| mall-system-server 8090 | **没有 actuator**（`/actuator/health` 是 404）；用 `GET /app/auth.whoami` → HTTP 200 + body `code:401` 证明整条链路通 |
| mall-job-server 8091 | **`GET /job/health`** → HTTP 200（没 actuator，根路径 404） |
| mall-gateway 48080 | `GET /actuator/health` → HTTP 200（根路径 `/` 是 404，正常） |
| 两个前端 | `GET /` → HTTP 200 且 title 正确（Vite 有 index.html）；`GET /app/auth.whoami` 经代理返回 HTTP 200 + body `code:401` |
| 8443 网关 | `curl -k https://localhost:8443/actuator/health` → HTTP 200（自签证书必须 `-k`） |

**验证登录**：`POST /app/auth.login` 带 `username=admin&password=123456`，
经 48080 或任一前端代理都应返回 **HTTP 200** + body `{"code":200, "data":{...permissions...}}`。
注意看的是 body 里的 `code`，不是 HTTP 状态——后者在业务失败时同样是 200。

## 4. 验证

### 4.0 一键体检（先看这个）

```powershell
powershell -ExecutionPolicy Bypass -File docs/deploy/health-check.ps1
```

只读检查 10 个端口 + 5 个 HTTP 探活，输出资产台账与状态，退出码 0/1 可直接给定时任务用。
以下各节是在它全绿之后的**深度验证**（Nacos 实例、业务命令、故障隔离），两者不互相替代。

报障排查用日志检索（`traceId` 只在 500 异常时生成，8 位十六进制）：

```powershell
powershell -File docs/deploy/trace-log.ps1                     # 最近带 traceId 的 500 异常汇总
powershell -File docs/deploy/trace-log.ps1 55acacf8            # 按 traceId 捞全部相关行 + 堆栈
powershell -File docs/deploy/trace-log.ps1 -Keyword "[SECURITY]" -Minutes 60
```

安全事件告警（M2 ⑦，按窗口统计 `[SECURITY_EVENT:XXX]` 与网关 status，退出码 1 触发推送）：

```powershell
powershell -File docs/deploy/security-alert.ps1                  # 默认 60min 窗口
powershell -File docs/deploy/security-alert.ps1 -ListRules       # 阈值/级别/应急章节
powershell -File docs/deploy/security-alert.ps1 -Json            # 接采集
```

> 生产激活 `SPRING_PROFILES_ACTIVE=prod`（可叠加 `prod,ssl`）：四模块 `application-prod.yml`
> 把 Actuator 收敛为仅 `health`，`SecretPreflight` 会在密钥仍是源码占位弱值或开关漏开时
> 直接终止启动；`ssl` profile 另开 HSTS。详见 `docs/上线前配置收敛与安全事件告警.md`。

### 4.1 Nacos 注册（四个实例 healthy）

Nacos 3.2.4 的登录接口要带 `serverIdentity` 头（值在 `D:\nacos-server\nacos324\conf\application.properties` 的 `nacos.core.auth.server.identity.value`），或从控制台登录：

```powershell
# 方式一：控制台登录看服务列表（最直观）
Start-Process "http://127.0.0.1:8848/nacos"   # 账号 nacos / 本地管理员密码

# 方式二：v3 client API（用 v1 登录接口，无需 serverIdentity 头）
$tok = (Invoke-RestMethod -Method Post "http://127.0.0.1:8848/nacos/v1/auth/users/login" `
  -Body @{ username='nacos'; password=$env:NACOS_PASSWORD }).accessToken
foreach ($svc in 'mall-system-server','mall-job-server','mall-pro-learn','mall-gateway') {
  $r = Invoke-RestMethod "http://127.0.0.1:8848/nacos/v3/client/ns/instance/list?serviceName=$svc&groupName=DEFAULT_GROUP&namespaceId=dev&accessToken=$tok"
  "$svc : instances=$($r.hosts.Count) healthy=$(($r.hosts | Where-Object healthy).Count)"
}
```

注意：v2 老接口 `/nacos/v2/ns/instance/list` 在 3.2.4 上返回 404（服务端已移除 v1/v2 Admin API），client 侧用 v3。

### 4.2 端到端六类请求

```powershell
# 登录（走 Gateway → system-server）
$body = @{ username='admin'; password='123456' }
$login = Invoke-RestMethod -Method Post "http://localhost:48080/app/auth.login" -Body $body
$token = $login.data.token

$h = @{ Authorization = "Bearer $token" }
# 注意：业务命令名是冒号（goods:list / order:list），不是点号；只有 auth.* 和
# system.context.echo 是点号。写错会返回 {"code":404,"msg":"不认识这个命令：goods.list"}。
foreach ($code in 'auth.whoami','goods:list','system:user:list','tenant:list',
                 'system.context.echo','order:list') {
  $r = Invoke-RestMethod "http://localhost:48080/app/$code" -Headers $h
  "$code -> $($r.code)"
}
```

全 200 即四进程 + Gateway 分流 + 分库都通。

### 4.3 故障隔离（可选）

停掉 8090 的进程后：`goods.list` 仍 200、`system:user:list` 变 500，Nacos 会摘除实例；重启后自动恢复注册。

### 4.4 任务进程自检（第 12 期）

```powershell
Invoke-RestMethod http://localhost:8091/job/health | ConvertTo-Json -Depth 5
```

三个字段是"活着的证据"，缺一不可：

| 字段 | 期望 | 说明 |
|---|---|---|
| `dependencies.redis/mysql.ok` | `true` | 现连一次，不是读缓存；任一为 false 返回 **503 DEGRADED** |
| `consumer.acked` | 随抢购增长 | 真消费过消息 |
| `consumer.gaveUp` | 一般为 `0` | 本进程累计"重试 3 次仍失败、主动留在 Pending"的条数（单调递增，重启归零） |
| `consumer.pendingNow` | 一般为 `0` | 此刻消费组 Pending 的真实长度（`XPENDING` 汇总）；非 0 且不下降说明积压在补偿里也没被消化 |
| `reconcile.rounds` / `compensate.rounds` | 启动 60s/120s 后 ≥1 | 定时任务真在跑，不是"进程活着但什么都没干" |

`gaveUp` 和 `pendingNow` 别混用：前者是进程内计数器，后者是问 Redis 要的实时值。

刚启动没跑过第一轮时 `status=WARMING`（HTTP 仍 200），这是正常状态，不是故障。

业务进程侧的反向验证——启动日志里应有一行：

```
WARN ... SeckillOrderConsumer : 本进程不启动 Stream 消费（mall.mq.consumer.enabled=false），消费由 mall-job-server 承担
```

**隔离实测**（本次验收做法）：停掉 8091 → 经 Gateway 抢购一次（返回 QUEUED，消息堆在 Stream）→ 重启 8091 →
约 1 秒内 `acked` +1 且订单落库。说明消费能力与业务进程彻底解耦，业务发版不再影响落单。

## 5. 一键回滚（服务版本）

> 范围：**只回退四个服务的 jar**，不动数据库、不动 Nacos 配置。数据库恢复走 `restore.sh`，配置恢复靠 git。

### 5.1 机制

`start-all.ps1` 健康检测通过后，自动把当前四个 jar 复制到
`backups/jars/last-known-good/`，并写 `manifest.json`（时间、git commit、四个 jar 的 SHA256）。
所以"上一个能跑的版本"总是有快照的——前提是成功启动过至少一次。

> 第 12 期之前的旧快照只有三个 jar，回滚脚本会明确报 `mall-job-server.jar 缺失` 并中止。
> 那种快照不能用于四进程拓扑，先完整启动一次刷新快照即可。

### 5.2 手动回滚

```powershell
cd D:\file_java\mall-pro-learn

# 先看快照信息（只读，不改任何东西）
powershell -File docs/deploy/rollback.ps1 -List

# 一键回滚：停四服务（倒序）-> 留当前 jar 现场 -> 恢复快照 -> 校验 SHA256 -> 重启
powershell -File docs/deploy/rollback.ps1            # 交互确认，输入 yes
powershell -File docs/deploy/rollback.ps1 -Force     # 跳过确认（自动化场景）
```

⚠️ 此操作会停止服务并用快照覆盖 `target/*.jar`，执行前会列出每个受影响文件和当前 PID。
回滚前的 jar 会留档到 `backups/jars/before-rollback_<时间戳>/`，防误操作丢现场。
恢复后逐个校验 SHA256，与快照不符就中止重启。

### 5.3 启动失败自动回滚

```powershell
powershell -File docs/deploy/start-all.ps1 -AutoRollback
```

启动后 60 秒内轮询健康状态（三个端口 LISTEN + Gateway 路由返回 200/401/403）。
失败时若存在健康快照，自动调用 `rollback.ps1 -Force` 回退并重启；没有快照则只报错提示。

### 5.4 前提与边界

- 第一次必须**成功启动一次**才有快照；没快照时 `rollback.ps1` 会明确拒绝。
- 快照 jar 约 160 MB（三个各 50 MB 左右），放在 `backups/jars/`，已 gitignore。
- Gateway 返回 503（后端未注册到 Nacos）**不算健康**，会触发回滚——这是有意的，避免"进程活着但服务不可用"。
- 端口被占用而"跳过启动"时不做健康检测和快照，避免把未知状态的 jar 记成健康。

## 6. 常见坑

| 现象 | 原因 / 处理 |
|---|---|
| 服务秒退，日志里 Nacos 401 | `NACOS_PASSWORD` 没设或错了；设完要**重开终端** |
| `config is empty` 警告 | dataId 必须等于 `spring.application.name`（`mall-pro-learn.yaml` / `mall-system-server.yaml` / `mall-gateway.yaml`），写错只 WARN 不报错 |
| 端口起不来但没报错 | `SERVER__PORT` 环境变量注入覆盖了 `server.port`；启动脚本已清掉，手动启动时自己 `Remove-Item Env:SERVER__PORT` |
| 秒杀请求返回 500，日志 `RedisConnectionFailureException` | Redis 没起（6379）；限流 / Lua 预减 / Stream / 登录失败锁定 / token 撤销都依赖它。登录本身查库，但失败计数与锁定、登出黑名单、撤销检查都要 Redis |
| `system:user:list` 看到 password 哈希 | 已修：`SysUser.password` 加 `@JsonIgnore` |
| 直连 8089 请求 `system:*` 返回 404 | 第 11 期有意设计：SystemGateway 已下线，必须走 Gateway 48080 |
| Gateway 路由静默失效（所有 `/app/**` 返回 404） | Gateway 5（Spring Cloud 2025.1.6）配置前缀是 `spring.cloud.gateway.server.webflux.*`（`routes` 与 `actuator.verbose.enabled`）。写成旧版 `spring.cloud.gateway.routes` 不报错但路由静默失效（12-23 Boot 4 升级实测） |
| Nacos 控制台登录失败 | 3.2.4 登录要带 `serverIdentity` 头（v3 接口）或走 v1；浏览器控制台不受影响 |
| 打包 repackage 失败、jar 被占用 | 先停 **8089/8090/8091/48080 四个**进程再 `mvn package`——job-server 也在跑时会锁自己的 jar，在它上面报 repackage failed |
| 服务起得来但几分钟后全没了，日志显示 `Started App` 又无报错 | ⚠️ **工具/终端任务结束时把子进程一起带走了**。`start-all.ps1` 的 `Start-Process` 在某些沙箱环境活不下来；改用后台任务逐个 `java -jar ...`，或 `-WindowStyle Hidden` 脱离父进程 |
| 起 vite 报 `Cannot find module` / node 路径不对 | 本机 node 实际在 `C:\Users\admin\.workbuddy\binaries\node\versions\22.23.4-6\node.exe`（不是 `D:\JAVA\nodejs`）。用 `& node.exe node_modules\vite\bin\vite.js --host 0.0.0.0`，并先 `$env:NODE_OPTIONS=''` |
| 前端 `5174` 起不来 / 端口占用 | 旧 `frontend/` 和 `frontend-admin/` 都写死 5174。旧目录已弃用（见 `frontend/DEPRECATED.md`），别启动它；`netstat -ano | findstr :5174` 查 PID 确认跑的是哪个 |
| 浏览器里点注册/登录报 `403`，但 curl 同样的接口是 200 | ⚠️ **CORS 白名单漏了新前端端口**（2026-12-10 踩过：拆出 5175 后没同步，业主端全挂）。浏览器自动带 `Origin`，curl 默认不带，所以 curl 测不出来。排查必须带 `-H "Origin: http://localhost:5175"` 复现。修：两个 `SecurityConfig` 的 `mall.cors.allowed-origins` 默认值加端口，或改 `MALL_CORS_ORIGINS`。**新增前端应用时同步这一处** |
| `GET /` 返回 HTTP 200 但 body 是 `code:500 系统异常` | Spring 6.1 的 `NoResourceFoundException` 被通用 `@ExceptionHandler(Exception)` 兜住了（12-10 修）。加专门的 handler 用 `@ResponseStatus(HttpStatus.NOT_FOUND)` 转 HTTP 404 + body `code:404`。注意这个异常在 `ResourceHttpRequestHandler` 抛，**不经过 AppController**，只改 AppController 没用 |

## 7. 相关文档

- `第10期-system-server独立进程.md` — 最初的双进程 + SystemGateway 转发
- `第11期-Gateway统一入口.md` — Gateway 路由、审计双写、密码泄露修复
- `第11期-真分库.md` — 分库方案与六个踩坑
- `第11期-配置中心.md` — Nacos 鉴权、dataId 命名、配置导入优先级
- `M3_CHECKLIST.md` — 生产上线预检（证书、备份、非 root 镜像等）
- `本地HTTPS演练.md` — 不买域名/不备案，本机自签证书 + SAN + 信任链 + 8443 网关的完整 HTTPS 演练
- `health-check.ps1` — 一键运维体检 / 最小资产台账（本目录）
- `trace-log.ps1` — 按 traceId / 关键字 / 时间聚合检索 `logs/*.log`（本目录）
- `变更记录模板.md` — 变更管理规则、回滚点写法与项目变更台账（本目录）
- `恢复演练记录-20261221.md` — backup.sh + restore.sh 两库实测对账记录（本目录）
- `凭据轮转台账.md` — 密钥/口令/证书的存放位置、轮换周期、到期日与操作手册（本目录）
- `check-secrets.ps1` — 凭据体检：11 个键齐全/长度/弱值/是否被 git 跟踪/证书有效期/truststore 可用性（本目录）
- `security-alert.ps1` — 安全事件告警扫描器：11 类事件阈值、只读统计、退出码 1 触发推送（本目录）
- `generate-db-truststore.sh` — 从 MySQL TLS 握手取 CA 生成 JDBC truststore（M3，四个后端 URL 依赖）
- `grant-least-privilege-learn.sh` — learn 侧三账号最小权限授权，幂等（M3）
- `../上线前配置收敛与安全事件告警.md` — M2 收尾三项：生产 fail-fast 自检 / HSTS 与安全响应头 / 告警规则
- `../运维体系与堡垒机评估.md` — 运维八块知识与本项目对照、堡垒机适配性结论及上服务器后的接入路线
