# -*- coding: utf-8 -*-
"""用 OSV API 快速生成 Maven 运行时依赖漏洞基线（OWASP NVD 首次拉取太慢时的补充基线）。

前置：先在项目根执行过
  cd backend && for m in mall-server mall-system-server; do mvn -q -pl $m help:effective-pom -Doutput=target/effective-pom.xml; done
用法：python docs/deploy/osv-baseline.py
输出：docs/deploy/osv-baseline-report.md
"""
import json
import os
import urllib.request
import xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor, as_completed

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
BACKEND = os.path.join(ROOT, "backend")
POMS = [
    os.path.join(BACKEND, "mall-server", "target", "effective-pom.xml"),
    os.path.join(BACKEND, "mall-system-server", "target", "effective-pom.xml"),
]
OUT = os.path.join(ROOT, "docs", "deploy", "osv-baseline-report.md")
NS = {"m": "http://maven.apache.org/POM/4.0.0"}

# 精确抑制白名单：(groupId:artifactId, OSV ID 或其 alias) -> 抑制理由。
# 仅允许「项目代码路径不可达」或「CPE/生态误报」的条目，每条必须写明复核条件；
# 禁止按包名整体放行。同步维护 backend/owasp-suppressions.xml。
JJWT_JWE_REASON = (
    "jjwt-impl 0.12.5 的 JWE 无界解压漏洞；本项目 JwtUtil 仅用 signWith(HS256) + "
    "parseSignedClaims() 的 JWS 路径，不进入 DefaultJwtParser 的 JWE 解压分支，实际不可达。"
    "OSV 影响范围 <=0.13.0 且无修复版本；若未来引入 JWE 解密须立即撤销本条并升级/替换依赖。"
)
SUPPRESSED = {
    ("io.jsonwebtoken:jjwt-impl", "GHSA-j78m-9g88-c867"): JJWT_JWE_REASON,
    ("io.jsonwebtoken:jjwt-impl", "CVE-2026-142242"): JJWT_JWE_REASON,
}


def extract_deps(path):
    deps = {}
    if not os.path.exists(path):
        print("跳过（未生成）：", path)
        return deps
    root = ET.parse(path).getroot()
    # effective-pom 根是 <projects>，里面每个 <project> 才是真正的 POM。
    projects = root.findall("m:project", NS) or [root]
    for project in projects:
        # 版本表：dependencyManagement 里 BOM 仲裁后的版本
        versions = {}
        dm = project.find("m:dependencyManagement", NS)
        if dm is not None:
            for container in dm.findall("m:dependencies", NS):
                for d in container.findall("m:dependency", NS):
                    g = d.findtext("m:groupId", namespaces=NS)
                    a = d.findtext("m:artifactId", namespaces=NS)
                    v = d.findtext("m:version", namespaces=NS)
                    if g and a and v:
                        versions[f"{g}:{a}"] = v
        # 实际依赖：顶层 dependencies 里很多不带 version（继承 BOM），用版本表补
        for container in project.findall("m:dependencies", NS):
            for d in container.findall("m:dependency", NS):
                g = d.findtext("m:groupId", namespaces=NS)
                a = d.findtext("m:artifactId", namespaces=NS)
                v = d.findtext("m:version", namespaces=NS) or versions.get(f"{g}:{a}")
                scope = d.findtext("m:scope", namespaces=NS) or "compile"
                if not (g and a and v):
                    continue
                if g == "com.mallpro" or scope in ("test", "provided", "system"):
                    continue
                if "${" in v:  # 未解析的占位符，跳过
                    continue
                deps[f"{g}:{a}"] = v
    return deps


def query_osv(queries):
    results = []
    for i in range(0, len(queries), 500):
        batch = queries[i:i + 500]
        body = json.dumps({"queries": batch}).encode("utf-8")
        req = urllib.request.Request(
            "https://api.osv.dev/v1/querybatch", data=body,
            headers={"Content-Type": "application/json"})
        with urllib.request.urlopen(req, timeout=90) as resp:
            results.extend(json.loads(resp.read().decode("utf-8")).get("results", []))
        print("  查询进度 %d/%d" % (min(i + 500, len(queries)), len(queries)))
    return results


def m2_index():
    """建立 jar 文件名 -> groupId:artifactId:version 的映射（用于给 fat jar 里的依赖补 groupId）。"""
    m2 = os.environ.get("MALL_MAVEN_REPO", r"D:\apache-maven-3.9.16\localRepository")
    index = {}
    if not os.path.isdir(m2):
        return index
    for root, _dirs, files in os.walk(m2):
        for name in files:
            if not name.endswith(".jar") or name.endswith(("-sources.jar", "-javadoc.jar")):
                continue
            parts = os.path.relpath(os.path.join(root, name), m2).split(os.sep)
            if len(parts) < 3:
                continue
            group = ".".join(parts[:-3])
            artifact, version = parts[-3], parts[-2]
            if "${" in version:
                continue
            index[name] = f"{group}:{artifact}:{version}"
    return index


def extract_fatjar_deps():
    """从已打包的 Spring Boot fat jar 的 BOOT-INF/lib/ 提取真实运行时依赖（最准确的来源）。"""
    import zipfile
    index = m2_index()
    jars = [
        os.path.join(BACKEND, "mall-server", "target", "mall-server-0.0.1.jar"),
        os.path.join(BACKEND, "mall-system-server", "target", "mall-system-server-0.0.1.jar"),
    ]
    deps = {}
    for jar in jars:
        if not os.path.exists(jar):
            print("跳过（未打包）：", jar)
            continue
        with zipfile.ZipFile(jar) as z:
            for name in z.namelist():
                if name.startswith("BOOT-INF/lib/") and name.endswith(".jar"):
                    base = os.path.basename(name)
                    full = index.get(base)
                    if full:
                        g, a, v = full.split(":", 2)
                        deps[f"{g}:{a}"] = v
                    else:
                        print("  未映射（跳过）：", base)
    return deps


def main():
    deps = {}
    for p in POMS:
        deps.update(extract_deps(p))
    # Spring Boot fat jar 里的 BOOT-INF/lib/ 是真实运行时依赖，比本地仓库全量扫描准确得多
    deps.update(extract_fatjar_deps())
    print("运行时依赖数：", len(deps))
    if not deps:
        raise SystemExit("未提取到依赖，先生成 effective-pom")

    queries = [{"package": {"name": n, "ecosystem": "Maven"}, "version": v}
               for n, v in sorted(deps.items())]
    results = query_osv(queries)

    findings = []
    suppressed = []
    for q, res in zip(queries, results):
        for v in res.get("vulns", []):
            sev = ""
            for s in v.get("severity", []):
                if s.get("type") == "CVSS_V3":
                    sev = s.get("score", "")
                    break
            aliases = v.get("aliases", [])
            item = {
                "name": q["package"]["name"], "version": q["version"],
                "id": v.get("id", ""), "summary": (v.get("summary") or "")[:160],
                "severity": sev, "aliases": ",".join(aliases[:3]),
                "_aliases": aliases,
            }
            reason = next((r for (pkg, vid), r in SUPPRESSED.items()
                           if pkg == item["name"] and (vid == item["id"] or vid in aliases)), None)
            if reason:
                item["reason"] = reason
                suppressed.append(item)
            else:
                findings.append(item)

    # 并发补全漏洞详情（batch API 只返回 id/modified，详情要单独查）
    def fetch_detail(vid):
        req = urllib.request.Request("https://api.osv.dev/v1/vulns/" + vid)
        with urllib.request.urlopen(req, timeout=40) as resp:
            return vid, json.loads(resp.read().decode("utf-8"))

    details = {}
    vuln_ids = sorted({f["id"] for f in findings})
    with ThreadPoolExecutor(max_workers=8) as pool:
        for fut in as_completed([pool.submit(fetch_detail, vid) for vid in vuln_ids]):
            try:
                vid, detail = fut.result()
                details[vid] = detail
            except Exception as e:
                print("  详情查询失败：", e)
    for f in findings + suppressed:
        d = details.get(f["id"], {})
        if d.get("summary"):
            f["summary"] = d["summary"][:160]
        for sev in d.get("severity", []):
            if sev.get("type") == "CVSS_V3":
                f["severity"] = sev.get("score", "")
                break

    lines = [
        "# 依赖漏洞基线 · OSV 快速扫描（%s）" % __import__("datetime").date.today(),
        "",
        "> 数据源：[OSV.dev](https://osv.dev/)（Google 维护的开源漏洞库，覆盖 Maven/NPM 等生态）。",
        "> 本基线是 OWASP Dependency-Check 首次拉 NVD 全量数据太慢时的**快速补充**；",
        "> 正式基线以 `mvn org.owasp:dependency-check-maven:check` 的 HTML/JSON 报告为准。",
        "",
        "## 汇总",
        "",
        "- 运行时依赖（去重）：**%d** 个" % len(deps),
        "- OSV 命中漏洞：**%d** 条" % len(findings),
        "- 涉及依赖：**%d** 个" % len({f["name"] for f in findings}),
        "- 精确抑制（不可达路径/误报）：**%d** 条" % len(suppressed),
        "",
        "## 明细",
        "",
    ]
    if findings:
        lines += ["| 依赖 | 版本 | 漏洞 ID | CVSS | 摘要 |", "|---|---|---|---|---|"]
        for f in sorted(findings, key=lambda x: (x["name"], x["id"])):
            summary = f["summary"].replace("|", "\\|")
            lines.append("| %s | %s | %s%s | %s | %s |" % (
                f["name"], f["version"], f["id"],
                (" / " + f["aliases"]) if f["aliases"] else "",
                f["severity"] or "-", summary))
    else:
        lines.append("未命中已知漏洞。")
    if suppressed:
        lines += ["", "## 精确抑制（不可达路径 / 误报，复核条件见理由）", "",
                  "| 依赖 | 版本 | 漏洞 ID | 抑制理由 |", "|---|---|---|---|"]
        for f in sorted(suppressed, key=lambda x: (x["name"], x["id"])):
            lines.append("| %s | %s | %s%s | %s |" % (
                f["name"], f["version"], f["id"],
                (" / " + f["aliases"]) if f["aliases"] else "",
                f["reason"].replace("|", "\\|")))
    lines += ["", "## 复现", "", "```bash",
              "cd backend",
              "for m in mall-server mall-system-server; do mvn -q -pl $m help:effective-pom -Doutput=target/effective-pom.xml; done",
              "python docs/deploy/osv-baseline.py", "```", ""]

    with open(OUT, "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(lines))
    print("报告已写入：", OUT)
    print("命中漏洞：", len(findings))


if __name__ == "__main__":
    main()
