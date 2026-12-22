# OWASP 依赖漏洞正式基线（2026-12-22）

> 工具：`org.owasp:dependency-check-maven:13.1.0`（NVD API 2.0，全量 451,457 条 CVE）
> 命令：`cd backend && mvn org.owasp:dependency-check-maven:13.1.0:check`
> 原始数据：`backend/<模块>/target/dependency-check-report.html` / `.json`（target 不入库）
> 快速补充基线：[`osv-baseline-report.md`](osv-baseline-report.md)（OSV.dev，106 依赖 / 84 条命中）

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

## 四、后续（真正的"消化"路径）

1. 整套升级到 **Boot 4.x + Cloud 2025.1.x + Alibaba 2025.1.0.0**（本轮踩坑记录见
   `docs/SpringBoot升级与依赖扫描.md` §二），这是一次性消解 spring-core / tomcat / netty / boot
   大部分 CVE 的唯一路径；
2. 升级后重跑本基线，对比 CRITICAL/HIGH 数量是否下降；
3. CI 里固定跑 `powershell -File docs/deploy/dependency-scan.ps1`，设 `NVD_API_KEY` 并缓存
   `~/.m2/repository/org/owasp/dependency-check-data`，把 `failBuildOnCVSS=7` 作为发布闸门。
