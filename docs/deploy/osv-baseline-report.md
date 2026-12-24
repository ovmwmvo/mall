# 依赖漏洞基线 · OSV 快速扫描（2026-12-23）

> 数据源：[OSV.dev](https://osv.dev/)（Google 维护的开源漏洞库，覆盖 Maven/NPM 等生态）。
> 本基线是 OWASP Dependency-Check 首次拉 NVD 全量数据太慢时的**快速补充**；
> 正式基线以 `mvn org.owasp:dependency-check-maven:check` 的 HTML/JSON 报告为准。

## 汇总

- 运行时依赖（去重）：**134** 个
- OSV 命中漏洞：**0** 条
- 涉及依赖：**0** 个

## 明细

未命中已知漏洞。

## 2026-12-24 精确抑制说明

`osv-baseline.py` 新增精确抑制白名单，仅针对「代码路径不可达」条目，并按 `(依赖, 漏洞 ID)` 双键匹配：

| 依赖 | 版本 | 漏洞 ID | 抑制理由 |
|---|---|---|---|
| io.jsonwebtoken:jjwt-impl | 0.12.5 | GHSA-j78m-9g88-c867 / CVE-2026-142242 | 仅 JWE 无界解压路径受影响；`JwtUtil` 只用 `signWith(HS256)` + `parseSignedClaims()` 的 JWS 路径，不触达 `DefaultJwtParser` 的 JWE 解压分支。OSV 影响范围 `<=0.13.0` 且无修复版本；若引入 JWE 解密须立即撤销并升级/替换。 |

本地复跑受代理 TLS 握手失败限制，抑制逻辑已用真实 OSV 条目数据离线验证（active=0、抑制=1、报告含抑制明细）；下次脚本实跑会用自动生成的「精确抑制」小节替换本节，并同步更新上方汇总。

## 复现

```bash
cd backend
for m in mall-server mall-system-server; do mvn -q -pl $m help:effective-pom -Doutput=target/effective-pom.xml; done
python docs/deploy/osv-baseline.py
```
