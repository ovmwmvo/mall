# =====================================================================
# 一键运维体检 / 最小资产台账（只读，不改任何服务与数据）
#
#   用法：powershell -ExecutionPolicy Bypass -File docs/deploy/health-check.ps1
#   退出码：0 = 全部必查项通过；1 = 有异常（可直接给 CI / 定时任务用）
#
# 定位：补齐「运维体系」里最缺的一块 —— 资产台账 + 一键体检。
#       端口清单以 docs/deploy/STARTUP.md 与 docker-compose.yml 为准。
#       注意：本脚本只做「活着吗 / 应答吗」的浅探活，不替代业务链路验收。
# =====================================================================

$ErrorActionPreference = 'Continue'
# 不加这行，Invoke-WebRequest 的进度条会把前面的输出整片回显覆盖掉
$ProgressPreference = 'SilentlyContinue'

# ---- 必查 TCP 端口：端口 / 角色 / 是否必须 ----
$ports = @(
    @{ Port = 3306;  Role = 'MySQL  mall_pro_learn + mall_system_learn'; Required = $true  },
    @{ Port = 6379;  Role = 'Redis  限流 / 秒杀 / Stream / 登录锁定';   Required = $true  },
    @{ Port = 8848;  Role = 'Nacos  HTTP（注册 + 配置中心）';            Required = $true  },
    @{ Port = 9848;  Role = 'Nacos  gRPC（客户端长连接）';               Required = $false },
    @{ Port = 8089;  Role = 'mall-server      业务域';                   Required = $true  },
    @{ Port = 8090;  Role = 'mall-system-server  system 域';            Required = $true  },
    @{ Port = 8091;  Role = 'mall-job-server    任务域';                 Required = $true  },
    @{ Port = 48080; Role = 'mall-gateway      统一入口';                Required = $true  },
    @{ Port = 5174;  Role = 'Vite 管理端 frontend-admin';               Required = $true  },
    @{ Port = 5175;  Role = 'Vite 商城端 frontend-shop';                Required = $true  },
    @{ Port = 9200;  Role = 'Elasticsearch  商品搜索（可选，停了自动降级 MySQL）'; Required = $false }
)

# ---- HTTP 探活 ----
# Must200：必须 200 才算通过；Reachable：只要有 HTTP 应答就算通过（匿名被拒绝也是正常应答）
$httpChecks = @(
    @{ Name = 'job/health';        Url = 'http://localhost:8091/job/health';         Mode = 'Must200'   },
    @{ Name = 'admin 前端';         Url = 'http://localhost:5174/';                    Mode = 'Must200'   },
    @{ Name = 'shop 前端';          Url = 'http://localhost:5175/';                    Mode = 'Must200'   },
    @{ Name = 'gateway 匿名闸门';   Url = 'http://localhost:48080/app/auth.whoami';   Mode = 'Reachable' },
    @{ Name = 'Nacos 控制台';       Url = 'http://localhost:8848/nacos';              Mode = 'Reachable' },
    @{ Name = 'ES 集群健康';         Url = 'http://localhost:9200/_cluster/health';     Mode = 'Optional200' }
)

function Test-PortListening {
    param([int]$Port)
    try {
        $conn = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
        if ($conn) { return $true }
    } catch { }
    # 兜底：Get-NetTCPConnection 不可用时用 TcpClient 主动连一次
    try {
        $client = New-Object System.Net.Sockets.TcpClient
        $iar = $client.BeginConnect('127.0.0.1', $Port, $null, $null)
        $ok = $iar.AsyncWaitHandle.WaitOne(600, $false)
        if ($ok -and $client.Connected) { $client.Close(); return $true }
        $client.Close()
    } catch { }
    return $false
}

$bad = 0
$stamp = Get-Date -Format 'yyyy-MM-dd HH:mm:ss'
Write-Host ''
Write-Host "mall-pro-learn 运维体检  $stamp" -ForegroundColor Cyan
Write-Host '------------------------------------------------------------------------'

Write-Host 'TCP 监听（资产台账）' -ForegroundColor Cyan
foreach ($p in $ports) {
    $ok = Test-PortListening -Port $p.Port
    $mark = if ($ok) { 'OK  ' } else { 'DOWN' }
    $color = if ($ok) { 'Green' } elseif ($p.Required) { 'Red' } else { 'Yellow' }
    if (-not $ok -and $p.Required) { $bad++ }
    $tag = if ($p.Required) { '必查' } else { '可选' }
    Write-Host ("  {0}  {1,-5}  {2}  {3}" -f $mark, $p.Port, $tag, $p.Role) -ForegroundColor $color
}

Write-Host ' ' -ForegroundColor Cyan
Write-Host 'HTTP 探活' -ForegroundColor Cyan
foreach ($h in $httpChecks) {
    try {
        $resp = Invoke-WebRequest -Uri $h.Url -UseBasicParsing -TimeoutSec 5 -ErrorAction Stop
        $code = [int]$resp.StatusCode
        # Content 在无 charset 响应上会被按 ANSI 解成乱码，用原始字节按 UTF-8 解
        $body = ''
        try {
            $raw = $resp.RawContentStream
            if ($raw -and $raw.Length -gt 0) { $body = [System.Text.Encoding]::UTF8.GetString($raw.ToArray()) }
        } catch { }
        if ([string]::IsNullOrEmpty($body)) { $body = [string]$resp.Content }
        $body = ($body -replace '\s+', ' ')
        if ($body.Length -gt 90) { $body = $body.Substring(0, 90) + '...' }
        if ($h.Mode -eq 'Optional200') {
            $pass = $true
            $tag = if ($code -eq 200) { 'OK' } else { '跳过' }
            Write-Host ("  {0,-4}  {1,-18}  HTTP {2}  {3}" -f $tag, $h.Name, $code, $body) -ForegroundColor Yellow
            continue
        }
        $pass = ($h.Mode -ne 'Must200') -or ($code -eq 200)
        if (-not $pass) { $bad++ }
        $color = if ($pass) { 'Green' } else { 'Red' }
        Write-Host ("  {0,-4}  {1,-18}  HTTP {2}  {3}" -f $(if ($pass) { 'OK' } else { 'FAIL' }), $h.Name, $code, $body) -ForegroundColor $color
    } catch {
        $msg = $_.Exception.Message
        $status = ''
        if ($_.Exception.Response) { $status = [int]$_.Exception.Response.StatusCode }
        if ($h.Mode -eq 'Optional200') {
            Write-Host ("  跳过  {0,-18}  ES 未启动，goods:list 自动降级 MySQL" -f $h.Name) -ForegroundColor Yellow
        } elseif ($status -ne 0 -and $h.Mode -ne 'Must200') {
            # 401/403/404 都是「服务活着且安全规则生效」的证据，不算失败
            Write-Host ("  OK    {0,-18}  HTTP {1}  {2}" -f $h.Name, $status, '有应答（匿名被拒/未登录属预期）') -ForegroundColor Green
        } else {
            $bad++
            Write-Host ("  FAIL  {0,-18}  {1}" -f $h.Name, $msg) -ForegroundColor Red
        }
    }
}

Write-Host '------------------------------------------------------------------------'
if ($bad -eq 0) {
    Write-Host '结论：全部必查项通过，本机三端体系可用。' -ForegroundColor Green
    Write-Host '提示：浅探活不含业务链路，完整验收见 docs/三端业务链路验收清单.md'
    exit 0
} else {
    Write-Host "结论：$bad 项异常。先查 docs/deploy/STARTUP.md §6 常见坑，或 logs/ 下对应日志。" -ForegroundColor Red
    exit 1
}
