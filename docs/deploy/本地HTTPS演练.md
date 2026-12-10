# 本地 HTTPS 演练（不买域名、不备案、不申请 CA 证书）

> 整理日期：2026-12-10 · 适用：第 12 期四进程架构 + 三端 UI 拆分之后
>
> 目的：在本机把「域名 ↔ 证书 SAN ↔ 信任链 ↔ TLS 终止点」这条链路跑通并看懂，
> **不需要真实域名、不需要 ICP 备案、不需要 CA 签发证书**。
> 与《上线前3-SSL与容器化.md》的区别：那篇是生产 TLS 方案，这篇是本地教学演练。

## 一、演练时的拓扑

```
浏览器 ──http──▶ Vite(5174/5175) ──https 自签──▶ mall-gateway(8443, ssl profile)
                                                      │ 内网 http lb://
                                     ┌────────────────┼────────────────┐
                                     ▼                ▼                ▼
                              mall-server(8089)  system(8090)    job(8091, 不接请求)

原有 48080 明文网关 ── 仍在跑，属于另一套实例，本次不动它
```

**必须说清的边界**：浏览器到 Vite 这一段仍是 **HTTP**，HTTPS 只发生在
`Vite → Gateway`。这是本地演练的简化，不是生产形态。生产里浏览器直接 HTTPS 到
Nginx/SLB（见《上线前3-SSL与容器化.md》§二），前端静态页也由它托管。

## 二、三步搭起来

### 1. 重签一张带假域名 SAN 的自签证书

```bash
cd D:/file_java/mall-pro-learn
cp certs/mall-pro.p12 certs/mall-pro.p12.bak          # 旧证书留档（可选）
rm -f certs/mall-pro.p12                              # keytool 不会覆盖同名别名，必须先删
MALL_SSL_CN=localhost \
MALL_SSL_SAN='dns:localhost,dns:admin.mall.test,dns:mall.mall.test,ip:127.0.0.1' \
MALL_SSL_KEYSTORE_PASSWORD=devpass123 \
bash docs/deploy/generate-cert.sh ./certs/mall-pro.p12

# 导出证书（不含私钥），用来演示"把自签证书当 CA 信任"
keytool -exportcert -rfc -alias mallpro \
  -keystore certs/mall-pro.p12 -storepass devpass123 \
  -file certs/mall-pro-ca.pem
```

> `.gitignore` 已忽略 `certs/`、`*.p12`、`*.pem`、`*.key`，产物不会进仓库。
> `devpass123` 是演练口令（沿用《上线前3》§6.1），**正式上线前必须换掉或删掉**。

在 `.env.local` 补一行（不进仓库）：

```properties
MALL_SSL_KEYSTORE_PASSWORD=devpass123
```

### 2. 单独起一个 8443 的 HTTPS 网关（不动现有四服务）

用 **PowerShell**（不要用 bash：bash 会话注入了 `SERVER__PORT` 会抢端口）：

```powershell
$root = 'D:\file_java\mall-pro-learn'
Set-Location $root
[Environment]::SetEnvironmentVariable('SERVER__PORT', $null, 'Process')
foreach ($v in 'NACOS_PASSWORD','REDIS_PASSWORD') { [Environment]::SetEnvironmentVariable($v, $null, 'Process') }
foreach ($v in 'http_proxy','https_proxy','all_proxy','no_proxy') {
  if ([Environment]::GetEnvironmentVariable($v, 'Process')) { [Environment]::SetEnvironmentVariable($v, $null, 'Process') }
}
Get-Content '.env.local' | ForEach-Object {
  $line = $_.Trim()
  if ($line -and -not $line.StartsWith('#') -and $line -match '^\s*([A-Z0-9_]+)\s*=\s*(.*)$') {
    [Environment]::SetEnvironmentVariable($Matches[1], $Matches[2].Trim().Trim('"').Trim("'"), 'Process')
  }
}
$env:SPRING_PROFILES_ACTIVE = 'ssl'
$env:MALL_SSL_KEYSTORE = 'file:./certs/mall-pro.p12'
Start-Process -FilePath 'java' -ArgumentList '-jar','backend\mall-gateway\target\mall-gateway-0.0.1.jar' `
  -WorkingDirectory $root -PassThru -WindowStyle Hidden `
  -RedirectStandardOutput "$root\logs\gateway-ssl.out.log" `
  -RedirectStandardError "$root\logs\gateway-ssl.err.log"
```

日志出现 `Netty started on port 8443` + `Started GatewayApp` 即成功。

**这一段四个前置条件全是踩过的坑，一个都不能省**：

| 坑 | 现象 | 处理 |
|---|---|---|
| Process 级残留旧 `NACOS_PASSWORD` | Nacos 401 `User not found`，启动失败 | 显式清空再从 `.env.local` 读。`start-all.ps1` 是"进程已有就不覆盖"，旧值会赢 |
| 用户级 14 位旧密码 vs `.env.local` 24 位新密码 | 同上 | 本次实测就是 `processLen=14 / fileLen=24` |
| `SERVER__PORT` 注入 | 端口被抢 | 清空 |
| `HTTPS_PROXY` 与 `https_proxy` 同名 | `Start-Process` 抛 `Item has already been added` | 清小写副本（Windows 大小写不敏感） |

另外：新实例注册到 Nacos 时 `mall-gateway` 会有两个实例（48080 + 8443），
没有任何地方用 `lb://mall-gateway`，所以互不影响。

### 3. 前端切到 8443

两个 `vite.config.js` 已加可选开关（**不设就还是原来的 48080，零破坏**）：

```powershell
$env:VITE_API_TARGET = 'https://localhost:8443'
cd D:\file_java\mall-pro-learn\frontend-admin
npm run dev                       # 5174；frontend-mall 同理是 5175
```

`secure: false` 是给自签证书用的，没有它 Vite 代理会报
`UNABLE_TO_VERIFY_LEAF_SIGNATURE`；对 http 目标无影响。

## 三、验证清单（本次实测结果）

```bash
cd D:/file_java/mall-pro-learn
C="curl --noproxy '*' -s -o /dev/null -w '%{http_code}' --max-time 6"

# ① 跳过校验（等价于浏览器点"仍要继续"）
curl --noproxy '*' -k $C https://localhost:8443/actuator/health            # 200
curl --noproxy '*'    $C https://localhost:8443/actuator/health            # 000 ← 自签不被信任

# ② 把自签证书当 CA 信任（等价于把证书导进系统信任根）
curl --noproxy '*' --cacert certs/mall-pro-ca.pem $C https://localhost:8443/actuator/health   # 200

# ③ 用 --resolve 假装域名解析，不用改 hosts 文件
curl --noproxy '*' --cacert certs/mall-pro-ca.pem \
  --resolve admin.mall.test:8443:127.0.0.1 $C https://admin.mall.test:8443/actuator/health  # 200
curl --noproxy '*' --cacert certs/mall-pro-ca.pem \
  --resolve mall.mall.test:8443:127.0.0.1 $C https://mall.mall.test:8443/actuator/health   # 200

# ④ 域名不在 SAN 里 → 握手失败，报错会列出证书里所有的名字
curl --noproxy '*' --cacert certs/mall-pro-ca.pem \
  --resolve wrong.mall.test:8443:127.0.0.1 -v https://wrong.mall.test:8443/actuator/health
#   schannel: connection hostname (wrong.mall.test) did not match against
#            certificate name (localhost) / (admin.mall.test) / (mall.mall.test)

# ⑤ 明文打 HTTPS 端口
curl --noproxy '*' $C http://localhost:8443/actuator/health                 # 000

# ⑥ 经网关的业务路由（证明 lb:// 转发正常）
curl --noproxy '*' -k -s -i https://localhost:8443/app/auth.whoami
#   HTTP/1.1 200 OK ... {"code":401,"data":null,"msg":"请先登录"}

# ⑦ TLS 版本与证书
echo | openssl s_client -connect localhost:8443 -servername localhost 2>/dev/null \
  | grep -E 'Protocol|subject=|Verify return code'
#   Protocol: TLSv1.3 / subject=... CN=localhost / Verify return code: 18 (self-signed certificate)

# ⑧ 前端整条链路
curl --noproxy '*' -s http://localhost:5174/app/auth.whoami
#   {"code":401,"data":null,"msg":"请先登录"}
```

**关于「无明文旁路」**：`netstat :48080 → 空` 那条结论属于"整套服务只用 8443"的生产形态。
本次是**并行演练**，48080 属于原有实例（PID 27516）仍在监听；正确检查方式是看
`8443` 那个进程自己只监听 8443：

```powershell
Get-NetTCPConnection -State Listen -OwningProcess <8443 的 PID> | Select-Object LocalPort
# 本次输出：8443（只有一个）
```

## 四、四个知识点

1. **信任链**：`-k` = 跳过校验 = 浏览器点"高级 → 仍要继续"；`--cacert` = 把这张自签证书
   当成可信根。自签证书的问题不是"没加密"，而是"没人证明这个公钥属于谁"。
2. **浏览器只认 SAN，不认 CN**。证书里 `CN=localhost`，但访问 `admin.mall.test` 能通，
   靠的是 SAN 里有 `dns:admin.mall.test`；`wrong.mall.test` 被拒时报错列出的三个名字
   正是 SAN 的三项。这就是《上线前3》反复强调 `MALL_SSL_SAN` 的原因。
3. **`curl --resolve` 代替改 hosts**：`--resolve host:port:ip` 只在本次连接里覆盖 DNS，
   不用改 `C:\Windows\System32\drivers\etc\hosts`（那需要管理员权限），演示域名概念刚好。
4. **TLS 在网关终止，内网仍是明文 HTTP**。加密只覆盖"客户端 → 入口"这一段，
   入口之后的 `lb://` 转发靠内网隔离保护，不是靠 TLS。

## 五、两个实测发现（顺手记下，别当 bug 修）

- **HSTS 头在本地仓库里没有实现**。HTTPS 响应里没有 `Strict-Transport-Security`。
  查 `backend/mall-system-server/.../SecurityConfig.java` 与全 `backend/` 搜索，
  都没有 `hsts` / `Strict-Transport-Security` 配置。`docs/M2_CHECKLIST.md` §99 写的
  "仅 HTTPS 下额外带 HSTS" 是把本体 `mall-pro` 的结论抄进了练习版——与
  `docs/REDIS_CODE_GUIDE.md` §7 记录的 `SecurityStore/LogoutCmd` 错位同源。
  **本次沿用上次的边界：只记录，不改安全文档。**
- **`forward-headers-strategy: framework` 是为"网关前面还有 Nginx"准备的**，
  不是让网关给下游补 `X-Forwarded-Proto`。走"网关直终 TLS"这条路线时，
  下游看到的是内网 http。若将来要让下游感知 https，需在前置 Nginx 显式
  `proxy_set_header X-Forwarded-Proto $scheme;`（见上一轮给出的生产配置）。

## 六、想让浏览器真显示绿锁（可选，本次未做）

需要三件事，都涉及系统级修改，留给你自己决定：

```powershell
# 1) 管理员 PowerShell：把自签证书导入受信任的根证书颁发机构
Import-Certificate -FilePath 'D:\file_java\mall-pro-learn\certs\mall-pro-ca.pem' `
  -CertStoreLocation Cert:\LocalMachine\Root

# 2) 管理员编辑 C:\Windows\System32\drivers\etc\hosts，加两行
#    127.0.0.1  admin.mall.test
#    127.0.0.1  mall.mall.test

# 3) 前端也要走 https：Vite 的 server.https 需要 key + cert（从 p12 导出 pem），
#    或让浏览器直接访问 https://localhost:8443（但网关只提供 API，不托管前端页面）
```

## 七、收尾 / 恢复默认

```powershell
# 停掉本次额外起的两个进程（不影响原有 48080 四服务）
Get-NetTCPConnection -State Listen -LocalPort 8443,5174 |
  ForEach-Object { Stop-Process -Id $_.OwningProcess -Force }
```

回到原来的明文开发模式：不设 `VITE_API_TARGET`、不设 `SPRING_PROFILES_ACTIVE`，
并把 `.env.local` 里的 `MALL_SSL_KEYSTORE_PASSWORD` 注释掉即可。`certs/` 可整个删掉。

## 八、与生产路线的对应

| 本演练 | 生产 |
|---|---|
| 自签 p12 + `devpass123` | CA 签发的 fullchain + 强口令（或 Nginx 直接用 pem） |
| `localhost` / `*.mall.test`（`--resolve` 假装） | 真域名 + ICP 备案 + DNS A 记录 |
| `VITE_API_TARGET` 让 Vite 代理到 8443 | Nginx 托管 `dist`，同域反代 `/app` |
| 网关直终 TLS（路线 A） | 推荐 Nginx/SLB 终止 TLS（路线 B）：证书用 pem、续期只 reload nginx |
| 365 天自签 | 免费 DV 证书 90 天，必须 certbot/acme.sh 自动续期 |
