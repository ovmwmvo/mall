# ============================================================
# 依赖漏洞基线一键脚本（Windows PowerShell）
#   1) OWASP Dependency-Check —— 正式基线（NVD 全量，首次很慢）
#   2) OSV 快速基线 —— 从打包好的 fat jar 提取真实运行时依赖，秒级出报告
#
# 用法：
#   powershell -File docs/deploy/dependency-scan.ps1           # 两个都跑
#   powershell -File docs/deploy/dependency-scan.ps1 -OsvOnly  # 只跑 OSV（快）
#   powershell -File docs/deploy/dependency-scan.ps1 -OwaspOnly
#
# NVD API key（强烈建议，CI 里必配）：
#   $env:NVD_API_KEY = '你的key'   # https://nvd.nist.gov/developers/request-an-api-key
#   无 key 时限流 6s/请求，首次拉 45 万条 CVE 要几十分钟甚至更久。
#
# CI 缓存：~/.m2/repository/org/owasp/dependency-check-data（H2 漏洞库，配 nvdValidForHours=168）
# ============================================================
param(
    [switch]$OwaspOnly,
    [switch]$OsvOnly
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
Set-Location $root

function Run-Owasp {
    Write-Host "`n=== OWASP Dependency-Check（正式基线）==="
    if ($env:NVD_API_KEY) { Write-Host "NVD API key: 已注入" } else { Write-Host "NVD API key: 未注入（无 key 会很慢）" }
    Push-Location "$root\backend"
    try {
        & mvn.cmd org.owasp:dependency-check-maven:13.1.0:check
        if ($LASTEXITCODE -ne 0) { Write-Warning "OWASP 扫描失败或命中 CVSS>=7 漏洞，退出码 $LASTEXITCODE" }
    } finally { Pop-Location }
    Write-Host "报告目录：backend/<模块>/target/dependency-check-report.html"
}

function Run-Osv {
    Write-Host "`n=== OSV 快速基线（补充）==="
    Push-Location "$root\backend"
    try {
        # 先确保 fat jar 是新的（BOOT-INF/lib 是真实运行时依赖来源）
        & mvn.cmd -q -DskipTests package -pl mall-server,mall-system-server
        if ($LASTEXITCODE -ne 0) { throw "打包失败" }
        # 生成 effective-pom（脚本会读顶层 dependencies）；
        # 两个模块必须分别生成，否则 help 插件只写出第一个模块的 target
        foreach ($m in 'mall-server','mall-system-server') {
            & mvn.cmd -q -pl $m help:effective-pom "-Doutput=target/effective-pom.xml"
        }
    } finally { Pop-Location }
    & python "$root\docs\deploy\osv-baseline.py"
    Write-Host "报告：docs/deploy/osv-baseline-report.md"
}

if (-not $OsvOnly) { Run-Owasp }
if (-not $OwaspOnly) { Run-Osv }
