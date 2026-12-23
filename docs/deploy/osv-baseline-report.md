# 依赖漏洞基线 · OSV 快速扫描（2026-12-23）

> 数据源：[OSV.dev](https://osv.dev/)（Google 维护的开源漏洞库，覆盖 Maven/NPM 等生态）。
> 本基线是 OWASP Dependency-Check 首次拉 NVD 全量数据太慢时的**快速补充**；
> 正式基线以 `mvn org.owasp:dependency-check-maven:check` 的 HTML/JSON 报告为准。

## 汇总

- 运行时依赖（去重）：**101** 个
- OSV 命中漏洞：**34** 条
- 涉及依赖：**11** 个

## 明细

| 依赖 | 版本 | 漏洞 ID | CVSS | 摘要 |
|---|---|---|---|---|
| org.springframework.boot:spring-boot | 3.5.7 | GHSA-wwpq-f5c3-7hvx | CVSS:3.1/AV:L/AC:H/PR:L/UI:N/S:U/C:H/I:H/A:H | Spring Boot accepts predictable temp directory without ownership verification |
| org.springframework.boot:spring-boot-autoconfigure | 3.5.7 | GHSA-ggg2-9786-hwc8 | - |  |
| org.springframework.boot:spring-boot-autoconfigure | 3.5.7 | GHSA-qrf8-rpgm-gx6r | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:H/A:N | Spring Boot request matchers may allow authorization bypass through trailing-slash path normalization |
| org.springframework.cloud:spring-cloud-context | 4.3.0 | GHSA-9w5v-hq8q-c6h7 | CVSS:3.1/AV:N/AC:L/PR:H/UI:N/S:C/C:N/I:H/A:L | Spring Cloud Commons writable /actuator/env endpoint lacks a property-key allow list |
| org.springframework.data:spring-data-commons | 3.5.5 | GHSA-5m4m-73w9-8433 | CVSS:3.1/AV:N/AC:H/PR:N/UI:N/S:U/C:N/I:N/A:H | Spring Data Commons: Denial of Service via excessive memory allocation in projection binding |
| org.springframework.data:spring-data-commons | 3.5.5 | GHSA-5vpf-xvv7-c8vh | CVSS:3.1/AV:N/AC:H/PR:N/UI:N/S:U/C:N/I:N/A:H | Spring Data Commons: StackOverflowException when parsing Sort parameters (DoS) |
| org.springframework.data:spring-data-commons | 3.5.5 | GHSA-88fw-v6x4-3f58 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:H | Spring Data: Unbounded property-path cache keyed by externally-supplied path string |
| org.springframework.data:spring-data-commons | 3.5.5 | GHSA-9fw2-h3hf-293r | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:H | Spring Data Commons: Heap exhaustion from unbounded property-lookup cache retaining crafted string keys |
| org.springframework.data:spring-data-keyvalue | 3.5.5 | GHSA-xg2j-3hj6-pc24 | CVSS:3.1/AV:N/AC:H/PR:L/UI:N/S:U/C:H/I:L/A:L | Spring Data KeyValue: Remote code execution via SpEL Injection in Sort-based repository queries |
| org.springframework.security:spring-security-core | 6.5.6 | GHSA-vxf7-qj7q-83fh | CVSS:3.1/AV:N/AC:H/PR:N/UI:N/S:U/C:L/I:N/A:N | Spring Security Vulnerable to User Attribute Enumeration when Using DaoAuthenticationProvider |
| org.springframework.security:spring-security-core | 6.5.6 | GHSA-x2wq-9x2f-fhj7 | CVSS:3.1/AV:N/AC:H/PR:N/UI:N/S:U/C:L/I:L/A:N | Spring Security Core has a TOCTOU race condition when One-Time Token login with JdbcOneTimeTokenService is configured |
| org.springframework.security:spring-security-web | 6.5.6 | GHSA-293q-567p-wmwq | CVSS:3.1/AV:N/AC:H/PR:L/UI:N/S:U/C:H/I:H/A:N | Spring Security Vulnerable to Unauthorized User Impersonation when Using X.509 Client Certificates |
| org.springframework.security:spring-security-web | 6.5.6 | GHSA-mf92-479x-3373 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:H/A:N | Spring Security HTTP Headers Are not Written Under Some Conditions |
| org.springframework.security:spring-security-web | 6.5.6 | GHSA-x2r2-rvhq-2mqv | CVSS:3.1/AV:N/AC:L/PR:N/UI:R/S:C/C:L/I:L/A:N | Spring Security: Open Redirect via Unvalidated Post-Login Redirect URL Stored in CookieRequestCache |
| org.springframework:spring-core | 6.2.12 | GHSA-659m-px2c-25wj | CVSS:3.1/AV:N/AC:H/PR:N/UI:N/S:U/C:N/I:N/A:L | Spring Framework Denial of Service via AntPathMatcher |
| org.springframework:spring-expression | 6.2.12 | GHSA-9f52-rjqv-25qv | CVSS:3.1/AV:N/AC:H/PR:N/UI:N/S:U/C:N/I:N/A:L | Spring Framework Arbitrary Method Invocation in SpEL Expressions |
| org.springframework:spring-expression | 6.2.12 | GHSA-r5w3-xv2f-j59q | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:H | Spring Framework Algorithmic Denial of Service via SpEL Expressions |
| org.springframework:spring-expression | 6.2.12 | GHSA-wxpp-56q6-5pcg | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:L | Spring Framework Denial of Service via Unbounded Cache in SpEL |
| org.springframework:spring-web | 6.2.12 | GHSA-53cv-4frm-9p27 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:N/A:N | Spring Framework Jetty reactive adapter drops the SameSite response-cookie attribute |
| org.springframework:spring-web | 6.2.12 | GHSA-549f-4rpc-3rw9 | CVSS:3.1/AV:N/AC:L/PR:N/UI:R/S:C/C:L/I:L/A:N | Spring Framework Cross-site Scripting via EscapedErrors |
| org.springframework:spring-web | 6.2.12 | GHSA-7m2p-62gw-p8qq | CVSS:3.1/AV:N/AC:H/PR:N/UI:R/S:U/C:L/I:L/A:N | Spring Framework Server-Side Request Forgery via UriComponentsBuilder |
| org.springframework:spring-webmvc | 6.2.12 | GHSA-3chg-m5w7-qfv5 | CVSS:3.1/AV:N/AC:L/PR:N/UI:R/S:U/C:H/I:L/A:N | Spring Framework Cross-site Scripting via JavaScriptUtils |
| org.springframework:spring-webmvc | 6.2.12 | GHSA-4773-3jfm-qmx3 | CVSS:3.1/AV:N/AC:H/PR:N/UI:N/S:U/C:H/I:N/A:N | Spring Framework Improper Path Limitation with Script View Templates |
| org.springframework:spring-webmvc | 6.2.12 | GHSA-6hcq-hmm3-jj3c | CVSS:3.1/AV:N/AC:H/PR:L/UI:R/S:U/C:N/I:L/A:N | Spring MVC and WebFlux has Server Sent Event stream corruption |
| org.springframework:spring-webmvc | 6.2.12 | GHSA-6p4f-wcwh-5vvm | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:L | Spring MVC and WebFlux applications are vulnerable to Denial of Service attacks when resolving static resources |
| org.springframework:spring-webmvc | 6.2.12 | GHSA-72pg-x5f8-j25j | CVSS:3.1/AV:N/AC:H/PR:N/UI:N/S:U/C:H/I:N/A:N | Spring Framework Path Traversal via Versioned Static Resources in Spring MVC and WebFlux |
| org.springframework:spring-webmvc | 6.2.12 | GHSA-957g-f97v-vppc | CVSS:3.1/AV:N/AC:H/PR:N/UI:R/S:U/C:H/I:L/A:N | Spring Framework Cross-site Scripting via JSP Form Tags |
| org.springframework:spring-webmvc | 6.2.12 | GHSA-cjpg-rgq5-fr37 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:L/A:N | Spring Framework Multipart Request Smuggling in Spring MVC and WebFlux |
| org.springframework:spring-webmvc | 6.2.12 | GHSA-h3qp-gqrc-q736 | CVSS:3.1/AV:N/AC:H/PR:N/UI:R/S:U/C:L/I:L/A:N | Spring Framework Open Redirect in Spring MVC and WebFlux |
| org.springframework:spring-webmvc | 6.2.12 | GHSA-j9f9-w8pj-32f8 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:H/A:H | Spring Framework Server Sent Event stream corruption while rendering fragments |
| org.springframework:spring-webmvc | 6.2.12 | GHSA-mq64-j8f9-9gcj | CVSS:3.1/AV:N/AC:H/PR:N/UI:N/S:U/C:H/I:N/A:N | Spring Framework Information Disclosure via Static Resource Cache in Spring MVC and WebFlux |
| org.springframework:spring-webmvc | 6.2.12 | GHSA-pc63-qcmh-9cmg | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:H/A:H | Spring Framework Improper Path Limitation in XsltView |
| org.springframework:spring-webmvc | 6.2.12 | GHSA-wg35-8jpf-2xv3 | CVSS:3.1/AV:N/AC:H/PR:N/UI:R/S:U/C:N/I:N/A:L | Spring MVC and WebFlux applications are vulnerable to cache poisoning when resolving static resources. |
| org.springframework:spring-webmvc | 6.2.12 | GHSA-x23c-287f-qqv5 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:H | Spring Framework Denial of Service via Versioned Resources in Spring MVC and WebFlux |

## 复现

```bash
cd backend
mvn -q -pl mall-server,mall-system-server help:effective-pom -Doutput=target/effective-pom.xml
python docs/deploy/osv-baseline.py
```
