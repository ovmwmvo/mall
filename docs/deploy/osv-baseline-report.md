# 依赖漏洞基线 · OSV 快速扫描（2026-12-22）

> 数据源：[OSV.dev](https://osv.dev/)（Google 维护的开源漏洞库，覆盖 Maven/NPM 等生态）。
> 本基线是 OWASP Dependency-Check 首次拉 NVD 全量数据太慢时的**快速补充**；
> 正式基线以 `mvn org.owasp:dependency-check-maven:check` 的 HTML/JSON 报告为准。

## 汇总

- 运行时依赖（去重）：**106** 个
- OSV 命中漏洞：**84** 条
- 涉及依赖：**21** 个

## 明细

| 依赖 | 版本 | 漏洞 ID | CVSS | 摘要 |
|---|---|---|---|---|
| ch.qos.logback:logback-core | 1.5.20 | GHSA-jhq6-gfmj-v8fx | - | Logback vulnerable to Object Injection through HardenedObjectInputStream modules |
| ch.qos.logback:logback-core | 1.5.20 | GHSA-p47f-322f-whfh | - | QOS.CH Sarl logback logback-core has a deserialization of untrusted data vulnerability |
| ch.qos.logback:logback-core | 1.5.20 | GHSA-qqpg-mvqg-649v | - | Logback allows an attacker to instantiate classes already present on the class path |
| com.fasterxml.jackson.core:jackson-core | 2.19.2 | GHSA-72hv-8253-57qq | - | jackson-core: Number Length Constraint Bypass in Async Parser Leads to Potential DoS Condition |
| com.fasterxml.jackson.core:jackson-core | 2.19.2 | GHSA-7hhh-6rmp-j9qf | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:H | jackson-core: UTF8DataInputJsonParser._reportInvalidToken() missing maxErrorTokenLength limit -> unbounded StringBuilder growth (DoS) |
| com.fasterxml.jackson.core:jackson-core | 2.19.2 | GHSA-p6pp-m3f8-5c89 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:H |  jackson-core: ReDoS: quadratic backtracking in NumberInput.PATTERN_FLOAT via looksLikeValidNumber() |
| com.fasterxml.jackson.core:jackson-core | 2.19.2 | GHSA-r7wm-3cxj-wff9 | - |  |
| com.fasterxml.jackson.core:jackson-databind | 2.19.2 | GHSA-3pjw-73gf-8qr5 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:L/I:L/A:N | jackson-databind: @JsonIgnore on a Record property is bypassed with a PropertyNamingStrategy |
| com.fasterxml.jackson.core:jackson-databind | 2.19.2 | GHSA-5gvw-p9qm-jgwh | CVSS:3.1/AV:N/AC:L/PR:L/UI:N/S:U/C:N/I:H/A:N | jackson-databind: @JsonView bypassed for @JsonUnwrapped container properties on deserialization |
| com.fasterxml.jackson.core:jackson-databind | 2.19.2 | GHSA-5jmj-h7xm-6q6v | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:L/A:N | jackson-databind has case-insensitive deserialization bypasses per-property @JsonIgnoreProperties |
| com.fasterxml.jackson.core:jackson-databind | 2.19.2 | GHSA-cxp5-3px4-pw24 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:H | jackson-databind quadratic forward-reference completion  |
| com.fasterxml.jackson.core:jackson-databind | 2.19.2 | GHSA-gx83-3vf8-gh7j | CVSS:3.1/AV:N/AC:H/PR:N/UI:N/S:U/C:L/I:L/A:L | jackson-databind: Comparable missing from DefaultBaseTypeLimitingValidator's unsafe base types (incomplete PolymorphicTypeValidator denylist) |
| com.fasterxml.jackson.core:jackson-databind | 2.19.2 | GHSA-hgj6-7826-r7m5 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:L/I:N/A:N | jackson-databind: InetSocketAddress deserialization triggers eager DNS resolution (SSRF) |
| com.fasterxml.jackson.core:jackson-databind | 2.19.2 | GHSA-j3rv-43j4-c7qm | CVSS:3.1/AV:N/AC:H/PR:N/UI:N/S:U/C:H/I:H/A:H | jackson-databind has a PolymorphicTypeValidator bypass via generic type parameters that allows arbitrary class instantiation |
| com.fasterxml.jackson.core:jackson-databind | 2.19.2 | GHSA-q4xh-88c3-wmh7 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:H | jackson-databind: Duration XMLGregorianCalendar Unbounded Number Parse DoS |
| com.fasterxml.jackson.core:jackson-databind | 2.19.2 | GHSA-rmj7-2vxq-3g9f | CVSS:3.1/AV:N/AC:H/PR:N/UI:N/S:U/C:H/I:H/A:H | jackson-databind has an array subtype allowlist bypass in BasicPolymorphicTypeValidator (allowIfSubTypeIsArray) |
| com.fasterxml.jackson.core:jackson-databind | 2.19.2 | GHSA-vvgp-rfg2-7rr6 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:L/I:N/A:N | jackson-databind: Incomplete fix for CVE-2026-54514: eager DNS resolution (SSRF) still present in InetAddress deserialization |
| com.fasterxml.jackson.core:jackson-databind | 2.19.2 | GHSA-wjgm-6hv5-3cvf | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:L | jackson-databind: Path Deserialization Missing Scheme Allowlist for FileSystemProvider Resolution |
| com.fasterxml.jackson.core:jackson-databind | 2.19.2 | GHSA-wv8q-qhhj-9h54 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:H | jackson-databind retains every unknown raw type ID  |
| io.micrometer:micrometer-core | 1.15.5 | GHSA-g3pr-3p32-fp23 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:H | Micrometer HTTP server instrumentations DoS |
| io.micrometer:micrometer-core | 1.15.5 | GHSA-w737-wx49-qj23 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:H | Micrometer gRPC server instrumentation DoS |
| io.netty:netty-codec | 4.1.128.Final | GHSA-558v-64gr-wgg4 | - | Netty: [Bzip2Decoder] Infinite Loop in RLE State Machine Leads to Event-Loop Thread Hang |
| io.netty:netty-codec | 4.1.128.Final | GHSA-mj4r-2hfc-f8p6 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:H | Netty Lz4FrameDecoder is vulnerable to resource exhaustion  |
| io.netty:netty-handler | 4.1.128.Final | GHSA-3qp7-7mw8-wx86 | CVSS:3.1/AV:N/AC:H/PR:N/UI:N/S:U/C:H/I:H/A:H | Netty has an IPv6 Subnet Filter Bypass via Incorrect Comparator Masking |
| io.netty:netty-handler | 4.1.128.Final | GHSA-c4c3-7fpv-j4q5 | - | Netty: SNI Routing Bypass via Fragmented TLS ClientHello Causing Fallback to Default SslContext |
| io.netty:netty-handler | 4.1.128.Final | GHSA-c653-97m9-rcg9 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:N/A:N | Netty: Wrapping plain trust manager silently disables hostname verification |
| io.netty:netty-handler | 4.1.128.Final | GHSA-fccg-mwvh-qqg4 | - | Netty: Fragmented ClientHello records trigger quadratic pre-handshake reassembly in default SNI parsing |
| io.netty:netty-handler | 4.1.128.Final | GHSA-x4gw-5cx5-pgmh | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:H | Netty: SNI handler pre-allocates up to 16 MiB from nine attacker bytes |
| org.apache.httpcomponents.client5:httpclient5 | 5.5.1 | GHSA-72q8-9rgw-5g6j | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:H/A:N | Apache HttpComponents Client async HttpClient does not enforce BUILTIN hostname verification |
| org.apache.httpcomponents.client5:httpclient5 | 5.5.1 | GHSA-hjcp-jmpx-g3qm | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:L | Apache HttpComponents Client: Connection Leak on Content-Encoding Decode Error Leads to Pool Exhaustion DoS |
| org.apache.httpcomponents.core5:httpcore5 | 5.3.6 | GHSA-hf6x-8p5f-cgmf | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:H | Apache HttpComponents Core HTTP/1 header parsing can cause memory-exhaustion denial of service |
| org.apache.httpcomponents.core5:httpcore5-h2 | 5.3.6 | GHSA-v3jc-474w-2wm6 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:H | Apache HttpComponents Core: HPackDecoder Unlimited Header List Size Before SETTINGS ACK |
| org.apache.logging.log4j:log4j-api | 2.24.3 | GHSA-qv9r-c865-cp47 | - | Apache Log4j API: Improper encoding of non-finite floating-point values during MapMessage JSON serialization |
| org.apache.tomcat.embed:tomcat-embed-core | 10.1.48 | GHSA-563x-q5rq-57qp | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:H/A:N | Apache Tomcat has an HTTP Request/Response Smuggling vulnerability |
| org.apache.tomcat.embed:tomcat-embed-core | 10.1.48 | GHSA-5m62-pw8w-7w9f | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:H/A:N | Apache Tomcat - Security constraints not correctly applied |
| org.apache.tomcat.embed:tomcat-embed-core | 10.1.48 | GHSA-5mp6-jrq3-r938 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:N/A:N | Apache Tomcat: LockOutRealm treats user names as case-sensitive |
| org.apache.tomcat.embed:tomcat-embed-core | 10.1.48 | GHSA-5v3h-fjv2-54fg | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:L/I:L/A:N | Apache Tomcat has an Improper Authorization vulnerability |
| org.apache.tomcat.embed:tomcat-embed-core | 10.1.48 | GHSA-9m3c-qcxr-9x87 | CVSS:3.1/AV:N/AC:L/PR:N/UI:R/S:C/C:L/I:L/A:N | Apache Tomcat has an Open Redirect vulnerability |
| org.apache.tomcat.embed:tomcat-embed-core | 10.1.48 | GHSA-9m89-8frq-c98c | CVSS:3.1/AV:N/AC:H/PR:N/UI:N/S:U/C:L/I:N/A:N | Apache Tomcat - AJP secret compared in non-constant time |
| org.apache.tomcat.embed:tomcat-embed-core | 10.1.48 | GHSA-9xv2-5v5q-p794 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:H/A:H | Apache Tomcat's DIGEST authenticator has an Authentication Bypass by Capture-replay vulnerability |
| org.apache.tomcat.embed:tomcat-embed-core | 10.1.48 | GHSA-fpj8-gq4v-p354 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:H/A:N | Apache Tomcat - Client certificate verification bypass |
| org.apache.tomcat.embed:tomcat-embed-core | 10.1.48 | GHSA-fv25-8xcx-gqjc | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:L/I:L/A:L | Apache Tomcat - WebSocket authentication header exposure |
| org.apache.tomcat.embed:tomcat-embed-core | 10.1.48 | GHSA-gcx9-497g-6cp6 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:H/A:N | Apache Tomcat has an Improper Access Control, Incorrect Authorization vulnerability |
| org.apache.tomcat.embed:tomcat-embed-core | 10.1.48 | GHSA-gx5v-xp9w-j4cg | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:H | Apache Tomcat: Unbounded read in WebDAV LOCK and  PROPFIND handling |
| org.apache.tomcat.embed:tomcat-embed-core | 10.1.48 | GHSA-h3x4-894j-xpx5 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:H/A:N | Apache Tomcat's FORM authentication process has an Incorrect Authorization vulnerability |
| org.apache.tomcat.embed:tomcat-embed-core | 10.1.48 | GHSA-h6fc-48rj-7qqh | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:H/A:H | Apache Tomcat - Digest authenticator will authenticate any unknown user |
| org.apache.tomcat.embed:tomcat-embed-core | 10.1.48 | GHSA-h792-v28v-ppgr | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:L/I:L/A:L | Apache Tomcat's rewrite valve has an Always-Incorrect Control Flow Implementation vulnerability |
| org.apache.tomcat.embed:tomcat-embed-core | 10.1.48 | GHSA-hjgg-fgrg-v37h | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:H/A:N | Apache Tomcat - RewriteValve [F]/[G]/[R] rule matches do not stop processing |
| org.apache.tomcat.embed:tomcat-embed-core | 10.1.48 | GHSA-mgp5-rv84-w37q | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:H/A:N | Apache Tomcat has an Improper Input Validation vulnerability |
| org.apache.tomcat.embed:tomcat-embed-core | 10.1.48 | GHSA-mqg3-r7h5-24x4 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:H/A:N | Apache Tomcat has an Always-Incorrect Control Flow Implementation vulnerability |
| org.apache.tomcat.embed:tomcat-embed-core | 10.1.48 | GHSA-r29c-68gh-xp6x | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:H/A:H | Apache Tomcat - HTTP/2 request headers not validated |
| org.apache.tomcat.embed:tomcat-embed-core | 10.1.48 | GHSA-rv64-5gf8-9qq8 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:N/A:N | Apache Tomcat has an Improper Encoding or Escaping of Output vulnerability in the JsonAccessLogValve |
| org.apache.tomcat.embed:tomcat-embed-core | 10.1.48 | GHSA-x4m4-345f-5h5g | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:N/A:N | Apache Tomcat vulnerable to Insertion of Sensitive Information into Log File |
| org.springframework.boot:spring-boot | 3.5.7 | GHSA-wwpq-f5c3-7hvx | CVSS:3.1/AV:L/AC:H/PR:L/UI:N/S:U/C:H/I:H/A:H | Spring Boot accepts predictable temp directory without ownership verification |
| org.springframework.boot:spring-boot-autoconfigure | 3.5.7 | GHSA-ggg2-9786-hwc8 | CVSS:3.1/AV:L/AC:L/PR:L/UI:N/S:U/C:L/I:L/A:L | Spring Boot: Predictable Temp Directory in Artemis Auto-configuration |
| org.springframework.data:spring-data-commons | 3.5.5 | GHSA-5m4m-73w9-8433 | CVSS:3.1/AV:N/AC:H/PR:N/UI:N/S:U/C:N/I:N/A:H | Spring Data Commons: Denial of Service via excessive memory allocation in projection binding |
| org.springframework.data:spring-data-commons | 3.5.5 | GHSA-5vpf-xvv7-c8vh | CVSS:3.1/AV:N/AC:H/PR:N/UI:N/S:U/C:N/I:N/A:H | Spring Data Commons: StackOverflowException when parsing Sort parameters (DoS) |
| org.springframework.data:spring-data-commons | 3.5.5 | GHSA-88fw-v6x4-3f58 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:H | Spring Data: Unbounded property-path cache keyed by externally-supplied path string |
| org.springframework.data:spring-data-commons | 3.5.5 | GHSA-9fw2-h3hf-293r | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:H | Spring Data Commons: Heap exhaustion from unbounded property-lookup cache retaining crafted string keys |
| org.springframework.data:spring-data-keyvalue | 3.5.5 | GHSA-xg2j-3hj6-pc24 | CVSS:3.1/AV:N/AC:H/PR:L/UI:N/S:U/C:H/I:L/A:L | Spring Data KeyValue: Remote code execution via SpEL Injection in Sort-based repository queries |
| org.springframework.security:spring-security-core | 6.5.6 | GHSA-vxf7-qj7q-83fh | CVSS:3.1/AV:N/AC:H/PR:N/UI:N/S:U/C:L/I:N/A:N | Spring Security Vulnerable to User Attribute Enumeration when Using DaoAuthenticationProvider |
| org.springframework.security:spring-security-core | 6.5.6 | GHSA-x2wq-9x2f-fhj7 | - |  |
| org.springframework.security:spring-security-web | 6.5.6 | GHSA-293q-567p-wmwq | CVSS:3.1/AV:N/AC:H/PR:L/UI:N/S:U/C:H/I:H/A:N | Spring Security Vulnerable to Unauthorized User Impersonation when Using X.509 Client Certificates |
| org.springframework.security:spring-security-web | 6.5.6 | GHSA-mf92-479x-3373 | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:H/I:H/A:N | Spring Security HTTP Headers Are not Written Under Some Conditions |
| org.springframework.security:spring-security-web | 6.5.6 | GHSA-x2r2-rvhq-2mqv | CVSS:3.1/AV:N/AC:L/PR:N/UI:R/S:C/C:L/I:L/A:N | Spring Security: Open Redirect via Unvalidated Post-Login Redirect URL Stored in CookieRequestCache |
| org.springframework:spring-core | 6.2.12 | GHSA-659m-px2c-25wj | CVSS:3.1/AV:N/AC:H/PR:N/UI:N/S:U/C:N/I:N/A:L | Spring Framework Denial of Service via AntPathMatcher |
| org.springframework:spring-expression | 6.2.12 | GHSA-9f52-rjqv-25qv | CVSS:3.1/AV:N/AC:H/PR:N/UI:N/S:U/C:N/I:N/A:L | Spring Framework Arbitrary Method Invocation in SpEL Expressions |
| org.springframework:spring-expression | 6.2.12 | GHSA-r5w3-xv2f-j59q | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:H | Spring Framework Algorithmic Denial of Service via SpEL Expressions |
| org.springframework:spring-expression | 6.2.12 | GHSA-wxpp-56q6-5pcg | CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:L | Spring Framework Denial of Service via Unbounded Cache in SpEL |
| org.springframework:spring-web | 6.2.12 | GHSA-549f-4rpc-3rw9 | CVSS:3.1/AV:N/AC:L/PR:N/UI:R/S:C/C:L/I:L/A:N | Spring Framework Cross-site Scripting via EscapedErrors |
| org.springframework:spring-web | 6.2.12 | GHSA-7m2p-62gw-p8qq | CVSS:3.1/AV:N/AC:H/PR:N/UI:R/S:U/C:L/I:L/A:N | Spring Framework Server-Side Request Forgery via UriComponentsBuilder |
| org.springframework:spring-webmvc | 6.2.12 | GHSA-3chg-m5w7-qfv5 | - |  |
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
