# ============================================================
# 三个服务一键启动（Windows PowerShell）
#   mall-system-server  8090  system 域（sys_* 独占表）
#   mall-pro-learn      8089  业务域（商品/订单/秒杀/购物车等）
#   mall-gateway        48080 统一入口，前端 Vite 代理指向它
#
# 凭据来源优先级：进程环境变量 > 项目根 .env.local > 报错退出
# .env.local 已在 .gitignore 里，密码不会进仓库。
#
# 用法：
#   1) 复制 docs/deploy/.env.local.example 为项目根 .env.local，填好 NACOS_PASSWORD
#      （或者一次性 setx NACOS_PASSWORD "xxx" 设成用户级环境变量）
#   2) 在项目根执行：powershell -File docs/deploy/start-all.ps1
#   3) Nacos(8848/9848)、MySQL、Redis 需提前启动
# ============================================================
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)   # docs/deploy -> 项目根
Set-Location $root

# 清掉可能被外部注入的 SERVER__PORT（Windows 环境变量大小写不敏感，会覆盖 server.port）
# 用 .NET API 而不是 Remove-Item Env:，避免某些桌面环境的安全钩子在变量不存在时报错
[Environment]::SetEnvironmentVariable('SERVER__PORT', $null, 'Process')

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

if (-not $env:NACOS_PASSWORD) {
    Write-Error @'
NACOS_PASSWORD 未设置。三个服务的 yml 已去掉默认值（fail-fast），必须提供凭据：
  方式 A：复制 docs/deploy/.env.local.example 为项目根 .env.local，填入密码
  方式 B：一次性设置用户级环境变量  setx NACOS_PASSWORD "你的密码"
'@
    exit 1
}

# 日志目录（*.log 已被 .gitignore 忽略）
$logDir = Join-Path $root 'logs'
New-Item -ItemType Directory -Path $logDir -Force | Out-Null

# 按顺序启动：system-server -> 业务服务 -> Gateway
$services = @(
    @{ Name = 'mall-system-server'; Jar = 'backend/mall-system-server/target/mall-system-server-0.0.1.jar'; Port = 8090 },
    @{ Name = 'mall-pro-learn';     Jar = 'backend/mall-server/target/mall-server-0.0.1.jar';             Port = 8089 },
    @{ Name = 'mall-gateway';       Jar = 'backend/mall-gateway/target/mall-gateway-0.0.1.jar';           Port = 48080 }
)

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
    $p = Start-Process -FilePath 'java' `
        -ArgumentList @("-Dserver.port=$($svc.Port)", '-jar', "`"$jarPath`"") `
        -WorkingDirectory $root -PassThru -WindowStyle Hidden `
        -RedirectStandardOutput (Join-Path $logDir "$($svc.Name).out.log") `
        -RedirectStandardError (Join-Path $logDir "$($svc.Name).err.log")
    Write-Host "$($svc.Name) 启动中 PID=$($p.Id) 端口=$($svc.Port) 日志=logs/$($svc.Name).*.log"
}

Write-Host "Nacos 注册略等几秒；前端 npm run dev 后由 Vite 代理到 48080。"
