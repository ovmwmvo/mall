# =====================================================================
# 安全事件告警规则（M2 ⑦）· 只读日志扫描器
#
#   扫描 logs/ 下的应用日志与网关访问日志，按窗口统计安全事件，超过阈值即告警。
#   不打印日志原文、不打印密钥/手机号/userKey，只输出事件代号与计数。
#   配套规则说明：docs/上线前配置收敛与安全事件告警.md §三
#   应急响应动作：docs/INCIDENT_RESPONSE.md
#
# 用法：
#   powershell -ExecutionPolicy Bypass -File docs/deploy/security-alert.ps1
#   powershell -ExecutionPolicy Bypass -File docs/deploy/security-alert.ps1 -WindowMinutes 15
#   powershell -ExecutionPolicy Bypass -File docs/deploy/security-alert.ps1 -ListRules
#   powershell -ExecutionPolicy Bypass -File docs/deploy/security-alert.ps1 -Json
#
# 退出码：0 = 无告警；1 = 有 WARN/CRIT 告警；2 = 前置条件缺失
# 接告警平台：用计划任务/定时任务周期执行，退出码 1 时推送；-Json 输出便于采集。
# =====================================================================
param(
    [int]$WindowMinutes = 60,
    [string]$LogDir = '',
    [switch]$ListRules,
    [switch]$Json
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
if ([string]::IsNullOrWhiteSpace($LogDir)) { $LogDir = Join-Path $root 'logs' }

# 事件代号 -> 窗口阈值 / 级别 / 响应章节 / 说明
# 阈值按「60 分钟窗口」标定；-WindowMinutes 变化时按比例缩放（最小 1）。
$rules = @(
    [pscustomobject]@{ Event='INTERNAL_FORGED';      Threshold=1;   Level='CRIT'; Runbook='INCIDENT_RESPONSE.md §2'; Note='伪造内部上下文头，疑似内部令牌泄露' },
    [pscustomobject]@{ Event='SIGN_DEGRADED';        Threshold=1;   Level='CRIT'; Runbook='INCIDENT_RESPONSE.md §4'; Note='防重放服务不可用 fail-closed，全站 401' },
    [pscustomobject]@{ Event='RATE_LIMIT_DEGRADED';  Threshold=1;   Level='CRIT'; Runbook='INCIDENT_RESPONSE.md §4'; Note='限流组件故障 fail-open，防护失效' },
    [pscustomobject]@{ Event='HMAC_ERROR';           Threshold=1;   Level='CRIT'; Runbook='INCIDENT_RESPONSE.md §0'; Note='签名计算异常，密钥/算法配置可能损坏' },
    [pscustomobject]@{ Event='HTTP_5XX';             Threshold=5;   Level='CRIT'; Runbook='INCIDENT_RESPONSE.md §0'; Note='网关侧 5xx，可能正在被利用或已故障' },
    [pscustomobject]@{ Event='JWT_INVALID';          Threshold=20;  Level='WARN'; Runbook='INCIDENT_RESPONSE.md §1'; Note='JWT 解析失败突增，疑似密钥泄露后伪造' },
    [pscustomobject]@{ Event='SIGN_FAILED';          Threshold=20;  Level='WARN'; Runbook='INCIDENT_RESPONSE.md §1'; Note='签名失败/重放/时间戳超窗' },
    [pscustomobject]@{ Event='RATE_LIMIT_HIT';       Threshold=50;  Level='WARN'; Runbook='INCIDENT_RESPONSE.md §4'; Note='用户/设备限流命中 429' },
    [pscustomobject]@{ Event='HTTP_403';             Threshold=30;  Level='WARN'; Runbook='INCIDENT_RESPONSE.md §6'; Note='越权拒绝突增，排查横向/纵向越权' },
    [pscustomobject]@{ Event='HTTP_401';             Threshold=100; Level='WARN'; Runbook='INCIDENT_RESPONSE.md §1'; Note='未授权请求突增' },
    [pscustomobject]@{ Event='HTTP_429';             Threshold=100; Level='WARN'; Runbook='INCIDENT_RESPONSE.md §4'; Note='网关侧 429 突增' }
)

if ($ListRules) {
    Write-Host ("{0,-22} {1,8} {2,-6} {3}" -f 'EVENT', 'THRESH', 'LEVEL', 'RUNBOOK / NOTE')
    foreach ($r in $rules) {
        Write-Host ("{0,-22} {1,8} {2,-6} {3} / {4}" -f $r.Event, $r.Threshold, $r.Level, $r.Runbook, $r.Note)
    }
    exit 0
}

if (-not (Test-Path $LogDir)) {
    Write-Host "日志目录不存在：$LogDir" -ForegroundColor Red
    exit 2
}

$since = (Get-Date).AddMinutes(-$WindowMinutes)
$counts = @{}
foreach ($r in $rules) { $counts[$r.Event] = 0 }
$untimed = 0

# 只看仍在滚动的当前日志（*.out.log / *.err.log / access_log.*.log / combo.log），
# 历史 *.log 诊断日志（sign-diag / ratelimit-diag 等）属于排障留档，不进告警口径，避免重复计数。
$files = Get-ChildItem -Path $LogDir -File | Where-Object {
    $_.Name -match '(\.out\.log|\.err\.log|access_log\..*\.log|^combo\.log)$'
}
foreach ($f in $files) {
    foreach ($line in (Get-Content -Path $f.FullName -Encoding UTF8)) {
        $m = [regex]::Match($line, '^(\d{4}-\d{2}-\d{2})[T ](\d{2}:\d{2}:\d{2})')
        $inWindow = $true
        if ($m.Success) {
            try {
                $ts = [datetime]::ParseExact($m.Groups[1].Value + ' ' + $m.Groups[2].Value,
                                             'yyyy-MM-dd HH:mm:ss', $null)
                $inWindow = ($ts -ge $since)
            } catch { $untimed++ }
        } else {
            # 无时间戳的行（异常堆栈、续行）不参与计数：安全事件行本身都带时间戳
            continue
        }
        if (-not $inWindow) { continue }

        $em = [regex]::Match($line, '\[SECURITY_EVENT:([A-Z0-9_]+)\]')
        if ($em.Success) {
            $e = $em.Groups[1].Value
            if ($counts.ContainsKey($e)) { $counts[$e]++ }
            else { $counts[$e] = 1 }   # 未知代号也要可见，避免"埋了新事件但规则没跟"
        }
        # GATEWAY_AUDIT source=proxy ... status=xxx
        $am = [regex]::Match($line, 'GATEWAY_AUDIT .*status=(\d{3})')
        if ($am.Success) {
            $code = [int]$am.Groups[1].Value
            if ($code -ge 500) { $counts['HTTP_5XX']++ }
            elseif ($code -eq 401) { $counts['HTTP_401']++ }
            elseif ($code -eq 403) { $counts['HTTP_403']++ }
            elseif ($code -eq 429) { $counts['HTTP_429']++ }
        }
    }
}

# 阈值按窗口比例缩放，最小 1；CRIT 类阈值为 1 的保持 1（出现即告警）
$scale = $WindowMinutes / 60.0
$alerts = @()
foreach ($r in $rules) {
    $threshold = [Math]::Max(1, [int][Math]::Floor($r.Threshold * $scale))
    $c = if ($counts.ContainsKey($r.Event)) { $counts[$r.Event] } else { 0 }
    if ($c -ge $threshold) {
        $alerts += [pscustomobject]@{
            Event=$r.Event; Count=$c; Threshold=$threshold; Level=$r.Level;
            Runbook=$r.Runbook; Note=$r.Note
        }
    }
}

# 未知事件代号单独提示（不计入告警级别）
$unknown = $counts.Keys | Where-Object { $_ -notin @($rules | ForEach-Object { $_.Event }) }

if ($Json) {
    [pscustomobject]@{
        windowMinutes = $WindowMinutes
        scannedFiles  = $files.Count
        untimedLines  = $untimed
        counts        = $counts
        alerts        = $alerts
        unknownEvents = @($unknown)
    } | ConvertTo-Json -Depth 5
} else {
    Write-Host ' ' -ForegroundColor Cyan
    Write-Host ("mall-pro-learn 安全事件告警  {0}  窗口={1}min  扫描文件={2}" -f `
        (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'), $WindowMinutes, $files.Count) -ForegroundColor Cyan
    Write-Host '------------------------------------------------------------------------'
    foreach ($r in $rules) {
        Write-Host ("  {0,-22} {1,5}" -f $r.Event, $counts[$r.Event])
    }
    if ($unknown.Count -gt 0) {
        Write-Host ("  未登记代号（请补规则）: {0}" -f ($unknown -join ', ')) -ForegroundColor Yellow
    }
    Write-Host '------------------------------------------------------------------------'
    if ($alerts.Count -eq 0) {
        Write-Host '  PASS：窗口内无事件达到阈值' -ForegroundColor Green
    } else {
        foreach ($a in $alerts) {
            $color = if ($a.Level -eq 'CRIT') { 'Red' } else { 'Yellow' }
            Write-Host ("  {0,-5} {1,-22} count={2} >= {3}  → {4}（{5}）" -f `
                $a.Level, $a.Event, $a.Count, $a.Threshold, $a.Runbook, $a.Note) -ForegroundColor $color
        }
    }
}

if ($alerts.Count -gt 0) { exit 1 }
exit 0
