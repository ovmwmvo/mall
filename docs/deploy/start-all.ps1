# ============================================================
# 四个服务一键启动（Windows PowerShell）
#   mall-system-server  8090  system 域（sys_* 独占表）
#   mall-job-server     8091  后台任务（MQ 消费 + 对账 + 补偿）
#   mall-pro-learn      8089  业务域（商品/订单/秒杀/购物车等）
#   mall-gateway        48080 统一入口，前端 Vite 代理指向它
#
# 第 12 期起，MQ 消费与定时任务归 job-server。业务进程启动时会被显式关掉这两个
# 本地开关（--mall.mq.consumer.enabled=false --mall.job.local-scheduling=false），
# 否则同一批消息会被两个进程各消费一半、定时任务也会各跑一遍。
#
# 凭据来源优先级：进程环境变量 > 项目根 .env.local > 报错退出
# .env.local 已在 .gitignore 里，密码不会进仓库。
#
# 用法：
#   1) 复制 docs/deploy/.env.local.example 为项目根 .env.local，填好 NACOS_PASSWORD
#      （或者一次性 setx NACOS_PASSWORD "xxx" 设成用户级环境变量）
#   2) 在项目根执行：powershell -File docs/deploy/start-all.ps1
#   3) Nacos(8848/9848)、MySQL、Redis 需提前启动
#
# 回滚：健康启动后自动把四个 jar 存为 backups/jars/last-known-good。
#   新版本挂了就跑 rollback.ps1 一键回退；带 -AutoRollback 可让本脚本自动回退。
# ============================================================
param(
    [switch]$AutoRollback,   # 启动健康检查失败时，自动调用 rollback.ps1
    [switch]$NoSnapshot      # 本次不刷新 last-known-good（回滚脚本内部调用时用）
)

$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)   # docs/deploy -> 项目根
Set-Location $root

# 清掉可能被外部注入的 SERVER__PORT（Windows 环境变量大小写不敏感，会覆盖 server.port）
# 用 .NET API 而不是 Remove-Item Env:，避免某些桌面环境的安全钩子在变量不存在时报错
[Environment]::SetEnvironmentVariable('SERVER__PORT', $null, 'Process')

# 某些终端注入了 HTTPS_PROXY 与 https_proxy 两份同名变量（Windows 大小写不敏感），
# Start-Process 复制环境块时会因重复键抛 "Item has already been added"。
# 保留大写那份，清掉小写副本；不清代理本身。
foreach ($v in 'http_proxy','https_proxy','all_proxy','no_proxy') {
    if ([Environment]::GetEnvironmentVariable($v, 'Process')) {
        [Environment]::SetEnvironmentVariable($v, $null, 'Process')
    }
}

# 从 .env.local 读取 KEY=VALUE，不覆盖已有环境变量
$envFile = Join-Path $root '.env.local'
if (Test-Path $envFile) {
    Get-Content $envFile | ForEach-Object {
        $line = $_.Trim()
        if ($line -and -not $line.StartsWith('#') -and $line -match '^\s*([A-Z0-9_]+)\s*=\s*(.*)$') {
            $key = $Matches[1]
            $val = $Matches[2].Trim().Trim('"').Trim("'")
            if (-not [Environment]::GetEnvironmentVariable($key, 'Process')) {
                [Environment]::SetEnvironmentVariable($key, $val, 'Process')
            }
        }
    }
    Write-Host "已加载 $envFile"
}

# 第 11 期上线前 #2：强口令化后，Nacos 与 Redis 都是 fail-fast（无默认值）
$missing = @()
if (-not $env:NACOS_PASSWORD) { $missing += 'NACOS_PASSWORD' }
if (-not $env:REDIS_PASSWORD) { $missing += 'REDIS_PASSWORD' }
if ($missing.Count -gt 0) {
    Write-Error @"
以下凭据未设置：$($missing -join ', ')
这些服务的 yml 已去掉默认值（fail-fast），必须提供：
  方式 A：复制 docs/deploy/.env.local.example 为项目根 .env.local，填入真实口令
  方式 B：一次性 setx <变量名> "<口令>" 设成用户级环境变量
"@
    exit 1
}

# 日志目录（*.log 已被 .gitignore 忽略）
$logDir = Join-Path $root 'logs'
New-Item -ItemType Directory -Path $logDir -Force | Out-Null

# 按顺序启动：system-server -> job-server -> 业务服务 -> Gateway
# ExtraArgs 里的两项是第 12 期的关键：业务进程不再消费、不再跑批。
# 第 11 期上线前 #2：DB 口令分账号注入。
#   mall-system-server → mall_system 账号（system 库 + 业务库共享 sys_* 表）
#   mall-server        → mall_server 账号（业务库在线请求）
#   mall-job-server    → mall_job 账号（M3 最小权限：goods_spu/seckill_activity/trade_order）
#   mall-gateway       → 不连 DB
# 三账号均为表级授权 + REQUIRE SSL，见 docs/deploy/grant-least-privilege-learn.sh。
# 每个 Start-Process 继承的是"启动那一刻"的环境快照，所以逐个设置是安全的。
$services = @(
    @{ Name = 'mall-system-server'; Jar = 'backend/mall-system-server/target/mall-system-server-0.0.1.jar'; Port = 8090; ExtraArgs = @(); DbUser = 'mall_system'; DbPassEnv = 'MALL_DB_PASSWORD_SYSTEM' },
    @{ Name = 'mall-job-server';    Jar = 'backend/mall-job-server/target/mall-job-server-0.0.1.jar';       Port = 8091; ExtraArgs = @(); DbUser = 'mall_job';     DbPassEnv = 'MALL_DB_PASSWORD_JOB' },
    @{ Name = 'mall-pro-learn';     Jar = 'backend/mall-server/target/mall-server-0.0.1.jar';               Port = 8089;
       ExtraArgs = @('--mall.mq.consumer.enabled=false', '--mall.job.local-scheduling=false'); DbUser = 'mall_server'; DbPassEnv = 'MALL_DB_PASSWORD_SERVER' },
    @{ Name = 'mall-gateway';       Jar = 'backend/mall-gateway/target/mall-gateway-0.0.1.jar';             Port = 48080; ExtraArgs = @(); DbUser = $null; DbPassEnv = $null }
)

$startedAny = $false
foreach ($svc in $services) {
    $jarPath = Join-Path $root $svc.Jar
    if (-not (Test-Path $jarPath)) {
        Write-Error "找不到 $($svc.Jar)，请先执行 mvn package"
        exit 1
    }
    $existing = Get-NetTCPConnection -LocalPort $svc.Port -State Listen -ErrorAction SilentlyContinue
    if ($existing) {
        Write-Host "$($svc.Name) 端口 $($svc.Port) 已被占用，跳过"
        continue
    }
    # 启动前注入该服务专属的 DB 账号/口令（进程启动时快照，互不影响）
    if ($svc.DbUser) {
        [Environment]::SetEnvironmentVariable('MALL_DB_USER', $svc.DbUser, 'Process')
        [Environment]::SetEnvironmentVariable('MALL_DB_PASSWORD', [Environment]::GetEnvironmentVariable($svc.DbPassEnv, 'Process'), 'Process')
        # system-server 的 yml 用 MALL_SYSTEM_DB_PASSWORD 独立变量（避免被共享变量串号）
        [Environment]::SetEnvironmentVariable('MALL_SYSTEM_DB_PASSWORD', [Environment]::GetEnvironmentVariable('MALL_DB_PASSWORD_SYSTEM', 'Process'), 'Process')
    }
    $argList = @("-Dserver.port=$($svc.Port)", '-jar', "`"$jarPath`"") + $svc.ExtraArgs
    $p = Start-Process -FilePath 'java' `
        -ArgumentList $argList `
        -WorkingDirectory $root -PassThru -WindowStyle Hidden `
        -RedirectStandardOutput (Join-Path $logDir "$($svc.Name).out.log") `
        -RedirectStandardError (Join-Path $logDir "$($svc.Name).err.log")
    Write-Host "$($svc.Name) 启动中 PID=$($p.Id) 端口=$($svc.Port) 日志=logs/$($svc.Name).*.log"
    $startedAny = $true
}

# ---------- 健康检测 + 成功后快照 ----------
function Test-Healthy {
    foreach ($svc in $services) {
        $listen = Get-NetTCPConnection -LocalPort $svc.Port -State Listen -ErrorAction SilentlyContinue
        if (-not $listen) { return $false }
    }
    # 第 12 期：任务进程要单独探一次。端口听着不代表它在干活——
    # /job/health 在 Redis 或 MySQL 不通时返回 503，那种情况算不健康。
    try {
        $jobResp = Invoke-WebRequest 'http://localhost:8091/job/health' -UseBasicParsing -TimeoutSec 5 -ErrorAction Stop
        if ($jobResp.StatusCode -ne 200) { return $false }
    } catch {
        return $false
    }
    # Gateway 的 /app/auth.whoami 未登录时返回 401，说明路由链活着；
    # 503 表示 Gateway 活着但后端没注册到 Nacos —— 不算健康。
    try {
        $resp = Invoke-WebRequest 'http://localhost:48080/app/auth.whoami' -UseBasicParsing -TimeoutSec 3 -ErrorAction SilentlyContinue
        return ($resp.StatusCode -in 200, 401, 403)
    } catch {
        $code = $null
        if ($_.Exception.Response) { $code = [int]$_.Exception.Response.StatusCode }
        return ($code -in 200, 401, 403)
    }
}

function Save-LastKnownGood {
    $snapDir = Join-Path $root 'backups/jars/last-known-good'
    New-Item -ItemType Directory -Path $snapDir -Force | Out-Null
    $jars = @{}
    foreach ($svc in $services) {
        $src = Join-Path $root $svc.Jar
        Copy-Item $src (Join-Path $snapDir "$($svc.Name).jar") -Force
        $jars[$svc.Name] = (Get-FileHash $src -Algorithm SHA256).Hash
    }
    $commit = ''
    try { $commit = (& git -C $root rev-parse --short HEAD 2>$null) } catch {}
    $manifest = [ordered]@{
        savedAt   = (Get-Date).ToString('o')
        gitCommit = $commit
        note      = '自动快照：健康启动时保存，供 rollback.ps1 回退'
        jars      = $jars
    }
    $manifest | ConvertTo-Json -Depth 5 | Set-Content (Join-Path $snapDir 'manifest.json') -Encoding UTF8
    Write-Host "已保存健康快照 backups/jars/last-known-good (git=$commit)"
}

# 只有本次真的起了服务才做健康检测/快照，避免"端口被占用跳过"时把未知状态的 jar 记为健康
if ($startedAny) {
    $healthy = $false
    for ($i = 0; $i -lt 20; $i++) {
        Start-Sleep -Seconds 3
        if (Test-Healthy) { $healthy = $true; break }
    }
    if ($healthy) {
        if (-not $NoSnapshot) { Save-LastKnownGood }
        Write-Host "健康检测通过：8089 / 8090 / 8091 / 48080 均 LISTEN，job 依赖正常，Gateway 路由可用。"
    } else {
        Write-Warning "健康检测失败（60 秒内未就绪）。查看 logs/*.err.log 排查。"
        $snap = Join-Path $root 'backups/jars/last-known-good/manifest.json'
        if (Test-Path $snap) {
            Write-Warning "可一键回退：powershell -File docs/deploy/rollback.ps1"
            if ($AutoRollback) {
                Write-Warning "-AutoRollback 已开启，自动回退中……"
                & (Join-Path $PSScriptRoot 'rollback.ps1') -Force -Reason 'health check failed'
                exit $LASTEXITCODE
            }
        } else {
            Write-Warning "尚无健康快照，无法自动回退。请先修复启动问题。"
        }
        exit 1
    }
} else {
    Write-Host "四个端口都已监听，本次未启动新进程；跳过健康检测与快照。"
}

Write-Host "前端 npm run dev 后由 Vite 代理到 48080。"
Write-Host "任务进程自检：curl http://localhost:8091/job/health （看消费者 acked 与两处 lastRunAt）"
