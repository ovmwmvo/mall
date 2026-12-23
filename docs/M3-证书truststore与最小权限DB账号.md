# M3 落地：证书 truststore 与最小权限 DB 账号

> 日期：2026-12-23
> 范围：`mall-pro-learn` 四进程 + MySQL 8.0.46
> 结论：M2 只做到 `useSSL=true`（加密但不验服务端证书），DB 账号里 `mall_system` 还有
> `ALL PRIVILEGES ON mall_system_learn.*`。本轮把这两处补齐并做了正负向实测。

---

## 一、为什么必须做这两项

| 缺口 | 风险 | 本轮处理 |
|---|---|---|
| `useSSL=true` 但 `verifyServerCertificate=false`（Connector/J 默认） | 只加密不验身份，中间人可用自签证书冒充 MySQL，拿到全部账号口令与业务数据 | `verifyServerCertificate=true` + PKCS12 truststore（链校验） |
| `mall_system` 库级 `ALL PRIVILEGES` | 应用账号能 `DROP TABLE` / `CREATE` / `ALTER`，一旦被 SQL 注入或被盗号，破坏面是整个 system 库 | 收窄为 5 张表的 DML |
| `mall-job-server` 复用 `mall_server` 全业务库账号 | 跑批进程能力过大，与「进程边界靠能力缺失证明」的设计相悖 | 新建 `mall_job`，只给 3 张表、4 种权限 |
| 账号未强制 TLS | 即使应用侧开了校验，泄漏的口令仍可从明文连接登录 | 三个账号 `REQUIRE SSL` |

---

## 二、① 证书 truststore

### 2.1 证书从哪来

MySQL 8 安装时自动生成自签 CA 与服务端证书，位于受保护的数据目录。
本轮不直接读该目录，而是从 TLS 握手取同一条链：

```bash
openssl s_client -starttls mysql -connect 127.0.0.1:3306 -showcerts </dev/null
```

拿到 2 张证书：
- `CN=MySQL_Server_8.0.46_Auto_Generated_Server_Certificate`
- `CN=MySQL_Server_8.0.46_Auto_Generated_CA_Certificate`（自签，2026-07-14 ~ 2036-07-11）

取链上最后一张（CA）存为 `certs/mysql-server-ca.pem`，导入只含 `trustedCertEntry` 的
PKCS12 truststore `certs/mysql-truststore.p12`（**无私钥**，口令仅做完整性校验）。
可重复执行的脚本：`docs/deploy/generate-db-truststore.sh`。

### 2.2 四个 URL 统一参数

`mall-server` / `mall-job-server` / `mall-system-server`（system + shared 两个数据源）共 4 处：

```
...&useSSL=true&allowPublicKeyRetrieval=true
   &verifyServerCertificate=true
   &trustCertificateKeyStoreType=PKCS12
   &trustCertificateKeyStoreUrl=${MALL_DB_TRUSTSTORE_URL}
   &trustCertificateKeyStorePassword=${MALL_DB_TRUSTSTORE_PASSWORD}
```

两个变量**没有默认值**，缺失即启动失败（fail-fast），由 `.env.local` 注入；
`start-all.ps1` 本来就加载 `.env.local`，所以四服务自动拿到：

```
MALL_DB_TRUSTSTORE_PASSWORD=<24 位随机>
MALL_DB_TRUSTSTORE_URL=file:/D:/file_java/mall-pro-learn/certs/mysql-truststore.p12
```

选 JDBC 专属参数而不是全局 `-Djavax.net.ssl.trustStore`，是为了不污染同一 JVM 里
ES / Nacos 的 HTTP 客户端信任链。

### 2.3 正负向实测（独立 Java 探针 + Connector/J 26.10.0）

| 用例 | 结果 |
|---|---|
| 正确 truststore 连接 | `OK rows=3`，`Ssl_cipher=TLS_AES_256_GCM_SHA384`，`Ssl_version=TLSv1.3` |
| 换成无关自签 CA 的 truststore | `CertPathValidatorException: Path does not chain with any of the trust anchors`（连接被拒） |

负向失败证明链校验真的开启，不是「参数被接受但没生效」。

> 口径诚实说明：这里开的是**证书链校验**（防中间人冒充），不是 hostname 校验。
> MySQL 自动生成的服务端证书 CN 是 `MySQL_Server_...`，没有 `localhost` 的 SAN，
> 所以没有用 `sslMode=VERIFY_IDENTITY`；生产换正式 CA 证书时应一并开启主机名校验。

---

## 三、② 最小权限 DB 账号

### 3.1 授权矩阵（`docs/deploy/grant-least-privilege-learn.sh`，幂等）

| 账号 | 使用方 | 库/表 | 权限 |
|---|---|---|---|
| `mall_server` | mall-server 8089 | `mall_pro_learn`：goods_category / goods_spu / member_address / member_user / seckill_activity / trade_cart / trade_order / trade_order_item | SELECT, INSERT, UPDATE, DELETE |
| | | `mall_pro_learn`.sys_audit_log | SELECT, INSERT |
| | | `mall_pro_learn`.sys_tenant | SELECT |
| `mall_system` | system-server 8090 | `mall_system_learn` 5 张 sys_* 表 | SELECT, INSERT, UPDATE, DELETE |
| | | `mall_pro_learn` 7 张 sys_* 共享表 | SELECT, INSERT, UPDATE, DELETE |
| | | `mall_pro_learn`.sys_audit_log | SELECT, INSERT, DELETE |
| `mall_job` | job-server 8091 | `mall_pro_learn`.goods_spu | SELECT, UPDATE |
| | | `mall_pro_learn`.seckill_activity | SELECT |
| | | `mall_pro_learn`.trade_order | SELECT, INSERT |

三账号均 `REQUIRE SSL`（`mysql.user.ssl_type=ANY`），全局只剩 `USAGE ON *.*`。
`mall_job` 的权限是按 job-server 实际 Mapper 调用反推的：
`GoodsSpuMapper.deductStock`(UPDATE goods_spu) / `GoodsIndexService` 全量重建(SELECT goods_spu) /
`SeckillActivityMapper`(SELECT) / `TradeOrderMapper`(SELECT + INSERT)，
对账与补偿只读，所以**连 `UPDATE trade_order` 都不给**。

### 3.2 连带改动

- `docs/deploy/start-all.ps1`：job-server 的 `DbUser` 由 `mall_server` 改为 `mall_job`，
  `DbPassEnv` 改为 `MALL_DB_PASSWORD_JOB`；注释里的账号说明同步订正。
- `.env.local` 新增 `MALL_DB_PASSWORD_JOB`、`MALL_DB_TRUSTSTORE_PASSWORD`、`MALL_DB_TRUSTSTORE_URL`。
- `docs/deploy/.env.local.example`：补变量清单与生成命令。
- `docs/deploy/check-secrets.ps1`：必填键 8 → 11，新增「MySQL TLS truststore」段
  （校验 URL 指向的文件存在、能用口令打开且含 `trustedCertEntry`）。
- 两个 `SecretPreflight`（prod 自检）：新增 `checkTruststore`，prod 下缺 URL/口令弱值/文件不存在
  都终止启动，错误信息只列键名不打印口令；两个测试类同步扩展 `生产缺truststore时终止启动`。
- `docs/deploy/凭据轮转台账.md`：新增 #11 / #12 凭据与轮转记录。

- 本地模板 `docs/deploy/nacos-config/mall-job-server.yaml`（该目录 `*.yaml` 被 gitignore，不进仓库）：
  仍是 `<FROM_ENV_LOCAL>` 占位符，但注明该值现在对应 `MALL_DB_PASSWORD_JOB`
  （`start-all.ps1` 注入 `MALL_DB_USER=mall_job`，两者必须成对）。

### 3.3 踩坑：账号切换必须同步 Nacos 配置中心

第一次 `start-all.ps1` 重启后 `job/health` 报
`Access denied for user 'mall_job'@'localhost' (using password: YES)`：
`start-all.ps1` 确实注入了 `MALL_DB_PASSWORD_JOB`，但 Nacos 的 `mall-job-server.yaml`
里 `spring.datasource.password` 仍是 `mall_server` 的旧口令，**配置中心优先级高于环境变量**，
于是用旧口令连新账号。处理：用 Nacos 3 的 `POST /nacos/v3/admin/cs/config` 把该 dataId 的
datasource 口令改成 `MALL_DB_PASSWORD_JOB`（v1 `/nacos/v1/cs/configs` 在 3.2.4 已移除），
再单独重启 job-server。改完 md5 由 `44b2673…` 变为 `1c41186…`，健康检测通过。

> 结论：换 DB 账号时「建账号 + 改 .env.local + 改 start-all.ps1 + **改 Nacos dataId**」四步缺一不可，
> 台账 §2.3 已补这一步。

### 3.4 负向实测

| 用例 | 结果 |
|---|---|
| `mall_job` UPDATE trade_order | `ERROR 1142 UPDATE command denied` |
| `mall_job` CREATE TABLE | `ERROR 1142 CREATE command denied` |
| `mall_system` CREATE TABLE（system 库） | `ERROR 1142 CREATE command denied`（原来的 ALL PRIVILEGES 已消失） |
| `mall_job` 合法读 | goods_spu 3 / seckill_activity 1 / trade_order 21 |
| `mall_job --ssl-mode=DISABLED` 明文连接 | `ERROR 1045 Access denied`（REQUIRE SSL 生效） |

---

## 四、验证汇总

- 全量测试 **215/215**（gateway 6 + server 118 + system 86 + job 5，含 2 个新增 truststore 自检用例）
- `check-secrets.ps1`（11 键 + truststore）/ `health-check.ps1`（11 端口）/ `security-alert.ps1` 均退出 0
- 证书链正向连通 + 负向拒绝；账号越权 DDL/UPDATE 被拒 + 明文连接被拒
- 四 jar `clean package` 重打并重启：`job/health` UP；六类请求全 200；ES 搜索 `name=耳机` total=1；
  手机号脱敏 `138****0000`
- MySQL `performance_schema` 实测三账号连接池全部 `TLSv1.3 / TLS_AES_256_GCM_SHA384`
  （`mall_job` 1 + `mall_server` 10 + `mall_system` 20 条）

---

## 五、遗留（不假装做完）

1. **hostname 校验**：当前只做证书链校验；生产换正式 CA 证书后开 `sslMode=VERIFY_IDENTITY`。
2. **证书轮换**：MySQL 重新生成 `ca.pem` / `server-cert.pem` 后必须重跑
   `generate-db-truststore.sh`，否则连接池起不来（脚本末尾已提示）。
3. **来源 IP 限制**：三账号仍是 `'localhost'`，容器化后要换成应用网段并复核 host。
4. **运维工具链**：`backup.sh` 用 root，不受 `REQUIRE SSL` 影响；但若换成应用账号需复查
   `PROCESS` 权限（本体 M3 曾踩过 `mysqldump --no-tablespaces` 的坑）。
5. **非 root 容器 / 备份恢复演练 / 渗透自查实测**：见 `docs/M3-渗透自查与应急预案清单.md` §3。

---

## 六、相关文件

| 文件 | 作用 |
|---|---|
| `docs/deploy/generate-db-truststore.sh` | 从 MySQL 握手取 CA → 生成 PKCS12 truststore |
| `docs/deploy/grant-least-privilege-learn.sh` | learn 侧三账号最小权限授权（幂等） |
| `docs/deploy/check-secrets.ps1` | 凭据体检（11 键 + truststore 校验） |
| `docs/deploy/start-all.ps1` | 四服务启动与账号注入 |
| `docs/M3-渗透自查与应急预案清单.md` | 渗透自查与应急预案检查表（本轮只列清单） |
| `docs/上线前配置收敛与安全事件告警.md` | M2 配置收敛与告警规则 |
