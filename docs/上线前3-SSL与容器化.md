# 上线前 #3 · TLS 入口与容器化（2026-12-08）

> 状态：代码侧已完成并实测通过（TLS 裸 jar + 容器双跑）。
> 剩下的只有「域名 + 证书」——这两样只能你给，应用侧已经不需要再改。Docker 这台机器就能构建。

## 一、先划清边界

| 事项 | 谁做 | 现在状态 |
|---|---|---|
| 网关 TLS 开关（profile + 全套 `server.ssl.*`） | 我 | ✅ 已完成，实测 TLSv1.3 握手成功 |
| 四模块 Dockerfile（原文件已随分包失效） | 我 | ✅ 已重写为单文件多 target，**gateway 镜像实构建并在容器里跑通** |
| compose 编排四个进程 | 我 | ✅ 已写，`docker compose config` 校验通过 |
| 证书生成脚本支持 SAN | 我 | ✅ `generate-cert.sh` 已加 `MALL_SSL_SAN` |
| **域名** | 你 | 留空。代码里没有任何硬编码域名，域名只影响证书 SAN |
| **证书**（CA 签发或自签） | 你 | 放 `certs/`，两个环境变量指过去即可 |
| **另外三个镜像的实构建** | 你 | 同一 build 阶段，我验了 gateway；server / system-server / job-server 各一条 `--target` 即可 |

**域名留空具体影响什么**：什么都不影响。应用层不需要知道自己叫啥——证书路径、口令、端口全是环境变量；域名只出现在证书的 CN/SAN 里。等你有域名了，重签一次证书、把 `MALL_SSL_SAN` 传进去，应用侧一行都不用改。

## 二、TLS 为什么做成 profile，而不是一行环境变量

最初的想法是直接在 `application.yml` 里写：

```yaml
server:
  ssl:
    key-store: ${MALL_SSL_KEYSTORE:}
```

**这条走不通**。`server.ssl.enabled` 默认是 `true`，key-store 展开成空串后，Spring 启动期会去读一个空路径的 keystore 直接抛异常——开发环境没配证书就起不来，而且报错信息跟"你没配证书"完全不像。

改成 profile（`backend/mall-gateway/src/main/resources/application-ssl.yml`）：

- **不激活** → 整个文件不读，48080 明文照旧，开发体验零变化；
- **激活**（`SPRING_PROFILES_ACTIVE=ssl`）→ 只监听 8443 HTTPS，缺证书/口令错就明确启动失败。

关键取舍：**激活后 48080 彻底不监听**。

```
                       ┌──────────────────────────────┐
   Internet ──443/8443──▶  mall-gateway (TLS 终止)     │
                       │  Netty, 唯一对外端口          │
                       └───────────┬──────────────────┘
                                   │ 内网 HTTP（lb://）
              ┌────────────────────┼────────────────────┐
              ▼                    ▼                    ▼
        mall-server          mall-system-server    (mall-job-server
        8089                 8090                  只出站，不接请求)
```

不留明文旁路的理由很直接：只要 48080 还能连，加密就是"可选"的，攻击者绕一下就到了。真要 80→443 跳转，让 nginx / SLB 做 301，别在应用里开双端口。

## 三、你要做的（三步）

### 1. 证书

演练/自签（现在就能跑）：

```bash
MALL_SSL_KEYSTORE_PASSWORD='换一个强口令' \
bash docs/deploy/generate-cert.sh ./certs/mall-pro.p12
```

域名到位后（把域名写进 SAN，浏览器/客户端只认 SAN 不认 CN）：

```bash
MALL_SSL_CN=api.example.com \
MALL_SSL_SAN=dns:api.example.com,dns:www.example.com \
MALL_SSL_KEYSTORE_PASSWORD='强口令' \
bash docs/deploy/generate-cert.sh ./certs/mall-pro.p12
```

正式 CA 证书（Let's Encrypt / 云厂商签发的 fullchain）：

```bash
openssl pkcs12 -export -name mallpro \
  -inkey privkey.pem -in fullchain.pem \
  -out certs/mall-pro.p12 -passout pass:'强口令'
```

> `certs/`、`*.p12`、`*.pem`、`*.key` 全部已进 `.gitignore`。私钥入库等于把域名交出去。

### 2. 环境变量

`.env.local` 补两行（模板见 `docs/deploy/.env.local.example`）：

```properties
MALL_SSL_KEYSTORE_PASSWORD=上面那个口令
# 本地 java -jar 跑法用相对路径；容器里由 compose 覆盖成 file:/app/certs/mall-pro.p12
# MALL_SSL_KEYSTORE=file:./certs/mall-pro.p12
```

### 3. 启动与验证

```powershell
# 本地（PowerShell，注意别在 bash 里起：bash 会话注入了 SERVER__PORT=56125 会抢端口）
$env:SPRING_PROFILES_ACTIVE='ssl'
$env:MALL_SSL_KEYSTORE_PASSWORD='...'
java -jar backend\mall-gateway\target\mall-gateway-0.0.1.jar
```

验证三件事：

```powershell
curl.exe -k -s -o NUL -w "%{http_code}`n" https://localhost:8443/actuator/health   # 200
curl.exe -s -o NUL -w "%{http_code}`n" http://localhost:8443/actuator/health       # 000（明文被拒）
netstat -ano | Select-String ':48080\s'                                            # 空（无明文旁路）
```

## 四、容器化：为什么是一个文件四个 target

旧 `docs/deploy/Dockerfile` 是单模块时代的产物（`COPY backend/src`），第 9 期分包后它已经跑不通了——`backend/` 下没有 `src/`，只有 5 个模块。

重写方案：**一份 build 阶段 + 四个运行 target**。理由：5 个模块共用同一份父 pom、同一个 `mall-api`、同一棵依赖树，拆成 4 个 Dockerfile 就是把「下载全量依赖」重复 4 遍（每遍 2~5 分钟），而且 4 份构建逻辑迟早不一致。

```bash
# 上下文必须是仓库根目录；BuildKit 复用 build 层，后三个 target 只是打 tag
docker build -f docs/deploy/Dockerfile --target gateway       -t mall-pro-learn/gateway:0.0.1       .
docker build -f docs/deploy/Dockerfile --target server        -t mall-pro-learn/server:0.0.1        .
docker build -f docs/deploy/Dockerfile --target system-server -t mall-pro-learn/system-server:0.0.1 .
docker build -f docs/deploy/Dockerfile --target job-server    -t mall-pro-learn/job-server:0.0.1    .
```

关键点：

1. **先拷 6 个 pom 再拷源码**：pom 不变 → 依赖层缓存命中，改代码不重下依赖；
2. **`--mount=type=cache,target=/root/.m2`**：跨镜像复用 Maven 本地仓库（需要 BuildKit，Docker 23+ 默认开）；
3. **非 root UID 10001 固定**：k8s `runAsNonRoot` 需要已知非 0 UID，挂载证书的 `chown` 也不会在不同机器上错位；
4. **`-XX:MaxRAMPercentage` 而不是 `-Xmx`**：容器里看到的是宿主机内存，写死 `-Xmx` 会被 OOMKill 或浪费；
5. **job-server 单独把堆压到 45%**：跑批不吃在线流量，内存让给 server；
6. **`.dockerignore` 挡掉 `target/`、`node_modules/`、`certs/`、`.git/`**——层是只读的，证书和 `.env.local` 一旦进去就删不掉；
7. **必须自建 `/home/mallpro`**：`useradd -r` 不创建家目录，而 Nacos 客户端要把配置快照写到 `${user.home}/nacos/config/...`。目录不存在不影响启动，但会一直刷 `save snapshot error`，等 Nacos 真挂掉时**没有快照可降级**——`optional:` 会退化成"什么配置都没读到"。这条是跑容器时才暴露的，只做文件侧核对发现不了。

## 五、compose 编排

```bash
# 仓库根目录执行；--env-file 让 compose 能解析 ${...} 插值
docker compose -f docs/deploy/docker-compose.yml --env-file .env.local up -d --build
```

三个前置条件（容器起不来几乎都是这三条）：

1. **MySQL / Redis / Nacos 不进 compose**，跑在宿主机上。容器里的 `localhost` 是容器自己，所以统一用 `host.docker.internal`；Linux 上靠 `extra_hosts: host-gateway` 映射。
   另外 `x-common-env` 现在强制显式声明 `MALL_FORCE_CHANGE_PASSWORD`（生产 `true`，本地 `false` + 豁免），漏设会在 `docker compose config` 阶段报错——详见 `docs/强制改密闸门防御与兜底.md` §3.1。
2. **`NACOS_ADDR` 不能沿用 `.env.local` 里的 `127.0.0.1:8848`**——那是宿主机视角，进容器就指向容器自己了。compose 里写死 `host.docker.internal:8848`。
3. **证书以只读 volume 挂到 `/app/certs`**，`ro` 能挡住"改证书"这个攻击面。

编排里两个容易漏的细节，都写在注释里了：

- `mall-server` 必须带 `MALL_MQ_CONSUMER_ENABLED=false` / `MALL_JOB_LOCAL_SCHEDULING=false`。容器里没有 `start-all.ps1` 帮忙追加那两行启动参数，忘了就会**两个进程同时消费、同时跑对账**（同组竞争消费不会重复建单，但定时任务没有协调机制，日志翻倍、口径打架）。
- `mall-system-server` 只有 `MALL_SYSTEM_DB_PASSWORD` 一个口令变量，两个数据源共用。当年共用 `MALL_DB_USER` 被串成 `mall_server`，直接 `Access denied`——别合并回去。

### 6.1 裸 jar（宿主机）

自签证书 `certs/mall-pro.p12`（口令 `devpass123`，**演练专用，正式上线前换掉或删除**）启动网关：

```
The following 1 profile is active: "ssl"
Netty started on port 8443

HTTPS /actuator/health          → 200
TLS 协商                        → Tls13, AES128/SHA256
证书主题                         → CN=localhost, OU=dev, O=mall-pro...
经网关路由 /app/auth.whoami      → {"code":401,"msg":"请先登录"}   ← 证明 lb:// 转发正常
明文请求 http://localhost:8443   → 000（连接被拒）
netstat :48080                  → 空（无明文旁路）
```

### 6.2 容器（gateway target）

```
docker build --target gateway  → 首次 14min（dependency:go-offline 680s，依赖全量下载）
                                 二次 15s（pom 层命中 + .m2 cache mount，只重跑 package 8s）
docker inspect .Config.User    → 10001:10001
容器内 id                      → uid=10001(mallpro)
容器内日志                     → profile ssl / Netty 8443 / Started in 3.9s
容器内 https /actuator/health   → 200（证书以 ro volume 挂在 /app/certs）
容器内 /app/auth.whoami        → 转发正常
Nacos 快照                     → /home/mallpro/nacos/config/ 已生成，save snapshot error 0 条
```

**没验证的**：`server` / `system-server` / `job-server` 三个 target 的实构建。它们和 gateway 共用同一个 build 阶段，差异只有最后一行 `COPY target/*.jar`，风险极低；你各跑一条 `--target` 就能确认。整栈 `compose up` 也没跑（会真起四个容器抢 8089/8090/8091 端口，和你现在本机跑的四个 java 进程冲突）。

## 七、改动文件清单

| 文件 | 动作 |
|---|---|
| `backend/mall-gateway/src/main/resources/application-ssl.yml` | 新增（TLS profile） |
| `backend/mall-gateway/src/main/resources/application.yml` | 加 `forward-headers-strategy: framework` + 注释指向 ssl profile |
| `docs/deploy/Dockerfile` | 重写（单文件四 target） |
| `docs/deploy/docker-compose.yml` | 新增（四进程编排） |
| `docs/deploy/generate-cert.sh` | 加 `MALL_SSL_SAN` / `MALL_SSL_KEY_ALIAS` |
| `docs/deploy/.env.local.example` | 加 TLS 段 |
| `.dockerignore` | 新增 |
| `.gitignore` | 加证书 / 私钥规则 |

## 八、后续可以做的（不影响上线）

- **HTTP/2**：`application-ssl.yml` 里 `server.http2.enabled` 已注释好，确认链路（无老旧代理）后放开即可，JDK 21 的 ALPN 没问题。
- **双端口统一跳转**：如果后面确定要在应用层做 80→443，需要在网关里加第二个 connector（`WebServerFactoryCustomizer`），比 nginx 302 复杂得多，不建议。
- **证书轮换**：`MALL_SSL_KEYSTORE` 支持热替换的前提是重启进程；真要不停机轮换，得在前面的 LB 上做。
