# ============================================================
# 一键回滚四个服务的 jar 到 last-known-good（Windows PowerShell）
#
# ⚠️ 此操作非常危险，可能导致不可逆的数据丢失！
#    它会停止四个 Java 服务，并用快照覆盖 target/ 下的四个 jar。
#    数据库不改（数据库恢复请用 docs/deploy/restore.sh，另走备份）。
#
# 快照来源：backups/jars/last-known-good/（由 start-all.ps1 健康启动后自动保存）
#
# 用法：
#   powershell -File docs/deploy/rollback.ps1                 # 交互确认
#   powershell -File docs/deploy/rollback.ps1 -Force           # 跳过确认（自动回滚用）
#   powershell -File docs/deploy/rollback.ps1 -List            # 只看快照信息，不改任何东西
#
# 注意：第 12 期之前的快照里只有三个 jar（没有 mall-job-server），
#       那种快照不能用于四进程回滚——脚本会直接报缺失并中止，
#       先完整启动一次生成新快照即可。
# ============================================================
param(
    [switch]$Force,
    [switch]$List,
    [string]$Reason = 'manual'
)

$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
Set-Location $root

$snapDir = Join-Path $root 'backups/jars/last-known-good'
$manifestPath = Join-Path $snapDir 'manifest.json'

if (-not (Test-Path $manifestPath)) {
    Write-Error "没有健康快照：$manifestPath`n请先成功启动一次（start-all.ps1 会在健康后自动保存快照）。"
    exit 1
}

$manifest = Get-Content $manifestPath -Raw | ConvertFrom-Json
$services = @(
    @{ Name = 'mall-system-server'; Jar = 'backend/mall-system-server/target/mall-system-server-0.0.1.jar'; Port = 8090 },
    @{ Name = 'mall-job-server';    Jar = 'backend/mall-job-server/target/mall-job-server-0.0.1.jar';       Port = 8091 },
    @{ Name = 'mall-pro-learn';     Jar = 'backend/mall-server/target/mall-server-0.0.1.jar';               Port = 8089 },
    @{ Name = 'mall-gateway';       Jar = 'backend/mall-gateway/target/mall-gateway-0.0.1.jar';             Port = 48080 }
)

Write-Host "=== 健康快照信息 ==="
Write-Host "  保存时间：$($manifest.savedAt)"
Write-Host "  来源提交：$($manifest.gitCommit)"
Write-Host "  触发原因：$Reason"
foreach ($svc in $services) {
    $snapJar = Join-Path $snapDir "$($svc.Name).jar"
    $exists = Test-Path $snapJar
    $hash = if ($manifest.jars.PSObject.Properties[$svc.Name]) { $manifest.jars.($svc.Name) } else { '未知' }
    Write-Host "  - $($svc.Name): 快照$(if ($exists) {'存在'} else {'缺失！'}) SHA256=$($hash.Substring(0, [Math]::Min(12, $hash.Length)))"
}

if ($List) { exit 0 }

# 校验四个快照 jar 都在
foreach ($svc in $services) {
    if (-not (Test-Path (Join-Path $snapDir "$($svc.Name).jar"))) {
        Write-Error "快照缺失：$($svc.Name).jar，无法回滚。`n若快照是第 12 期之前生成的（只有三个 jar），请先完整启动一次刷新快照。"
        exit 1
    }
}

Write-Host ""
Write-Host "⚠️  此操作非常危险，可能导致不可逆的数据丢失！" -ForegroundColor Red
Write-Host "将停止以下服务并用快照覆盖 jar：" -ForegroundColor Red
foreach ($svc in $services) {
    $pidNow = (Get-NetTCPConnection -LocalPort $svc.Port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1).OwningProcess
    Write-Host "  - $($svc.Name) (端口 $($svc.Port), 当前 PID $(if ($pidNow) {$pidNow} else {'未运行'})) -> $(Join-Path $root $svc.Jar)"
}
Write-Host "数据库不改动。"
Write-Host ""

if (-not $Force) {
    $ans = Read-Host "确认回滚请输入 yes（其他任意输入取消）"
    if ($ans -ne 'yes') { Write-Host "已取消"; exit 0 }
}

# ---- 1. 停服务（倒序：先 Gateway，最后 system-server，避免前端打到半个系统）----
# 顺序由数组倒推，不再写死下标——第 12 期加 job-server 时就是因为写死下标才要改这里。
$stopOrder = @($services)
[array]::Reverse($stopOrder)
foreach ($svc in $stopOrder) {
    $conns = Get-NetTCPConnection -LocalPort $svc.Port -State Listen -ErrorAction SilentlyContinue
    if (-not $conns) { continue }
    $pids = $conns | Select-Object -ExpandProperty OwningProcess -Unique
    foreach ($p in $pids) {
        if ($p -and $p -ne 0) {
            Stop-Process -Id $p -Force -ErrorAction SilentlyContinue
            Write-Host "已停止 $($svc.Name) PID=$p"
        }
    }
}
Start-Sleep -Seconds 2

# ---- 2. 覆盖 jar 前先留一份"回滚前"的现场，防误操作丢现场 ----
$stamp = Get-Date -Format 'yyyyMMdd_HHmmss'
$quarantine = Join-Path $root "backups/jars/before-rollback_$stamp"
New-Item -ItemType Directory -Path $quarantine -Force | Out-Null
foreach ($svc in $services) {
    $target = Join-Path $root $svc.Jar
    if (Test-Path $target) {
        Copy-Item $target (Join-Path $quarantine "$($svc.Name).jar") -Force
    }
}
Write-Host "回滚前的 jar 已留档：$quarantine"

# ---- 3. 用快照覆盖 target ----
foreach ($svc in $services) {
    $target = Join-Path $root $svc.Jar
    $src = Join-Path $snapDir "$($svc.Name).jar"
    Copy-Item $src $target -Force
    $actual = (Get-FileHash $target -Algorithm SHA256).Hash
    $expect = $manifest.jars.($svc.Name)
    if ($expect -and $actual -ne $expect) {
        Write-Error "$($svc.Name) 回滚后 SHA256 与快照不符，中止重启！"
        exit 1
    }
    Write-Host "已恢复 $($svc.Name)"
}

# ---- 4. 重启（不刷新快照，避免把刚回滚的版本又记成"新健康"）----
Write-Host "回滚完成，重新启动服务……"
& (Join-Path $PSScriptRoot 'start-all.ps1') -NoSnapshot
exit $LASTEXITCODE
