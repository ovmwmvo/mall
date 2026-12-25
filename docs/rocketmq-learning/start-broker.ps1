# RocketMQ 5.3.1 单机学习环境启动脚本（Windows PowerShell）
#
# 用法：
#   powershell -ExecutionPolicy Bypass -File docs/rocketmq-learning/start-broker.ps1
#   powershell -ExecutionPolicy Bypass -File docs/rocketmq-learning/start-broker.ps1 -Download
#
# 说明：
#   1. 默认 RocketMQ 装在 D:\rocketmq-5.3.1（不在仓库内，不污染 git）；
#   2. 加 -Download 才会从 Apache 归档下载并解压（约 120MB），否则要求目录已存在；
#   3. 本机 16GB 内存同时跑 MySQL/Redis/Nacos/ES/四服务，故把 NameServer/Broker 堆调小；
#   4. 停止：进入 $Home 下的 bin 目录执行 mqshutdown.cmd namesrv / broker，或按端口找 PID 结束。

param([switch]$Download)

$ErrorActionPreference = 'Stop'
$version = '5.3.1'
$homeDir = "D:\rocketmq-$version"
$zip = "D:\rocketmq-all-$version-bin-release.zip"
$url = "https://archive.apache.org/dist/rocketmq/$version/rocketmq-all-$version-bin-release.zip"

if (-not (Test-Path $homeDir)) {
    if (-not $Download) {
        Write-Error "未找到 $homeDir；请先手动解压 RocketMQ $version 到该目录，或加 -Download 由脚本下载。"
        exit 1
    }
    Write-Host "下载 $url ..."
    Invoke-WebRequest -Uri $url -OutFile $zip
    Write-Host "解压到 $homeDir ..."
    Expand-Archive -Path $zip -DestinationPath 'D:\' -Force
    $extracted = Get-ChildItem 'D:\' -Directory -Filter "rocketmq-all-$version-bin-release" | Select-Object -First 1
    Rename-Item $extracted.FullName $homeDir
    Remove-Item $zip -Force
}

# 小堆参数：默认 runserver.sh/runbroker.sh 会申请 4g/8g，直接挤爆本机
$env:JAVA_HOME = $env:JAVA_HOME
$env:NAMESRV_OPTS = '-Xms256m -Xmx256m -Xmn128m'
$env:BROKER_OPTS = '-Xms512m -Xmx512m -Xmn256m'

Write-Host "启动 NameServer（9876）..."
Start-Process -FilePath "$homeDir\bin\mqnamesrv.cmd" -WorkingDirectory $homeDir -WindowStyle Hidden `
    -RedirectStandardOutput "$homeDir\namesrv.out.log" -RedirectStandardError "$homeDir\namesrv.err.log"

Start-Sleep -Seconds 5

# 学习用开启自动建 Topic，省去每次手工 mqadmin updateTopic
$brokerConf = "$homeDir\conf\broker.conf"
if (-not (Select-String -Path $brokerConf -Pattern 'autoCreateTopicEnable' -Quiet)) {
    Add-Content -Path $brokerConf -Value "`nautoCreateTopicEnable = true`nbrokerIP1 = 127.0.0.1" -Encoding UTF8
}

Write-Host "启动 Broker（10911 / 10909）..."
Start-Process -FilePath "$homeDir\bin\mqbroker.cmd" -ArgumentList '-n', '127.0.0.1:9876', '-c', $brokerConf `
    -WorkingDirectory $homeDir -WindowStyle Hidden `
    -RedirectStandardOutput "$homeDir\broker.out.log" -RedirectStandardError "$homeDir\broker.err.log"

Write-Host "等待端口就绪..."
for ($i = 0; $i -lt 30; $i++) {
    $ns = Get-NetTCPConnection -LocalPort 9876 -State Listen -ErrorAction SilentlyContinue
    $br = Get-NetTCPConnection -LocalPort 10911 -State Listen -ErrorAction SilentlyContinue
    if ($ns -and $br) {
        Write-Host 'READY: NameServer 9876 + Broker 10911'
        Write-Host '跑样例：cd docs/rocketmq-learning && mvn -q compile exec:java -Dexec.mainClass=com.mallpro.rocketmq.HelloRocketMq'
        exit 0
    }
    Start-Sleep -Seconds 2
}
Write-Warning '超时未就绪，请查看 D:\rocketmq-5.3.1\*.err.log'
exit 1
