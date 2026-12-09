# 第 11 期上线前 #2：改默认口令后的测试脚本
#
# 背景：改口令后，各模块的 DB 账号不同（mall_server / mall_system），
# 且 Redis 加了 requirepass。一次 mvn test 用同一套环境变量跑所有模块必然串号，
# 所以按模块分别设置环境变量再跑。
#
# 用法：powershell -ExecutionPolicy Bypass -File docs\deploy\run-tests.ps1

$root = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
Set-Location (Join-Path $root 'backend')

# 从 .env.local 加载强口令（不覆盖已有环境变量）
$envFile = Join-Path $root '.env.local'
if (-not (Test-Path $envFile)) { Write-Error ".env.local 不存在"; exit 1 }
foreach ($line in (Get-Content $envFile)) {
    if ($line -match '^\s*([A-Z0-9_]+)\s*=\s*(.*)$') {
        $k = $Matches[1]; $v = $Matches[2].Trim()
        if (-not [Environment]::GetEnvironmentVariable($k, 'Process')) {
            [Environment]::SetEnvironmentVariable($k, $v, 'Process')
        }
    }
}
if (-not $env:REDIS_PASSWORD) { Write-Error "REDIS_PASSWORD 未设置"; exit 1 }
# lettuce 在 Windows 上把 localhost 解析成 IPv6 ::1 会连不上（Redis 只绑了 127.0.0.1）
[Environment]::SetEnvironmentVariable('REDIS_HOST', '127.0.0.1', 'Process')

$modules = @(
    @{ Name = 'mall-server';         User = 'mall_server'; PassEnv = 'MALL_DB_PASSWORD_SERVER'; PassVar = 'MALL_DB_PASSWORD' },
    @{ Name = 'mall-system-server';  User = 'mall_system'; PassEnv = 'MALL_DB_PASSWORD_SYSTEM'; PassVar = 'MALL_SYSTEM_DB_PASSWORD' },
    @{ Name = 'mall-job-server';     User = 'mall_server'; PassEnv = 'MALL_DB_PASSWORD_SERVER'; PassVar = 'MALL_DB_PASSWORD' }
)

$failed = $false
foreach ($m in $modules) {
    Write-Host "=== $($m.Name) (DB user=$($m.User), passVar=$($m.PassVar)) ==="
    [Environment]::SetEnvironmentVariable('MALL_DB_USER', $m.User, 'Process')
    [Environment]::SetEnvironmentVariable('MALL_DB_PASSWORD', $null, 'Process')
    [Environment]::SetEnvironmentVariable('MALL_SYSTEM_DB_PASSWORD', $null, 'Process')
    [Environment]::SetEnvironmentVariable($m.PassVar, [Environment]::GetEnvironmentVariable($m.PassEnv, 'Process'), 'Process')
    # -am：连带构建 mall-api 依赖，否则单独 -pl 会 DependencyResolutionException
    & mvn.cmd -q -pl $m.Name -am test 2>&1 | Out-Null
    if ($LASTEXITCODE -ne 0) { $failed = $true; Write-Warning "$($m.Name) FAILED" }
    else { Write-Host "$($m.Name) OK" }
}
if ($failed) { exit 1 } else { exit 0 }
