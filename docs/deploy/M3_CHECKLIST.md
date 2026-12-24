# M3 上线运维落地记录

> 整理日期：2026-12-03
> 对应：`SECURITY_HARDENING.md` §5-M3（证书 / 最小权限 DB / 非 root 容器 / 备份演练 /
> 默认口令 / 令牌轮换 / 渗透自查 / 应急预案）
> 原则：M3 是运维与合规，**不引入新的业务功能**；能本地实跑的当场验证，
> 跑不了的（真实 CA 证书、Docker 构建）如实标注。

---

## 0. 检查表

| # | 检查项 | 落地 | 状态 |
|---|---|---|---|
| ① | 证书 | `docs/deploy/generate-cert.sh`（keytool 生成 PKCS12，仅演练用自签）；生产用 CA 证书走 `MALL_SSL_*` 注入；**learn 侧 2026-12-23 补 `generate-db-truststore.sh` + 四处 URL `verifyServerCertificate=true`** | 脚本已验；learn 侧正负向实测 |
| ② | 最小权限 DB 账号 | `docs/deploy/create-db-users.sh`：`mall_app` 仅 DML、`mall_migrate` 才允许 DDL，均限本库；**learn 侧 2026-12-23 补 `grant-least-privilege-learn.sh`：三账号表级授权 + `REQUIRE SSL`** | 已验收；learn 侧负向实测 |
| ③ | 非 root 容器 | `docs/deploy/Dockerfile`：多阶段构建 + UID 10001 非 root 用户 | 已实跑：镜像构建成功，`docker inspect` 显示 `User=10001:10001`，容器内 `id` 为 mallpro |
| ④ | 备份与恢复演练 | `docs/deploy/backup.sh` / `restore.sh`，导入临时库对比一致性 | 已验收 |
| ⑤ | 默认口令强制修改 / 内部令牌轮换 | `config/ProductionPreflight.java`（`@ConditionalOnProperty`，prod 强制）+ `ContextPropagationFilter` 多令牌并存 | 已验收 |
| ⑥ | 渗透自查 + 应急预案 | `docs/PENTEST_CHECKLIST.md` / `docs/INCIDENT_RESPONSE.md` | 已验收 |

---

## 1. 部署脚本清单（`docs/deploy/`）

| 文件 | 作用 | 关键用法 |
|---|---|---|
| `create-db-users.sh` | 建 `mall_app`（SELECT/INSERT/UPDATE/DELETE）与 `mall_migrate`（含 DDL） | `MALL_DB_ROOT_PASSWORD=... MALL_APP_PASSWORD=... bash create-db-users.sh` |
| `backup.sh` | `mysqldump --single-transaction --no-tablespaces`，gzip，保留 7 份 | `MALL_DB_PASSWORD=... BACKUP_DIR=... bash backup.sh` |
| `restore.sh` | 先 `gzip -t` 校验再导入；非交互用 `FORCE_RESTORE=yes` | `FORCE_RESTORE=yes MALL_DB_NAME=<临时库> MALL_DB_PASSWORD=... bash restore.sh <file>` |
| `generate-cert.sh` | keytool 生成自签 PKCS12（仅开发/演练） | `MALL_SSL_KEYSTORE_PASSWORD=... bash generate-cert.sh ./certs/local.p12` |
| `Dockerfile` | 多阶段构建，运行阶段 JRE + UID 10001 非 root | `docker build -f docs/deploy/Dockerfile -t mall-pro:latest .`（上下文必须是项目根） |

**口令安全**：所有脚本都用临时 `defaults-extra-file`（`mktemp` + `chmod 600` + `trap` 清理）
传 MySQL 口令，不把密码暴露在进程列表 / shell 历史里。

---

## 2. 实测记录（2026-12-03）

### 2.1 最小权限账号（全部通过）

```
mall_app 读 goods_spu        → 4 行（允许）
mall_app DROP TABLE          → ERROR 1142 DROP command denied
mall_app CREATE DATABASE     → ERROR 1044 Access denied
SHOW GRANTS FOR mall_app     → USAGE on *.* + SELECT/INSERT/UPDATE/DELETE on mall_pro.*
```

关键点：先 `REVOKE ALL PRIVILEGES ON *.*` 再只补库级 DML，确保不残留隐式全局权限。

### 2.2 备份 → 恢复演练（全部通过）

- 用**最小权限账号** `mall_app` 执行 `backup.sh`，产出 12K `.sql.gz`
- 建临时库 `mall_pro_restore_test`，用 `restore.sh` 导入
- 对比结果与结论：

| 项目 | 原库 | 恢复库 |
|---|---:|---:|
| 表数 | 14 | 14 |
| `goods_spu` | 4 | 4 |
| `user_address` | 2 | 2 |

- 临时库与演练备份已删除，**原库数据一行未动**。

### 2.3 证书生成（通过）

`generate-cert.sh` 生成 `backend/target/m3-test.p12`（CN=localhost），`keytool -list` 可读；
临时证书已删除。

---

## 3. 踩坑

**`mysqldump` 与最小权限账号冲突**：MySQL 8 的 `mysqldump` 默认尝试导出 tablespaces，
需要 `PROCESS` 权限，最小权限账号会报
`Access denied; you need (at least one of) the PROCESS privilege(s) for this operation`。
备份文件虽然生成了，但这个错误不能留。修复：加 `--no-tablespaces`。
复测后零告警。**给应用账号收权限时，必须同步复查运维工具链的权限需求。**

---

## 4. 未实跑（诚实标注）

- **Docker 镜像构建**：✅ 2026-12-08 已实跑通过（本条旧的「daemon 未启动、只做静态检查」结论过时）。
  `docs/deploy/Dockerfile` 已重写为单文件四 target；gateway 镜像实构建成功并在容器内跑通：
  `User=10001:10001`、容器内 https `/actuator/health` 200、经网关路由正常。
  首次构建 14min（`dependency:go-offline` 680s），二次 15s（pom 层缓存 + `.m2` cache mount）。
  另三个 target（server / system-server / job-server）与 gateway 共用同一个 build 阶段，未逐个实跑。
  详见《上线前3-SSL与容器化.md》。
- **真实 CA 证书**：`generate-cert.sh` 只生成自签证书用于本地/演练，
  生产需申请 CA 证书并通过 `MALL_SSL_KEYSTORE` / `MALL_SSL_KEYSTORE_PASSWORD` 注入。
- **完整 `prod` profile 激活**：需全套无默认值环境变量 + 正式证书；
  M2 已验证 HSTS，M1 已验证 `reset-enabled=false` 开关效果。
- **备份异地存放 / 定期演练调度**：脚本已具备保留 7 份能力，
  但 cron / 对象存储上传属于具体机房环境，未接入。

---

## 5. 验收结果（2026-12-03 实测）

### 5.1 启动预检 fail-fast（通过）

`--mall.preflight.enabled=true` + 全套开发默认值启动 → **BUILD FAILURE**，日志列出 6 项：
JWT secret 开发默认值、内部令牌开发默认值、CORS 含 localhost、`seckill.reset` 仍开启、
DB 账号是 root、**2 个启用账号仍用默认口令 123456**。

换成强配置启动（`MALL_JWT_SECRET` / `MALL_INTERNAL_TOKEN` / CORS 正式域名 /
`reset-enabled=false` / `mall_app` 账号 / `check-password=false`）→ **Started App 成功**。
这一次启动同时证明了最小权限账号足以支撑应用运行（只需 DML，不需要 DDL）。

> `check-password=false` 仅用于本轮演练，不改动用户口令；prod profile 里固定为 true。

### 5.2 内部令牌平滑轮换（4/4 通过）

| 场景 | 结果 |
|---|---|
| 旧令牌 `MALL_INTERNAL_TOKEN` | HTTP 200，读到 3 条活动 |
| 新令牌 `MALL_INTERNAL_TOKENS` | HTTP 200，读到 3 条活动 |
| 错误令牌 | HTTP 403 |
| 无令牌 + 伪造内部头 | HTTP 403 + 告警 |

### 5.3 附带验收：收货地址域（11/11 通过）

列表/详情手机号脱敏（`139****0000`）；新增 + 同 `requestNo` 幂等返回同一 addressId；
新增默认地址后全表只有一个默认；`setDefault` 重复调用幂等；`update` 脱敏；
同租户他人 user=999 查地址返回 `code=404`；非法手机号 400；不存在的地址 404。

### 5.4 文档交付

- `docs/PENTEST_CHECKLIST.md`：越权 / 改价 / 重放 / 上传四类用例 + 实测结果，
  其中上传当前 N/A（项目无上传接口，清单保留给未来新增时执行）。
- `docs/INCIDENT_RESPONSE.md`：JWT 泄露、内部令牌泄露、DB 泄露、限流失效、
  误删数据、越权/改价漏洞六类处置流程 + 日志排查命令 + 记录模板。

### 5.5 额外踩坑

验收脚本误判：内部头越权用例返回的是 **HTTP 200 + JSON `code=404`**，
只检查 HTTP 状态码会误报失败。判断业务结果必须解析 body 的 `code`。

---

## 6. 环境清理

演练临时库 `mall_pro_restore_test`、演练备份、临时证书均已删除；
地址域测试数据已清理并恢复初始默认标记；`mall_app` / `mall_migrate` 账号按 M3 成果保留
（口令由环境变量注入，勿提交到仓库）；8090 实例已停，8088 旧实例未动。

---

## 7. 2026-12-23 补记：learn 侧证书 truststore 与最小权限账号

> 本文 §0~§6 记录的是 2026-12-03 本体 `mall-pro` 的 M3 演练；learn 侧四进程 + 真分库 +
> ES/Stream 是另一套现状，本节补记 learn 侧实际落地，详见
> `docs/M3-证书truststore与最小权限DB账号.md`。

| 项 | 落地 | 验证 |
|---|---|---|
| JDBC 证书链校验 | `generate-db-truststore.sh` 从 MySQL TLS 握手取自签 CA → `certs/mysql-truststore.p12`；四个 datasource URL 加 `verifyServerCertificate=true` + `trustCertificateKeyStore*`，变量无默认值 | 正向 TLSv1.3 连通；换无关 CA → `Path does not chain with any of the trust anchors` |
| 最小权限账号 | `grant-least-privilege-learn.sh`：`mall_server` 10 表 DML、`mall_system` 5+7 表 DML（去掉 `ALL PRIVILEGES`）、新建 `mall_job` 只给 3 表 4 权限；三账号 `REQUIRE SSL` | 越权 UPDATE/CREATE → ERROR 1142；明文连接 → ERROR 1045 |
| 配套 | `check-secrets.ps1` 11 键 + truststore 校验；`SecretPreflight` prod 自检 truststore；`start-all.ps1` 切 `mall_job`；台账 #11/#12 | `check-secrets.ps1` 退出 0；全量测试 215/215 |

**2026-12-24 补记：learn 侧渗透自查与备份恢复复演已实测**

| 项 | 结果 |
|---|---|
| 渗透自查 | `docs/deploy/penetration-selfcheck.py` 经网关 48080：签名段 47 项 OK=38/FAIL=0/SKIP=9，基线段 41 项 OK=31/FAIL=0/SKIP=10；详见 `docs/M3-渗透自查与应急预案清单.md` §4 |
| 备份恢复复演 | `backup.sh` + 两临时库 `restore.sh` + 逐表对账：`mall_pro_learn` 15 表/155 列、`mall_system_learn` 5 表/45 列，行数与排序规则全一致，临时库已清理 |
| 未实跑边界 | 不打断全局 Redis/ES 的 fail-closed/fail-open 由单测覆盖；`INCIDENT_RESPONSE.md` §7 联络人仍为 TBD |

**2026-12-24 11:45 compose 对齐 M3（为容器实跑扫清配置漂移）**

| 漂移项 | 修复 |
|---|---|
| 两处 DB URL 仍 `useSSL=false` | 改 `useSSL=true`（三账号 `REQUIRE SSL`），`verifyServerCertificate` 与 truststore 参数由各模块 `application.yml` 追加 |
| 缺 truststore 变量与挂载 | `x-common-env` 增 `MALL_DB_TRUSTSTORE_URL=file:/app/certs/mysql-truststore.p12` + 口令；抽 `x-common-volumes` 给四容器统一只读挂 `certs/` |
| `mall-job-server` 复用 `mall_server` | 改 `MALL_DB_USER=mall_job` + `MALL_DB_PASSWORD_JOB` |
| `MALL_FORCE_CHANGE_PASSWORD` 缺值 | 本地 `.env.local` 补 `false`（配合 `MALL_ALLOW_DEV_WEAK_PASSWORD=true`），保留 compose `:?` 阻断设计 |
| 校验 | `docker compose -f docs/deploy/docker-compose.yml --env-file .env.local config --quiet` 退出 0；四容器 `volumes` 均 `/app/certs` 只读 |

**2026-12-24 11:57 容器四 target 实跑通过**

| 项 | 结果 |
|---|---|
| 构建与启动 | `docker compose -f docs/deploy/docker-compose.yml --env-file .env.local up -d --build` 四镜像 Built + Started（gateway/server/system-server/job-server:0.0.1） |
| 非 root | 四容器 `docker exec <c> id` 均 `uid=10001(mallpro) gid=10001(mallpro)`；PID 1 进程用户 `mallpro` |
| 容器独立承载 | 停宿主机四服务后，`https://localhost:8443/app` 六类请求全 `code=200`；ES IK「耳机 / 无线耳机 / 蓝牙 / 降噪」全 `total=1`；HSTS + 7 类安全头生效且无重复、无 `Server` 头 |
| 第 5 处漂移修复 | 容器 `MALL_ES_URIS` 未注入导致默认 `127.0.0.1:9200` 降级 MySQL；`x-common-env` 补 `MALL_ES_URIS=http://host.docker.internal:9200` 后降级日志 0 |
| 环境注意 | 无密码 `mall-redis` 容器曾占 `0.0.0.0:6379` 与本机 Redis 8.10 冲突，已停该容器并让本机 Redis 以 `--bind 0.0.0.0` 统一承载；Nacos 实例摘除瞬间有约 8 秒旧地址缓存导致单次 500，推送后恢复 |
| 收尾 | `compose down` 保留四镜像；宿主机 `health-check.ps1` 11 端口全 OK |
