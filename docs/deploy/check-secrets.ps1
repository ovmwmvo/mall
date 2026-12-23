# =====================================================================
# 凭据体检（只读，不打印任何密钥值）
#
#   检查 .env.local 的键是否齐全/过短/仍是默认值，.env.local 有没有被 git 跟踪，
#   docs/deploy/nacos-config/*.yaml 是否只含占位符，TLS 证书是否快过期。
#
# 用法：
#   powershell -ExecutionPolicy Bypass -File docs/deploy/check-secrets.ps1
#   退出码：0 = 全部通过；1 = 有异常/告警；2 = 前置条件缺失（找不到 .env.local）
#
# 配套文档：docs/deploy/凭据轮转台账.md
# =====================================================================
param(
    [switch]$Verbose2
)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'

$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$envFile = Join-Path $root '.env.local'

if (-not (Test-Path $envFile)) {
    Write-Host "找不到 $envFile（可从 docs/deploy/.env.local.example 复制后填写）" -ForegroundColor Red
    exit 2
}

# 键名 / 最小长度 / 用途（不打印值）
$required = @(
    @{ Key = 'MALL_DB_ROOT_PASSWORD';    Min = 16; Note = 'MySQL root' },
    @{ Key = 'MALL_DB_PASSWORD_SERVER';  Min = 16; Note = 'MySQL mall_server' },
    @{ Key = 'MALL_DB_PASSWORD_SYSTEM';  Min = 16; Note = 'MySQL mall_system' },
    @{ Key = 'MALL_DB_PASSWORD_JOB';     Min = 16; Note = 'MySQL mall_job（M3 最小权限）' },
    @{ Key = 'MALL_DB_TRUSTSTORE_PASSWORD'; Min = 10; Note = 'MySQL TLS truststore' },
    @{ Key = 'REDIS_PASSWORD';           Min = 16; Note = 'Redis requirepass' },
    @{ Key = 'NACOS_PASSWORD';           Min = 16; Note = 'Nacos 管理员' },
    @{ Key = 'MALL_JWT_SECRET';          Min = 32; Note = 'JWT 签名密钥' },
    @{ Key = 'MALL_INTERNAL_TOKEN';      Min = 16; Note = '内部调用令牌' },
    @{ Key = 'MALL_SSL_KEYSTORE_PASSWORD'; Min = 10; Note = 'TLS keystore 口令 / 本地自签' }
)

# 历史弱值 / 默认值（出现即判 WEAK）。注意：不包含任何当前强口令
$knownWeak = @(
    '123456', '12345678', 'password', 'admin', 'root',
    'nacos', 'nacos123', 'MallNacos@2026',
    'learn-dev-internal-token-change-me',
    'mall-pro-learn-secret-key-for-jwt-token-must-be-at-least-32-chars',
    'change-me', 'changeme'
)

# 解析 .env.local 为哈希表（不输出值）
$envMap = @{}
Get-Content -Path $envFile -Encoding UTF8 | ForEach-Object {
    if ($_ -match '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)\s*$') {
        $k = $Matches[1]
        $v = $Matches[2].Trim('"').Trim("'")
        $envMap[$k] = $v
    }
}

$bad = 0
$warn = 0
function New-Result {
    param([string]$State, [string]$Key, [string]$Detail, [string]$Color)
    Write-Host ("  {0,-7} {1,-28} {2}" -f $State, $Key, $Detail) -ForegroundColor $Color
    if ($State -eq 'FAIL' -or $State -eq 'WEAK' -or $State -eq 'MISSING') { $script:bad++ }
    elseif ($State -eq 'WARN') { $script:warn++ }
}

Write-Host ' ' -ForegroundColor Cyan
Write-Host ("mall-pro-learn 凭据体检  {0}" -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss')) -ForegroundColor Cyan
Write-Host '------------------------------------------------------------------------'
Write-Host ".env.local 必填键（共 $($envMap.Keys.Count) 个键，值不打印）" -ForegroundColor Cyan

foreach ($r in $required) {
    if (-not $envMap.ContainsKey($r.Key) -or [string]::IsNullOrWhiteSpace($envMap[$r.Key])) {
        New-Result 'MISSING' $r.Key "缺少或为空（$($r.Note)）" 'Red'
        continue
    }
    $v = $envMap[$r.Key]
    $len = $v.Length
    if ($knownWeak -contains $v) {
        New-Result 'WEAK' $r.Key "仍是已知默认/弱值（len=$len，$($r.Note)）" 'Red'
    } elseif ($len -lt $r.Min) {
        New-Result 'WEAK' $r.Key "长度不足：len=$len，要求>=$($r.Min)（$($r.Note)）" 'Red'
    } else {
        New-Result 'OK' $r.Key "len=$len（$($r.Note)）" 'Green'
    }
}

Write-Host ' ' -ForegroundColor Cyan
Write-Host '强制改密闸门（启动自检配套）' -ForegroundColor Cyan

# 生产必须开 MALL_FORCE_CHANGE_PASSWORD=true；本地开发用 MALL_ALLOW_DEV_WEAK_PASSWORD=true 显式豁免。
# 两个都没设 → 启动自检会扫库：若还有 123456 哈希则 fail-fast，这里提前提示。
$forcePwd = if ($envMap.ContainsKey('MALL_FORCE_CHANGE_PASSWORD')) { $envMap['MALL_FORCE_CHANGE_PASSWORD'] } else { '' }
$devExempt = if ($envMap.ContainsKey('MALL_ALLOW_DEV_WEAK_PASSWORD')) { $envMap['MALL_ALLOW_DEV_WEAK_PASSWORD'] } else { '' }
if ($forcePwd -eq 'true') {
    New-Result 'OK' 'MALL_FORCE_CHANGE_PASSWORD' 'true（闸门生效，生产要求）' 'Green'
} elseif ($devExempt -eq 'true') {
    New-Result 'WARN' 'MALL_ALLOW_DEV_WEAK_PASSWORD' 'true（开发豁免；生产禁止设置，且闸门关闭）' 'Yellow'
} else {
    New-Result 'WARN' 'MALL_FORCE_CHANGE_PASSWORD' '未设置，闸门关闭；若库仍有 123456 哈希，启动会 fail-fast' 'Yellow'
}

Write-Host ' ' -ForegroundColor Cyan
Write-Host '仓库卫生' -ForegroundColor Cyan

# 1) .env.local 是否被 git 跟踪
$tracked = $false
try {
    $out = & git -C $root ls-files --error-unmatch '.env.local' 2>$null
    if ($LASTEXITCODE -eq 0 -and $out) { $tracked = $true }
} catch { }
if ($tracked) {
    New-Result 'FAIL' '.env.local' '被 git 跟踪了！立刻 git rm --cached .env.local 并轮换全部凭据' 'Red'
} else {
    New-Result 'OK' '.env.local' '未被 git 跟踪' 'Green'
}

# 2) 本地 Nacos 占位文件是否混入明文值
$nacosDir = Join-Path $root 'docs/deploy/nacos-config'
if (Test-Path $nacosDir) {
    $yamlFiles = @(Get-ChildItem -Path $nacosDir -Filter '*.yaml' -File)
    foreach ($f in $yamlFiles) {
        $leaks = @()
        $lineNo = 0
        Get-Content -Path $f.FullName -Encoding UTF8 | ForEach-Object {
            $lineNo++
            if ($_ -match '^\s*(password|secret|token)\s*:\s*(\S+)\s*$') {
                $val = $Matches[2].Trim('"').Trim("'")
                if ($val -ne '<FROM_ENV_LOCAL>' -and $val -notmatch '^\$\{' -and $val -ne '') {
                    $leaks += "L$lineNo($($Matches[1]))"
                }
            }
        }
        if ($leaks.Count -gt 0) {
            New-Result 'FAIL' $f.Name ("疑似明文值：" + ($leaks -join ', ')) 'Red'
        } else {
            New-Result 'OK' $f.Name '只含占位符' 'Green'
        }
    }
}

# 3) .secrets-local 是否被忽略
$secIgnored = $false
try {
    $out2 = & git -C $root check-ignore '.secrets-local/mall-pro-learn.yaml' 2>$null
    if ($LASTEXITCODE -eq 0 -and $out2) { $secIgnored = $true }
} catch { }
if (Test-Path (Join-Path $root '.secrets-local')) {
    if ($secIgnored) { New-Result 'OK' '.secrets-local/' '已被 gitignore' 'Green' }
    else { New-Result 'WARN' '.secrets-local/' '未被 gitignore 忽略，确认不要提交' 'Yellow' }
}

Write-Host ' ' -ForegroundColor Cyan
Write-Host 'TLS 证书' -ForegroundColor Cyan
$p12 = Join-Path $root 'certs/mall-pro.p12'
if (-not (Test-Path $p12)) {
    New-Result 'WARN' 'certs/mall-pro.p12' '不存在（未做本地 HTTPS 演练可忽略）' 'Yellow'
} elseif (-not $envMap.ContainsKey('MALL_SSL_KEYSTORE_PASSWORD') -or [string]::IsNullOrWhiteSpace($envMap['MALL_SSL_KEYSTORE_PASSWORD'])) {
    New-Result 'WARN' 'certs/mall-pro.p12' '存在但缺少 MALL_SSL_KEYSTORE_PASSWORD，无法校验' 'Yellow'
} else {
    try {
        $cert = New-Object System.Security.Cryptography.X509Certificates.X509Certificate2($p12, $envMap['MALL_SSL_KEYSTORE_PASSWORD'])
        $daysLeft = [Math]::Round(($cert.NotAfter - (Get-Date)).TotalDays, 1)
        $detail = "NotAfter=$($cert.NotAfter.ToString('yyyy-MM-dd')) 剩余 $daysLeft 天"
        if ($daysLeft -lt 0) { New-Result 'FAIL' 'certs/mall-pro.p12' "$detail（已过期）" 'Red' }
        elseif ($daysLeft -lt 30) { New-Result 'WARN' 'certs/mall-pro.p12' "$detail（<30 天，尽快续签）" 'Yellow' }
        else { New-Result 'OK' 'certs/mall-pro.p12' $detail 'Green' }
    } catch {
        New-Result 'FAIL' 'certs/mall-pro.p12' '无法用 MALL_SSL_KEYSTORE_PASSWORD 打开（口令不匹配或文件损坏）' 'Red'
    }
}

Write-Host ' ' -ForegroundColor Cyan
Write-Host 'MySQL TLS truststore（M3）' -ForegroundColor Cyan

# 四个后端 URL 都读这两个变量且没有默认值：缺一个就启动失败，这里提前报出来。
$tsUrl   = if ($envMap.ContainsKey('MALL_DB_TRUSTSTORE_URL')) { $envMap['MALL_DB_TRUSTSTORE_URL'] } else { '' }
$tsPass  = if ($envMap.ContainsKey('MALL_DB_TRUSTSTORE_PASSWORD')) { $envMap['MALL_DB_TRUSTSTORE_PASSWORD'] } else { '' }
if ([string]::IsNullOrWhiteSpace($tsUrl)) {
    New-Result 'MISSING' 'MALL_DB_TRUSTSTORE_URL' '未配置（四个后端 URL 无默认值）' 'Red'
} else {
    $tsPath = $tsUrl -replace '^file:/', ''
    if (-not (Test-Path $tsPath)) {
        New-Result 'FAIL' 'MALL_DB_TRUSTSTORE_URL' '指向的文件不存在' 'Red'
    } elseif ([string]::IsNullOrWhiteSpace($tsPass)) {
        New-Result 'WARN' 'MALL_DB_TRUSTSTORE_URL' '文件存在但缺口令，无法校验' 'Yellow'
    } else {
        # keytool 只列条目，不打印口令；全部输出丢弃，避免证书指纹之外的信息外泄
        $out = & keytool -list -keystore $tsPath -storetype PKCS12 -storepass $tsPass 2>&1
        if ($LASTEXITCODE -eq 0 -and ($out -match 'trustedCertEntry')) {
            New-Result 'OK' 'mysql-truststore.p12' '可用且含 trustedCertEntry' 'Green'
        } else {
            New-Result 'FAIL' 'mysql-truststore.p12' '打不开或不含受信任证书（重跑 generate-db-truststore.sh）' 'Red'
        }
    }
}

Write-Host '------------------------------------------------------------------------'
if ($bad -eq 0 -and $warn -eq 0) {
    Write-Host '结论：凭据体检通过。下次轮转日期见 docs/deploy/凭据轮转台账.md' -ForegroundColor Green
    exit 0
} elseif ($bad -eq 0) {
    Write-Host "结论：无失败项，有 $warn 项提醒。" -ForegroundColor Yellow
    exit 0
} else {
    Write-Host "结论：$bad 项异常，请按 docs/deploy/凭据轮转台账.md 处理。" -ForegroundColor Red
    exit 1
}
