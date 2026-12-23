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

## 复现

```bash
cd backend
for m in mall-server mall-system-server; do mvn -q -pl $m help:effective-pom -Doutput=target/effective-pom.xml; done
python docs/deploy/osv-baseline.py
```
