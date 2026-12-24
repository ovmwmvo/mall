# OWASP 依赖漏洞正式基线（2026-12-22 初版，2026-12-23 Boot 4 收口）

> **当前状态见 §四**：§一～§三是 12-22 历史快照（170 条）；12-23 经局部覆盖与整套 Boot 4 升级后
> `mall-server` 已降至 **4 条**（全为 `logback-adapter` CPE 误报），OSV **0 条**。
>
> 工具：`org.owasp:dependency-check-maven:13.1.0`（NVD API 2.0，全量 451,457 条 CVE）
> 命令：`cd backend && mvn org.owasp:dependency-check-maven:13.1.0:check`
> 原始数据：`backend/<模块>/target/dependency-check-report.html` / `.json`（target 不入库）
> 快速补充基线：[`osv-baseline-report.md`](osv-baseline-report.md)（OSV.dev，当前 123 依赖 / 0 条命中）

## 一、各模块汇总

| 模块 | 扫描依赖 | 有漏洞依赖 | 漏洞总数 | CRITICAL | HIGH | MEDIUM | LOW |
|---|---:|---:|---:|---:|---:|---:|---:|
| `mall-api` | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| `mall-server` | 87 | 10 | 170 | 32 | 73 | 58 | 7 |
| `mall-system-server` | 87 | 10 | 170 | 32 | 73 | 58 | 7 |
| `mall-job-server` | 78 | 10 | 170 | 32 | 73 | 58 | 7 |
| `mall-gateway` | 79 | 12 | 148 | 22 | 66 | 55 | 5 |

`failBuildOnCVSS=7` 会命中这些高危漏洞并返回构建失败——**这是基线的预期行为**，不是扫描故障。
临时关闭失败阈值（`-DfailBuildOnCVSS=11` 不生效，因为 pom 里显式配置优先级更高；
本次临时把 pom 改成 11 跑完全模块、跑完立即恢复为 7）后 `BUILD SUCCESS`，所有模块报告齐全。

## 二、有漏洞的依赖（去重，按漏洞数排序）

| 依赖 | 版本 | 漏洞数 | C/H/M/L | 备注 |
|---|---|---:|---|---|
| `io.netty:netty-transport` | 4.1.128.Final | 58 | 7/33/17/1 | 网关与业务进程共用 |
| `org.springframework:spring-core` | 6.2.12 | 38 | 7/11/17/3 | Boot 3.5.7 对应 Spring 6.2.12 |
| `org.apache.tomcat.embed:tomcat-embed-core` | 10.1.48 | 35 | 12/14/7/2 | 含多条 9.8/9.1 高危 |
| `org.springframework.security:spring-security-core` | 6.5.6 | 14 | 2/4/7/1 | 网关侧为 `spring-security-crypto` |
| `org.springframework.boot:spring-boot` | 3.5.7 | 10 | 2/5/3/0 | Boot 3.5.x 已停止免费支持 |
| `com.fasterxml.jackson.core:jackson-databind` | 2.19.2 | 4 | 0/2/2/0 | DoS / 注解绕过类 |
| `com.alibaba.nacos:logback-adapter` | 1.1.4 | 4 | 1/2/1/0 | 含 CVE-2021-29441(9.8) |
| `org.apache.logging.log4j:log4j-api` | 2.24.3 | 3 | 0/0/3/0 | 仅 API，无 log4j-core |
| `org.apache.httpcomponents.core5:httpcore5` | 5.3.6 | 2 | 0/2/0/0 | — |
| `org.apache.httpcomponents.client5:httpclient5` | 5.5.1 | 2 | 1/0/1/0 | 含 CVE-2026-71290(9.1) |
| `org.springframework.cloud:spring-cloud-gateway-server` | 4.3.0 | 2 | 0/2/0/0 | 仅 gateway 模块 |
| `io.projectreactor.netty:reactor-netty-core` | 1.2.11 | 1 | 0/0/1/0 | 仅 gateway 模块 |

## 三、怎么读这份基线

- **这是"当前状态快照"，不是"已清零"**：Boot 3.5.7 / Spring 6.2.12 / Tomcat 10.1.48 都是 2026 年
  被广泛披露 CVE 的版本，单独升 Boot 小版本无法解决；
- **CVE 数量不等于可利用风险**：多数是 DoS、反序列化、注解绕过，且需要特定触发条件；
  教学/本地环境风险可接受，**生产部署前必须逐条评估并升级**；
- **OSV 与 OWASP 结论方向一致**：OSV 命中 21 个依赖 / 84 条，OWASP 命中约 12 个依赖 / 170 条
  （含 CRITICAL 32），差异来自数据源与 CPE 匹配口径；
- **误报可能性**：`logback-adapter` 被匹配到 `alibaba:nacos` 的 CPE、部分 CVE 的 CPE 映射偏宽，
  需在报告 HTML 里逐条确认 applicability。

## 三·补、2026-12-23 局部版本覆盖前后对比

不动 Boot 3.5.7 / Cloud 2025.0.0 / Alibaba 2025.0.0.0 大版本，只在父 pom 的
`dependencyManagement` 最前面仲裁高危独立传递依赖（同分支最新安全版本、不跨大版本）：

| 依赖 | 覆盖前 | 覆盖后 | 覆盖前 OSV 命中 |
|---|---|---|---:|
| `io.netty` 全家桶（BOM） | 4.1.128.Final | **4.1.142.Final** | 7 |
| `tomcat-embed-core/el/websocket` | 10.1.48 | **10.1.63** | 20 |
| `jackson` 全家桶（BOM） | 2.19.2 | **2.23.1** | 16 |
| `logback-core/classic` | 1.5.20 | **1.5.38** | 3 |
| `micrometer-core` | 1.15.5 | **1.15.12** | 2 |
| `httpclient5` / `httpcore5(-h2)` | 5.5.1 / 5.3.6 | **5.7 / 5.5.1** | 4 |
| `log4j-api` / `log4j-to-slf4j` | 2.24.3 | **2.26.1** | 1 |

**覆盖 BOM 必须写在 `dependencyManagement` 最前面**（先声明者优先），否则会被
Cloud BOM 的旧仲裁盖掉。框架本体（spring-core / spring-security / spring-boot）不覆盖：
与 Boot 3.5.7 强绑定，单独升会破坏兼容。

| 指标 | 覆盖前（12-22） | 覆盖后（12-23） | 变化 |
|---|---:|---:|---:|
| OSV 命中漏洞 | 84 | **34** | -50（-59.5%） |
| OSV 涉及依赖 | 21 | **11** | -10 |
| OWASP `mall-server` 漏洞总数 | 170 | **66** | -104（-61.2%） |
| OWASP CRITICAL / HIGH | 32 / 73 | **12 / 22** | -20 / -51 |
| OWASP 有漏洞依赖 | 10 | **4** | -6 |

覆盖后剩余 4 项全是框架本体：`spring-core` 6.2.12（38）、`spring-security-core` 6.5.6（14）、
`spring-boot` 3.5.7（10）、`logback-adapter` 1.1.4（4，Nacos 适配包的 CPE 误报）。
**这就是局部覆盖的天花板**：要继续消解只能走整套 Boot 4 升级（见下节）。

验证：171/171 测试通过、四 jar 全量重打包、核心链路冒烟 200、`dependency:tree` 确认八项版本精确命中。

## 四、Boot 4 整套升级后的最终基线（2026-12-23）

按正确矩阵 **Boot 4.0.11 + Cloud 2025.1.6 + Alibaba 2025.1.0.0 + MyBatis-Plus 3.5.19**
完成整套升级（过程与 8 项适配见 `docs/SpringBoot升级与依赖扫描.md` §六），
并仅保留 HttpComponents `5.7 / 5.5.1` 这一组局部覆盖。三轮对比：

| 指标 | 原始（12-22） | 局部覆盖后（12-23 上午） | Boot 4 整套升级后 |
|---|---:|---:|---:|
| OSV 命中漏洞 | 84 | 34 | **0** |
| OSV 涉及依赖 | 21 | 11 | **0** |
| OWASP `mall-server` 总数 | 170 | 66 | **4** |
| OWASP CRITICAL / HIGH | 32 / 73 | 12 / 22 | **1 / 2** |
| OWASP 有漏洞依赖 | 10 | 4 | **1** |

剩余 4 条全部落在 `logback-adapter-1.1.4.jar`（Nacos 适配包的 CPE 误报，非真实漏洞，
12-23 上午已确认）。**框架本体 CVE 已全部清零**——局部覆盖的天花板正是框架本体，
整套 Boot 4 升级一次性消解了 spring-core 6.2.12 / spring-security 6.5.6 / spring-boot 3.5.7 /
tomcat 10.1.48 / netty 4.1.128 的全部告警。

验证：171/171 测试通过、四 jar 统一 Boot 4.0.11、核心链路与 HttpOnly Cookie 续期 200、
`health-check.ps1` 退出码 0。

### 后续（运维侧）

1. **已落地（2026-12-23）**：`.github/workflows/security-scan.yml` 把 `failBuildOnCVSS=7`、
   OSV 0 命中、`npm audit` 做成 CI 闸门，配 `NVD_API_KEY` 并缓存 NVD 数据目录；
   同时 `backend/owasp-suppressions.xml` 已精确抑制 `logback-adapter` 的 4 条 CPE 误报，
   全 5 模块 `mvn org.owasp:dependency-check-maven:13.1.0:check` 实测 `BUILD SUCCESS`（active=0）。
   配置与范围见 `docs/SpringBoot升级与依赖扫描.md` §七；
   **2026-12-24 门禁收敛**：曾因仓库未配置 `secrets.NVD_API_KEY` 短暂改为非阻断（commit `2b1cdd5`），
   现已采纳 PR #1 恢复全四项阻断：未配 key 时 OWASP 步 `::error::` fail-fast（避免无 key 限流
   拖满 25 分钟且失败跳过 Post Cache 写回）。配好并激活 key 后（#15 曾因未点邮件激活链接报
   `Invalid API Key`，#16 首拉全库撞上 20 分钟超时）：根因是 `backend/pom.xml` 把
   `<nvdApiDelay>6000</nvdApiDelay>` 写死，命令行 `-DnvdApiDelay=3500` 未生效；改为
   `${nvdApiDelay}`（默认 6000）后 CI 用 `-DnvdApiDelay=750`（有 key 50 次/30 秒留余量）
   并将 OWASP 步超时放宽到 30 分钟（job 45 分钟，留 15 分钟给 Post Cache 写回）。
   #17 中全库拉取已用 5m09s 成功且报告生成，但 `mall-server` 解析 `com.mallpro:mall-api:0.0.1`
   时去 Maven Central 报 `Could not find artifact`——单独执行插件 goal 不经过 `package` 生命周期，
   reactor 不会产出内部模块 jar；故在 OWASP 步前补 `mvn -B -q -DskipTests -pl mall-api -am install`。
   #18 四项中 OWASP 与 OSV 首次在线全绿；npm audit 命中两端 `axios@1.21.1` 的
   `GHSA-26pv-57r2-4g6r` / `CVE-2026-144616`（Moderate 6.0，修复版本 1.22.0），
   两端升级到 `axios@^1.23.0` 后本地 `npm audit --omit=dev` 均 0 漏洞。
   同日 OSV 命中 `jjwt-impl 0.12.5` 的 `GHSA-j78m-9g88-c867`
   （`CVE-2026-142242`，JWE 无界解压 OOM），因项目只走 JWS 路径不可达且 OSV 无修复版本，
   在 `owasp-suppressions.xml` 与 `osv-baseline.py` 做「精确 artifact + 精确 CVE」抑制，
   抑制明细见 `osv-baseline-report.md`。本地离线 NVD 快照（12-23 14:47）早于该 CVE 的
   review 时间（12-23 21:45），因此离线复跑显示该抑制规则 `zero matches` 属预期，
   须配 `NVD_API_KEY` 后在线复核命中抑制；
2. Jackson 2 兼容模块（`spring-boot-jackson2`）是 Boot 4 官方过渡方案，
   长期可迁到 Jackson 3 (`tools.jackson.JsonMapper`) 后移除该模块与 `preferred-json-mapper` 配置。

## 五、ES 搜索改造后的闸门状态（2026-12-23）

引入 `spring-boot-starter-elasticsearch`（客户端 9.2.9）后重扫，`mall-server` 出现 37 个
`CVE-2026-*` 告警，4 个 CVSS≥7（8.8 / 7.2 / 7.1 / 7.1）直接把 `failBuildOnCVSS=7` 闸门打红。

原因不是客户端真有漏洞，而是 **NVD 的 CPE 误报**：客户端 jar 被映射成服务端产品
`cpe:2.3:a:elastic:elasticsearch:9.2.9`，这 37 个 CVE 描述的都是 ES 服务端认证/HTTP/集群
问题，修复方式是升级 ES 服务端而非客户端库。实测该 CPE 还会在客户端族内部漂移——
抑制 `elasticsearch-java` 后同一组 CVE 又落到 `elasticsearch-rest5-client`，
因此 `owasp-suppressions.xml` 采用「artifact 名含 elasticsearch + 37 个具体 CVE」双重约束
覆盖整族（与 `logback-adapter` 的精确抑制同一口径），不掩盖未来出现的新 CVE。

| 状态 | 结果 |
|---|---|
| `mvn org.owasp:dependency-check-maven:13.1.0:check` | 全 5 模块 `BUILD SUCCESS` |
| OSV 快速基线 | 134 个运行时依赖 / **0 命中** |
| 残余告警 | `opentelemetry-api:1.69.1` 的 `CVE-2026-54285`（5.3 MEDIUM），mall-server 与 mall-job-server 各 1 条；OSV 未收录，低于 7.0 阈值，保留可见并持续跟踪 |

`opentelemetry-api` 升到 1.69.1 是为了消掉 OSV 的两条 GHSA（1.55.0 命中），
来源是 ES 客户端传递依赖，父 pom 用 `opentelemetry-bom 1.69.1` 最先声明完成仲裁。
