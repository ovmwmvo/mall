# Spring Boot 升级与依赖扫描（2026-12-22）

## 一、升级结果

| 组件 | 升级前 | 升级后 |
|---|---|---|
| Spring Boot | 3.2.5 | **3.5.7** |
| Spring Cloud | 2023.0.1 | **2025.0.0** |
| Spring Cloud Alibaba | 2023.0.1.0 | **2025.0.0.0** |
| Nacos Client | 2.3.2 | 随 Alibaba BOM 升级（3.x） |
| Java / MyBatis-Plus / JJWT | 21 / 3.5.7 / 0.12.5 | 不变 |

改动集中在 `backend/pom.xml` 的 parent 版本与两个 BOM 属性；`parent` 统一管理其它依赖版本，子模块无需逐个改。

## 二、版本矩阵踩坑：Boot 4 走不通，别硬升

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
