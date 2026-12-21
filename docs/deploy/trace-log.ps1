# =====================================================================
# 日志聚合检索：按 traceId / 关键字 / 时间范围捞 logs/*.log
#
#   用户报障给出 traceId（如「系统异常，请联系管理员（traceId: 55acacf8）」）时，
#   一条命令把所有服务日志里与它相关的行连同堆栈聚合出来。
#
# 用法：
#   powershell -File docs/deploy/trace-log.ps1                  # 汇总最近的 500 异常 traceId
#   powershell -File docs/deploy/trace-log.ps1 55acacf8         # 按 traceId 精确捞，带堆栈
#   powershell -File docs/deploy/trace-log.ps1 -Keyword "[SECURITY]" -Minutes 60
#   powershell -File docs/deploy/trace-log.ps1 -Keyword "订单" -Since "2026-12-21 16:00"
#
# 说明：
#   - 只读，不改任何东西。
#   - 日志文件编码不统一：PowerShell 重定向产出的是 UTF-16LE（BOM: FF FE），
#     其他工具产出多为 UTF-8。脚本按 BOM 自动识别，避免中文乱码。
#   - 退出码：找到命中 0；未找到 1；参数/目录问题 2。
# =====================================================================
param(
    [Parameter(Position = 0)][string]$TraceId = '',
    [string]$Keyword = '',
    [string]$Since = '',
    [int]$Minutes = 0,
    [int]$Context = 8,
    [int]$Max = 120,
    [switch]$All
)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'

$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$logDir = Join-Path $root 'logs'

if (-not (Test-Path $logDir)) {
    Write-Host "找不到日志目录：$logDir" -ForegroundColor Red
    exit 2
}

$files = @(Get-ChildItem -Path $logDir -Filter '*.log' -File | Where-Object { $_.Length -gt 0 } | Sort-Object Name)
if ($files.Count -eq 0) {
    Write-Host "logs/ 下没有非空 .log 文件。" -ForegroundColor Yellow
    exit 2
}

# 时间格式统一成 yyyy-MM-dd HH:mm:ss，字符串直接可比
function ConvertTo-LogTime {
    param([string]$Text)
    if ($Text.Length -eq 10) { return "$Text 00:00:00" }
    if ($Text.Length -eq 16) { return "$($Text):00" }
    return $Text
}

$sinceNorm = ''
if ($Minutes -gt 0) {
    $sinceNorm = (Get-Date).AddMinutes(-$Minutes).ToString('yyyy-MM-dd HH:mm:ss')
} elseif ($Since) {
    $sinceNorm = ConvertTo-LogTime ($Since.Trim() -replace 'T', ' ')
}

$timePattern = '^(\d{4}-\d{2}-\d{2})[T ](\d{2}:\d{2}:\d{2})'

function Get-LineTime {
    param([string]$Line)
    $m = [regex]::Match($Line, $timePattern)
    if ($m.Success) { return $m.Groups[1].Value + ' ' + $m.Groups[2].Value }
    return ''
}

function Read-LogLines {
    param([string]$Path)
    # 运行中的服务还在往日志里写：必须带 FileShare.ReadWrite，否则 OpenRead 会报「正被另一进程使用」
    $fs = [System.IO.File]::Open($Path, [System.IO.FileMode]::Open, [System.IO.FileAccess]::Read, [System.IO.FileShare]::ReadWrite)
    try {
        $enc = [System.Text.Encoding]::UTF8
        $b1 = $fs.ReadByte(); $b2 = $fs.ReadByte()
        if ($b1 -eq 0xFF -and $b2 -eq 0xFE) { $enc = [System.Text.Encoding]::Unicode }
        $fs.Position = 0
        $sr = New-Object System.IO.StreamReader($fs, $enc, $true)
        $text = $sr.ReadToEnd()
        $sr.Close()
        return ($text -split "`r?`n")
    } finally { $fs.Close() }
}

function Write-ColorLine {
    param([string]$Text, [string]$Color)
    if ($Color -eq 'default') { Write-Host $Text } else { Write-Host $Text -ForegroundColor $Color }
}

function Get-LineColor {
    param([string]$Line)
    if ($Line -match '\[SECURITY\]') { return 'Magenta' }
    if ($Line -match '\bERROR\b') { return 'Red' }
    if ($Line -match '\bWARN\b') { return 'Yellow' }
    return 'Cyan'
}

# ---------------------------------------------------------------
# 模式一：无 TraceId / Keyword → 汇总最近出现过的 500 异常 traceId
# ---------------------------------------------------------------
if (-not $TraceId -and -not $Keyword) {
    $seen = @{}
    $rows = @()
    foreach ($f in $files) {
        $lines = Read-LogLines $f.FullName
        for ($i = 0; $i -lt $lines.Count; $i++) {
            $m = [regex]::Match($lines[$i], 'traceId[=:]\s*([0-9a-fA-F]{6,})')
            if (-not $m.Success) { continue }
            $id = $m.Groups[1].Value
            if ($seen.ContainsKey($id)) { continue }
            $seen[$id] = $true
            $t = Get-LineTime $lines[$i]
            if ($sinceNorm -and $t -and $t -lt $sinceNorm) { continue }
            $msg = $lines[$i] -replace '\s+', ' '
            if ($msg.Length -gt 110) { $msg = $msg.Substring(0, 110) + '...' }
            $rows += [pscustomobject]@{ Time = $t; TraceId = $id; File = $f.Name; Line = ($i + 1); Msg = $msg }
        }
    }
    $rows = @($rows | Sort-Object Time -Descending)
    $total = $rows.Count
    if ($total -eq 0) {
        Write-Host "logs/ 下没有带 traceId 的异常记录。" -ForegroundColor Green
        exit 0
    }
    Write-Host ''
    Write-Host "最近带 traceId 的异常（共 $total 条，显示前 $(($rows | Select-Object -First 20).Count) 条）" -ForegroundColor Cyan
    Write-Host '------------------------------------------------------------------------'
    $rows | Select-Object -First 20 | ForEach-Object {
        Write-Host ("  {0}  {1}  {2}:{3}" -f $_.Time, $_.TraceId, $_.File, $_.Line) -ForegroundColor Yellow
        Write-Host ("      {0}" -f $_.Msg) -ForegroundColor DarkGray
    }
    Write-Host '------------------------------------------------------------------------'
    Write-Host '继续查某一条：' -ForegroundColor Cyan
    Write-Host '  powershell -File docs/deploy/trace-log.ps1 <traceId>' -ForegroundColor Gray
    Write-Host '按关键字/时间查：' -ForegroundColor Cyan
    Write-Host '  powershell -File docs/deploy/trace-log.ps1 -Keyword "[SECURITY]" -Minutes 60' -ForegroundColor Gray
    exit 0
}

# ---------------------------------------------------------------
# 模式二：按 traceId / Keyword 精确检索，命中行带上下文（堆栈）
# ---------------------------------------------------------------
$idPattern = ''
if ($TraceId) {
    $idPattern = 'traceId[=:]\s*' + [regex]::Escape($TraceId)
}

$hits = 0
$printed = 0
$truncated = $false
$matchedFiles = @{}

foreach ($f in $files) {
    $lines = Read-LogLines $f.FullName
    for ($i = 0; $i -lt $lines.Count; $i++) {
        $line = $lines[$i]
        $isHit = $true
        if ($idPattern -and $line -notmatch $idPattern) { $isHit = $false }
        if ($isHit -and $Keyword -and $line -notmatch [regex]::Escape($Keyword)) { $isHit = $false }
        if (-not $isHit) { continue }

        if ($sinceNorm) {
            $lt = Get-LineTime $line
            if ($lt -and $lt -lt $sinceNorm) { continue }
        }

        $hits++
        if ($printed -ge $Max) { $truncated = $true; continue }
        if (-not $matchedFiles.ContainsKey($f.Name)) { $matchedFiles[$f.Name] = 0 }
        $matchedFiles[$f.Name]++

        $color = Get-LineColor $line
        Write-Host ("{0}:{1}  {2}" -f $f.Name, ($i + 1), $line) -ForegroundColor $color
        $printed++

        # 往后带出堆栈/上下文，遇到下一条带时间戳的日志行即停
        $end = [Math]::Min($lines.Count - 1, $i + $Context)
        for ($j = $i + 1; $j -le $end; $j++) {
            if ($lines[$j] -match '^\d{4}-\d{2}-\d{2}[T ]') { break }
            if ($printed -ge $Max) { $truncated = $true; break }
            Write-Host ("{0}:{1}  {2}" -f $f.Name, ($j + 1), $lines[$j]) -ForegroundColor DarkGray
            $printed++
        }
        Write-Host ' ' -ForegroundColor DarkGray
    }
}

Write-Host '------------------------------------------------------------------------'
if ($hits -eq 0) {
    Write-Host "未找到匹配：TraceId='$TraceId' Keyword='$Keyword' Since='$sinceNorm'" -ForegroundColor Yellow
    Write-Host '提示：traceId 只在 500 异常时生成（8 位十六进制），可从报错响应或日志里的 traceId= 取。'
    exit 1
}
$where = ($matchedFiles.GetEnumerator() | Sort-Object Name | ForEach-Object { "$($_.Key)×$($_.Value)" }) -join '  '
Write-Host "命中 $hits 处，分布于：$where" -ForegroundColor Cyan
if ($truncated) {
    Write-Host "输出已截断在 $Max 行（每命中处含 $Context 行堆栈上下文），可加 -Max 或缩小条件。" -ForegroundColor Yellow
    Write-Host '只看汇总不看堆栈：加 -Context 0' -ForegroundColor Gray
}
exit 0
