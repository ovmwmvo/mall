# Spring Boot 升级与依赖扫描（2026-12-22 初版，2026-12-23 Boot 4 升级收口）

> **最新状态（2026-12-23）**：§二记录的是 12-22 用**错误矩阵**试 Boot 4 失败的历史，
> 当时暂退到 3.5.7。12-23 已用正确矩阵完成整套 Boot 4 升级并全量验证通过，
> 当前版本与踩坑清单见 **§六**，漏洞收益见 `docs/deploy/owasp-baseline-report.md` §四。

## 一、升级结果

| 组件 | 升级前 | 升级后 |
|---|---|---|
| Spring Boot | 3.2.5 | **3.5.7** |
| Spring Cloud | 2023.0.1 | **2025.0.0** |
| Spring Cloud Alibaba | 2023.0.1.0 | **2025.0.0.0** |
| Nacos Client | 2.3.2 | 随 Alibaba BOM 升级（3.x） |
| Java / MyBatis-Plus / JJWT | 21 / 3.5.7 / 0.12.5 | 不变 |

改动集中在 `backend/pom.xml` 的 parent 版本与两个 BOM 属性；`parent` 统一管理其它依赖版本，子模块无需逐个改。

## 二、版本矩阵踩坑：错误矩阵下 Boot 4 走不通（12-22 历史记录，12-23 已解决见 §六）

一开始直接试 **Boot 4.0.5 + Cloud 2025.0.0 + Alibaba 2025.0.0.0**，编译期要改两处：

- `@AutoConfigureMockMvc` 从 `org.springframework.boot.test.autoconfigure.web.servlet` 移到
  `org.springframework.boot.webmvc.test.autoconfigure`，且 `spring-boot-starter-test` 不再传递它，
  要另外加 `spring-boot-starter-webmvc-test`；
- `ServerHttpResponse.getRawStatusCode()` 被移除，改 `getStatusCode().value()`。

编译过了，但**全量测试启动 Spring 上下文时全挂**，根因：

```
java.lang.NoSuchMethodError:
  'org.springframework.boot.ConfigurableBootstrapContext
   org.springframework.boot.context.config.ConfigDataLocationResolverContext.getBootstrapContext()'
  at com.alibaba.cloud.nacos.configdata.NacosConfigDataLocationResolver.getBindHandler(...)
```

即 **Alibaba 2025.0.0.0 的 Nacos ConfigData 实现仍依赖 Boot 3.x 的 API**，Boot 4 把该方法删了。
正确矩阵是 **Boot 3.5.x + Cloud 2025.0.x + Alibaba 2025.0.0.0**（Alibaba 2025.0.0.0 的 parent 是
`spring-cloud-dependencies-parent 4.3.0`，对应 Cloud 2025.0.x）。若要上 Boot 4，需整套换到
Cloud 2025.1.x + Alibaba 2025.1.0.0 并重新做兼容性回归，本轮不做（超出教学项目收益）。

**保留的向前兼容改动**（Boot 3.5 下也合法）：`@SpyBean` → `@MockitoSpyBean`（Spring Test 6.2 官方替代）、
`getRawStatusCode()` → `getStatusCode().value()`。

## 三、依赖扫描

后端父 pom 加 OWASP Dependency-Check 插件（不绑定生命周期，按需手动跑）：

```bash
cd backend
mvn org.owasp:dependency-check-maven:13.1.0:check
```

配置 `failBuildOnCVSS=7`（高危及以上直接失败）、`skipTestScope=true`、报告 HTML + JSON 落在各模块 `target/`。
首次运行会拉 NVD 漏洞库（几百 MB），CI 里应缓存 `~/.m2/repository/org/owasp`。

**诊断与调参（2026-12-22 续）**：首次扫描失败根因是 `NvdApiException: NVD Returned Status Code: 521`
（Cloudflare 源站临时故障），不是本地网络；NVD JSON API 直接探测小/大请求都返回 200。
插件已调成：
- `dataDirectory` 固定到 `~/.m2/repository/org/owasp/dependency-check-data`，`nvdValidForHours=168`（缓存 7 天，CI 缓存这个目录即可）；
- `nvdApiKeyEnvironmentVariable=NVD_API_KEY`（有 key 才不会被 6s/请求限流拖死）；
- `nvdApiDelay=6000`、`nvdApiResultsPerPage=2000`（API 上限，减少请求数）；
- `connectionTimeout/readTimeout/nvdMaxRetryCount` 放大。

**OSV 快速基线（补充，已出报告）**：`docs/deploy/osv-baseline.py` 从打包好的
`mall-server` / `mall-system-server` fat jar 的 `BOOT-INF/lib/` 提取**真实运行时依赖**
（比本地仓库全量扫描准确得多），调用 OSV.dev API 批量查询。
本次扫描 **106 个运行时依赖，命中 84 条漏洞、涉及 21 个依赖**（如 jackson 2.19.2、logback-core 1.5.20
等新披露的 CVE，多数是 DoS/反序列化类），报告见 `docs/deploy/osv-baseline-report.md`。
**不要把它读成"已清零"**——基线的作用是记录当前状态、后续升级时逐条消化。

一键脚本：`docs/deploy/dependency-scan.ps1`（`-OsvOnly` 只跑快速基线，`-OwaspOnly` 只跑正式）。
CI 建议先设 `NVD_API_KEY` 环境变量，再缓存 `~/.m2/repository/org/owasp/dependency-check-data`。

前端两端基线：

```bash
cd frontend-admin && npm audit --omit=dev   # found 0 vulnerabilities
cd frontend-mall  && npm audit --omit=dev   # found 0 vulnerabilities
```

## 四、验证

- `run-tests.ps1` 三模块全绿：**161 例 0 失败 0 错误**（mall-server 98 / mall-system-server 61 / mall-job-server 2）；
- 两端 `npm run build` 通过；
- 停旧 jar → 重新 `package` → `start-all.ps1` 起四个服务（`.env.local` 的开发豁免让 fail-fast 跳过）；
- `health-check.ps1` 退出码 0，10 端口 + 5 探活全 OK；
- 经网关 48080 冒烟：`login 200`（`mustChangePassword=false`，开关仍关）、`whoami 200`、
  `goods:list 200`、`order:list 200`、`refresh 200`、**旧 refresh 复用 401**——Nacos 配置读取、
  Redis 会话、JWT 双 token、网关路由在升级后均正常。
- 前端 `npm audit --omit=dev` 两端 0 漏洞；OSV 快速基线已产出（106 依赖 / 84 条命中，见 `docs/deploy/osv-baseline-report.md`）；
- **OWASP 正式基线已全模块落地**：`mall-server` / `mall-system-server` / `mall-job-server` 各 170 条漏洞
  （CRITICAL 32 / HIGH 73 / MEDIUM 58 / LOW 7），`mall-gateway` 148 条（CRITICAL 22 / HIGH 66）；
  完整数据与后续消化路径见 `docs/deploy/owasp-baseline-report.md`。

## 五、已知边界

- Boot 3.5.x 本身按公开资料在 2026-11 停止免费支持，本轮只是从明显过旧的 3.2.5 升到该分支最后一版；
  真正上 Boot 4 需 Cloud 2025.1.x + Alibaba 2025.1.0.0 整套再升，另行安排。
- OWASP 扫描依赖 NVD 在线数据；本机首次遇到 521（Cloudflare 源站临时故障），调参后重跑成功；
  CI 必须配 NVD API key 并缓存漏洞库目录，否则首次拉取会非常久（本次无 key 拉 45 万条用了约 26 分钟）。
- `failBuildOnCVSS=7` 命中大量 CRITICAL/HIGH 会导致构建失败（预期行为）；本次为生成全模块报告，
  临时把 pom 改成 11 跑完再恢复 7，命令行 `-DfailBuildOnCVSS=11` 因 pom 显式配置优先级更高而不生效。
- OSV 基线的 CVSS 字段是原始向量（如 `CVSS:3.1/AV:N/...`），未换算成数字分数；
  本地仓库未映射的 jar（如 spring-boot-jarmode-tools）会跳过。
- 升级后未改业务代码语义；`@MockitoSpyBean` 与 `getStatusCode().value()` 是 API 迁移，非功能变更。

## 六、2026-12-23：Boot 4 整套升级（P1→P4 收口）

### 6.1 最终版本矩阵（三者同步换，不能只升 Boot）

| 组件 | 12-22 | 12-23 |
|---|---|---|
| Spring Boot | 3.5.7 | **4.0.11** |
| Spring Cloud | 2025.0.0 | **2025.1.6**（其 BOM 明确锁 `spring-boot.version=4.0.11`） |
| Spring Cloud Alibaba | 2025.0.0.0 | **2025.1.0.0**（parent `spring-cloud-dependencies-parent 5.0.0`） |
| MyBatis-Plus | 3.5.7 (`mybatis-plus-boot-starter`) | **3.5.19** (`mybatis-plus-spring-boot4-starter` + `mybatis-plus-jsqlparser`) |
| mybatis-spring | 3.0.5（父 pom 仲裁） | **4.1.0**（由 MP starter 传递，不再仲裁） |
| Java / JJWT | 21 / 0.12.5 | 不变 |

§二那次失败的根因是矩阵错配（Boot 4.0.5 + Cloud 2025.0.0 + Alibaba 2025.0.0.0），
不是 Boot 4 本身不能用。按上表同步换后，Nacos ConfigData 的 `NoSuchMethodError` 直接消失。

### 6.2 逐项适配清单（P2 / P3 实际改动）

| # | 症状 | 修复 |
|---|---|---|
| 1 | `spring-cloud-starter-gateway` 无版本仲裁 | Gateway 5 改名为 `spring-cloud-starter-gateway-server-webflux`（本项目 WebFlux 栈） |
| 2 | `PaginationInnerInterceptor` 找不到 | MP 3.5.19 拆出 `mybatis-plus-jsqlparser`，两个用到分页的模块显式加依赖 |
| 3 | 19 个测试类 `AutoConfigureMockMvc` 找不到 | 批量迁到 `org.springframework.boot.webmvc.test.autoconfigure`，加 `spring-boot-starter-webmvc-test` |
| 4 | `NoSuchBeanDefinitionException: com.fasterxml.jackson.databind.ObjectMapper` | Boot 4 默认 Jackson 3 (`tools.jackson.JsonMapper`)；按官方迁移指南加 `spring-boot-jackson2`，并在 yml 配 `spring.http.converters.preferred-json-mapper=jackson2` |
| 5 | `EntityScan` / `DataSourceProperties` / `MybatisSqlSessionFactoryBean` 找不到 | Boot 4 自动配置拆包 → `org.springframework.boot.persistence.autoconfigure.EntityScan`、`org.springframework.boot.jdbc.autoconfigure.DataSourceProperties`、`com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean` |
| 6 | **所有 `/app/**` 返回 404，但不报错** | Gateway 5 配置前缀整体改为 `spring.cloud.gateway.server.webflux.*`（`routes` 与 `actuator.verbose.enabled`）。层级写错不报启动错，路由静默失效 |
| 7 | 局部版本覆盖与 Boot 4 自带版本冲突 | 撤除 12-23 为 Boot 3.5.7 加的 netty/tomcat/jackson/logback/micrometer/log4j 覆盖（Boot 4 自带更高：netty 4.2.22、tomcat 11.0.30 等）；**仅保留 HttpComponents** `5.7 / 5.5.1`，因 Boot 4.0.11 自带的 5.5.2 / 5.3.6 仍命中 4 条 OSV |
| 8 | `SeckillOrderConsumerTest` 在全量测试中偶发失败 | 多个 `@SpringBootTest` 上下文共用同一 Stream/消费组互相抢消息；给该测试加独立 `mall.seckill.mq.stream-key` / `consumer-group` 并在 finally 清理测试 stream |

### 6.3 验证与收益（P4）

- **171/171 测试通过**（server 103 + system 66 + job 2），两端 `npm run build` 通过
- 四 jar 全量 `clean package`，MANIFEST 全部 `Spring-Boot-Version: 4.0.11`
- 10 端口全监听、`health-check.ps1` 退出码 0、Nacos 四实例 `healthy=1/1`、
  六类请求 code 200、HttpOnly Cookie 续期 200、`/job/health` 依赖 ok
- **OSV 命中：34 → 0 条**；**OWASP `mall-server`：66 → 4 条**（CRITICAL 12→1、HIGH 22→2），
  剩余 4 条全在 `logback-adapter-1.1.4.jar`（Nacos 适配包的 CPE 误报，非真实漏洞）

### 6.4 已知边界

- Jackson 2 兼容模块是官方过渡方案，长期应迁到 Jackson 3 (`tools.jackson.JsonMapper`)；
- Gateway 5 下 `/actuator/gateway/routes` 在当前 `management` 暴露配置中未注册（只暴露 health/info），
  不影响路由功能，与 12-16 文档记录一致；
- 后续若迁 Boot 4.1/4.2，需同步核对 Cloud 2026.0.x 与 Alibaba 对应版本，勿单独升某一项。

## 七、CI 依赖漏洞闸门（2026-12-23）

`.github/workflows/security-scan.yml` 在 push main / PR / 手动触发时执行四道闸门，任一失败即阻断：

| 闸门 | 命令 | 通过条件 |
|---|---|---|
| OWASP 正式基线 | `mvn -B org.owasp:dependency-check-maven:13.1.0:check` | pom 的 `failBuildOnCVSS=7` + `owasp-suppressions.xml` 抑制误报，全 5 模块 active=0，exit=0 |
| OSV 快速基线 | `python docs/deploy/osv-baseline.py` | 报告含 `OSV 命中漏洞：**0**`，否则 `exit 1` |
| 前端审计 | `npm ci --omit=dev && npm audit --omit=dev`（两端） | 0 vulnerabilities |
| 报告留档 | `actions/upload-artifact@v4` | 每次上传 HTML/JSON 报告与 OSV 报告 |

**仓库配置**：在 GitHub 仓库 Settings → Secrets and variables → Actions 新增 `NVD_API_KEY`
（免费申请见 NVD API 文档）。配了走高速通道；没配也能跑，但 NVD 无 key 限流 6s/请求，
首次拉全量库会非常慢。NVD 数据目录 `~/.m2/repository/org/owasp/dependency-check-data`
用 `actions/cache@v4` 缓存（以 `run_id` 为新 key、上次 key 为 restore-keys，保证每次写回更新快照）。

**范围说明**：CI 不跑后端集成测试（171 个测试依赖本机 Redis/Nacos/MySQL），
集成测试与业务链路验收仍按 `docs/deploy/STARTUP.md` 在本地执行。

**误报抑制**：`backend/owasp-suppressions.xml` 仅针对 `com.alibaba.nacos:logback-adapter`
的 4 条 Nacos 服务端 CVE（CPE 厂商前缀误匹配），精确到 artifactId + CVE 编号，不影响其它依赖。
若将来 Nacos 适配包出现真实漏洞，需重新评估并移除对应条目。
