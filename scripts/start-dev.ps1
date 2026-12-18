<#
.SYNOPSIS
  Campus Bite 一键启动脚本（Windows PowerShell 5+ / PowerShell 7）。
  启动：RabbitMQ（便携版）→ user/catalog/order/seckill/admin/legacy/gateway → 新前端 Vite。
.DESCRIPTION
  - 所有服务在后台启动，日志写入 <repo>/logs/<service>.log 与 .err.log，PID 记录在 logs/pids.json。
  - 若环境变量 DB_PASSWORD 未设置，会以安全方式提示输入一次（仅当前进程内存使用，不写文件）。
  - 端口冲突检测：8080 被占用时网关自动改用 18080；其它端口冲突会中止并提示先运行 stop-dev。
  - jar 不存在时自动用 Maven Wrapper（mvnw.cmd，缺失时回退系统 mvn.cmd）执行 package；
    默认在线下载依赖；依赖已缓存时可加 -Offline 走离线构建（-o）。
  - RabbitMQ：优先复用已监听 5672 的实例；否则读取 -RabbitHome / CAMPUS_RABBIT_HOME 指定的便携版目录
    （本机存在 F:\develop\RabbitMQ 时兼容回退），找不到则给出明确提示。
  - 可选参数：-SkipRabbit、-SkipFrontend、-GatewayPort <端口>、-JavaHome <路径>、
    -RabbitHome <便携版RabbitMQ目录>、-Offline。
.EXAMPLE
  .\start-dev.bat
  .\start-dev.bat -SkipFrontend
  .\scripts\start-dev.ps1 -JavaHome "D:\jdk8" -RabbitHome "D:\RabbitMQ" -Offline
#>
param(
  [switch]$SkipRabbit,
  [switch]$SkipFrontend,
  [int]$GatewayPort = 0,
  [string]$JavaHome = '',
  [string]$RabbitHome = '',
  [switch]$Offline
)

$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$logsDir = Join-Path $root 'logs'
$pidsFile = Join-Path $logsDir 'pids.json'
$webDir = Join-Path $root 'campus-web'
$rabbitHome = ''
$records = New-Object System.Collections.ArrayList

function Write-Step([string]$msg) { Write-Host "`n==> $msg" -ForegroundColor Cyan }
function Write-Ok([string]$msg) { Write-Host "    [OK] $msg" -ForegroundColor Green }
function Write-Warn2([string]$msg) { Write-Host "    [WARN] $msg" -ForegroundColor Yellow }
function Write-Err2([string]$msg) { Write-Host "    [ERROR] $msg" -ForegroundColor Red }

function Test-PortInUse([int]$Port) {
  $conn = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
  return ($null -ne $conn)
}

function Get-PortOwner([int]$Port) {
  $conn = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
  if ($conn) { return [int]$conn.OwningProcess }
  return $null
}

function Test-TcpQuick([int]$Port, [int]$TimeoutMs = 600) {
  $client = New-Object System.Net.Sockets.TcpClient
  try {
    $iar = $client.BeginConnect('127.0.0.1', $Port, $null, $null)
    if ($iar.AsyncWaitHandle.WaitOne($TimeoutMs, $false)) {
      $client.EndConnect($iar)
      return $true
    }
    return $false
  } catch {
    return $false
  } finally {
    $client.Close()
  }
}

function Wait-PortOpen([int]$Port, [int]$TimeoutSeconds = 90) {
  $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
  while ((Get-Date) -lt $deadline) {
    if (Test-TcpQuick -Port $Port -TimeoutMs 500) { return $true }
    Start-Sleep -Milliseconds 500
  }
  return $false
}

function Start-ServiceProcess {
  param(
    [string]$Name,
    [string]$JarRelPath,
    [int]$Port,
    [hashtable]$EnvVars = @{}
  )
  foreach ($k in $EnvVars.Keys) {
    Set-Item -Path "Env:$k" -Value ([string]$EnvVars[$k])
  }
  $jarPath = Join-Path $root $JarRelPath
  $outLog = Join-Path $logsDir "$Name.log"
  $errLog = Join-Path $logsDir "$Name.err.log"
  $javaArgs = @('-Xmx128m', '-XX:MaxMetaspaceSize=96m', '-jar', $jarPath)
  $p = Start-Process -FilePath $javaExe -ArgumentList $javaArgs -WorkingDirectory $root `
    -RedirectStandardOutput $outLog -RedirectStandardError $errLog -WindowStyle Hidden -PassThru
  Write-Host "    [启动] $Name  PID=$($p.Id)  端口=$Port  日志=logs/$Name.log"
  [void]$records.Add([pscustomobject]@{ name = $Name; pid = [int]$p.Id; port = $Port; log = $outLog; errLog = $errLog })
}

# ---------------- 1. 基础检查 ----------------
Write-Step '检查 JDK 8 与数据库/Redis'

# 本项目基于 Spring Boot 2.3 / Java 8 编译，优先使用 JDK 8；
# 查找顺序：-JavaHome → CAMPUS_JAVA_HOME → JAVA_HOME → 常见默认路径。
$defaultJdk8 = 'C:\Program Files\Java\jdk1.8.0_181'
$candidateHomes = @()
if (-not [string]::IsNullOrWhiteSpace($JavaHome)) { $candidateHomes += $JavaHome }
if (-not [string]::IsNullOrWhiteSpace($env:CAMPUS_JAVA_HOME)) { $candidateHomes += $env:CAMPUS_JAVA_HOME }
if (-not [string]::IsNullOrWhiteSpace($env:JAVA_HOME)) { $candidateHomes += $env:JAVA_HOME }
$candidateHomes += $defaultJdk8
$javaHome = ''
foreach ($h in $candidateHomes) {
  if ((Test-Path (Join-Path $h 'bin\java.exe')) -and (Test-Path (Join-Path $h 'jre\lib\rt.jar'))) {
    $javaHome = $h
    break
  }
}
if ([string]::IsNullOrWhiteSpace($javaHome)) {
  foreach ($h in $candidateHomes) {
    if (Test-Path (Join-Path $h 'bin\java.exe')) { $javaHome = $h; break }
  }
}
$javaExe = if ($javaHome) { Join-Path $javaHome 'bin\java.exe' } else { '' }
if (-not $javaHome -or -not (Test-Path $javaExe)) {
  Write-Err2 '未找到可用的 JDK 8：请安装 JDK 8，或设置 CAMPUS_JAVA_HOME / JAVA_HOME，或传入 -JavaHome。'
  exit 1
}
if (-not (Test-Path (Join-Path $javaHome 'jre\lib\rt.jar'))) {
  Write-Warn2 "未找到 JDK 8 的 rt.jar，将使用 $javaHome（如非 JDK 8 可能与本项目不兼容）"
}
$env:JAVA_HOME = $javaHome
$env:Path = (Join-Path $javaHome 'bin') + ';' + $env:Path
Write-Ok "使用 Java：$javaExe"

if ([string]::IsNullOrEmpty($env:DB_PASSWORD)) {
  $secure = Read-Host '请输入 MySQL 密码（DB_PASSWORD，仅本次内存使用，不会写入文件）' -AsSecureString
  $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
  try {
    $env:DB_PASSWORD = [Runtime.InteropServices.Marshal]::PtrToStringAuto($bstr)
  } finally {
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
  }
}
if ([string]::IsNullOrEmpty($env:DB_PASSWORD)) {
  Write-Err2 '未设置 DB_PASSWORD，无法连接 MySQL。'
  exit 1
}
Write-Ok 'DB_PASSWORD 已设置（不显示明文）'

if (-not (Test-TcpQuick -Port 3306)) {
  Write-Err2 '本机 MySQL（3306）未监听，请先启动 MySQL 服务。'
  exit 1
}
if (-not (Test-TcpQuick -Port 6379)) {
  Write-Err2 '本机 Redis（6379）未监听，请先启动 Redis 服务。'
  exit 1
}
Write-Ok 'MySQL(3306) 与 Redis(6379) 均在运行'

# RabbitMQ 便携目录解析：-RabbitHome → CAMPUS_RABBIT_HOME → 本机兼容路径（仅当目录存在）
$rabbitCandidates = @()
if (-not [string]::IsNullOrWhiteSpace($RabbitHome)) { $rabbitCandidates += $RabbitHome }
if (-not [string]::IsNullOrWhiteSpace($env:CAMPUS_RABBIT_HOME)) { $rabbitCandidates += $env:CAMPUS_RABBIT_HOME }
if ($rabbitCandidates.Count -eq 0) { $rabbitCandidates += 'F:\develop\RabbitMQ' }
foreach ($h in $rabbitCandidates) {
  if (-not [string]::IsNullOrWhiteSpace($h) -and (Test-Path (Join-Path $h 'start-rabbitmq.bat'))) {
    $rabbitHome = $h
    break
  }
}
$reuseExistingRabbit = $false
if (-not $SkipRabbit -and (Test-PortInUse 5672)) {
  $reuseExistingRabbit = $true
}

Write-Step '检查端口占用'
$conflictPorts = @()
$servicePorts = @(8081, 8082, 8083, 8084, 8085, 8090)
foreach ($port in $servicePorts) {
  if (Test-PortInUse $port) {
    $owner = Get-PortOwner $port
    $conflictPorts += "端口 $port 已被 PID $owner 占用"
  }
}
if ($reuseExistingRabbit) {
  Write-Ok '检测到 RabbitMQ 端口 5672 已被监听，将复用已有实例（stop-dev 不会停止它）'
}
if (-not $SkipFrontend -and (Test-PortInUse 5173)) {
  $owner = Get-PortOwner 5173
  $conflictPorts += "前端端口 5173 已被 PID $owner 占用"
}
if ($GatewayPort -le 0) {
  if (Test-PortInUse 8080) {
    $GatewayPort = 18080
    Write-Warn2 '8080 已被占用，网关改用 18080'
  } else {
    $GatewayPort = 8080
  }
}
if (Test-PortInUse $GatewayPort) {
  $owner = Get-PortOwner $GatewayPort
  $conflictPorts += "网关端口 $GatewayPort 已被 PID $owner 占用"
}
if ($conflictPorts.Count -gt 0) {
  Write-Err2 '以下端口被占用，请先运行 scripts\stop-dev.bat 或停止对应进程：'
  foreach ($c in $conflictPorts) { Write-Err2 "  - $c" }
  exit 1
}
Write-Ok "服务端口空闲；网关将使用端口 $GatewayPort"

# ---------------- 2. 必要时构建 jar / 安装前端依赖 ----------------
Write-Step '检查构建产物'
$requiredJars = @(
  'campus-user-service\target\campus-user-service-0.0.1-SNAPSHOT.jar',
  'campus-catalog-service\target\campus-catalog-service-0.0.1-SNAPSHOT.jar',
  'campus-order-service\target\campus-order-service-0.0.1-SNAPSHOT.jar',
  'campus-seckill-service\target\campus-seckill-service-0.0.1-SNAPSHOT.jar',
  'campus-admin-service\target\campus-admin-service-0.0.1-SNAPSHOT.jar',
  'campus-legacy\target\campus-legacy-0.0.1-SNAPSHOT.jar',
  'campus-gateway\target\campus-gateway-0.0.1-SNAPSHOT.jar'
)
$missingJars = @()
foreach ($rel in $requiredJars) {
  if (-not (Test-Path (Join-Path $root $rel))) { $missingJars += $rel }
}
if ($missingJars.Count -gt 0) {
  $wrapperCmd = Join-Path $root 'mvnw.cmd'
  $mvnExec = ''
  if (Test-Path $wrapperCmd) {
    $mvnExec = $wrapperCmd
  } else {
    $mvnCmd = Get-Command mvn.cmd -ErrorAction SilentlyContinue
    if ($mvnCmd) { $mvnExec = $mvnCmd.Source }
  }
  if ([string]::IsNullOrWhiteSpace($mvnExec)) {
    Write-Err2 '未找到 mvnw.cmd 或系统 mvn.cmd，请安装 Maven 并加入 PATH 后重试。'
    exit 1
  }
  $offlineFlag = if ($Offline) { '-o ' } else { '' }
  Write-Warn2 "检测到缺失 jar，自动执行 $(Split-Path -Leaf $mvnExec) ${offlineFlag}-DskipTests package ..."
  $mvnArgs = @()
  if ($Offline) { $mvnArgs += '-o' }
  $mvnArgs += '-DskipTests'
  $mvnArgs += 'package'
  Push-Location $root
  try {
    & $mvnExec @mvnArgs
    if ($LASTEXITCODE -ne 0) { throw 'Maven 打包失败' }
  } finally {
    Pop-Location
  }
  Write-Ok 'Maven 打包完成'
} else {
  Write-Ok '所有服务 jar 已存在'
}

if (-not (Test-Path $logsDir)) { New-Item -ItemType Directory -Path $logsDir | Out-Null }
# 清理本脚本上次的记录（不删除历史日志）
if (Test-Path $pidsFile) { Remove-Item $pidsFile -Force }

# ---------------- 3. 启动 RabbitMQ ----------------
if ($SkipRabbit) {
  Write-Warn2 '已跳过 RabbitMQ（-SkipRabbit），catalog/order 的 MQ 监听与秒杀投递将不可用'
} elseif ($reuseExistingRabbit) {
  $owner = Get-PortOwner 5672
  Write-Ok "复用已监听的 RabbitMQ（5672，PID=$owner）；管理界面 http://127.0.0.1:15672"
} else {
  Write-Step '启动 RabbitMQ（便携版）'
  if ([string]::IsNullOrWhiteSpace($rabbitHome)) {
    Write-Err2 '未找到可用 RabbitMQ：请先启动本机 RabbitMQ 服务（监听 5672），或用 -RabbitHome / CAMPUS_RABBIT_HOME 指定便携版目录（需包含 start-rabbitmq.bat），或改用 README 中的 Docker Compose 路线；临时跳过可加 -SkipRabbit。'
    exit 1
  }
  $rabbitBat = Join-Path $rabbitHome 'start-rabbitmq.bat'
  $erlangDir = Get-ChildItem -Path $rabbitHome -Directory -Filter 'erl-*' -ErrorAction SilentlyContinue | Select-Object -First 1
  $erlangHome = if ($erlangDir) { $erlangDir.FullName } else { '' }
  $epmd = ''
  if (-not [string]::IsNullOrWhiteSpace($erlangHome)) {
    $ertsDir = Get-ChildItem -Path $erlangHome -Directory -Filter 'erts-*' -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($ertsDir) {
      $epmdPath = Join-Path $ertsDir.FullName 'bin\epmd.exe'
      if (Test-Path $epmdPath) { $epmd = $epmdPath }
    }
  }
  if (-not (Test-Path $rabbitBat) -or [string]::IsNullOrWhiteSpace($erlangHome) -or [string]::IsNullOrWhiteSpace($epmd)) {
    Write-Err2 "RabbitMQ 便携版目录不完整：$rabbitHome（需要 start-rabbitmq.bat、erl-*/ 与 erts-*/bin/epmd.exe）"
    exit 1
  }
  $env:ERLANG_HOME = $erlangHome
  $env:Path = (Join-Path $erlangHome 'bin') + ';' + $env:Path

  if (-not (Test-Path (Join-Path $rabbitHome 'data'))) {
    New-Item -ItemType Directory -Path (Join-Path $rabbitHome 'data') | Out-Null
  }
  $env:RABBITMQ_BASE = Join-Path $rabbitHome 'data'

  Start-Process -FilePath $epmd -ArgumentList '-daemon' -WindowStyle Hidden -Wait
  $rabbitOut = Join-Path $logsDir 'rabbitmq.log'
  $rabbitErr = Join-Path $logsDir 'rabbitmq.err.log'
  $rabbitProc = Start-Process -FilePath 'cmd.exe' -ArgumentList '/c', $rabbitBat `
    -WorkingDirectory $root -RedirectStandardOutput $rabbitOut -RedirectStandardError $rabbitErr `
    -WindowStyle Hidden -PassThru
  Write-Host "    [启动] RabbitMQ  PID=$($rabbitProc.Id)  日志=logs/rabbitmq.log"
  if (-not (Wait-PortOpen -Port 5672 -TimeoutSeconds 90)) {
    Write-Err2 'RabbitMQ 5672 端口启动超时，请查看 logs/rabbitmq.log 与 logs/rabbitmq.err.log'
    Get-Content $rabbitOut -Tail 10 -ErrorAction SilentlyContinue | ForEach-Object { Write-Host "      $_" }
    exit 1
  }
  $brokerPid = Get-PortOwner 5672
  if (-not $brokerPid) { $brokerPid = [int]$rabbitProc.Id }
  [void]$records.Add([pscustomobject]@{ name = 'rabbitmq'; pid = [int]$brokerPid; port = 5672; log = $rabbitOut; errLog = $rabbitErr })
  Write-Ok 'RabbitMQ 已监听 5672（管理界面 http://127.0.0.1:15672 ，默认 guest/guest）'
}

# ---------------- 4. 启动后端服务 ----------------
Write-Step '启动后端服务（后台运行）'
$env:CAMPUS_MQ_ENABLED = 'true'
Start-ServiceProcess -Name 'catalog-service' -JarRelPath 'campus-catalog-service\target\campus-catalog-service-0.0.1-SNAPSHOT.jar' -Port 8082
Start-ServiceProcess -Name 'order-service' -JarRelPath 'campus-order-service\target\campus-order-service-0.0.1-SNAPSHOT.jar' -Port 8083
$env:CAMPUS_MQ_ENABLED = 'false'

Start-ServiceProcess -Name 'user-service' -JarRelPath 'campus-user-service\target\campus-user-service-0.0.1-SNAPSHOT.jar' -Port 8081
Start-ServiceProcess -Name 'seckill-service' -JarRelPath 'campus-seckill-service\target\campus-seckill-service-0.0.1-SNAPSHOT.jar' -Port 8084
Start-ServiceProcess -Name 'admin-service' -JarRelPath 'campus-admin-service\target\campus-admin-service-0.0.1-SNAPSHOT.jar' -Port 8085
Start-ServiceProcess -Name 'legacy' -JarRelPath 'campus-legacy\target\campus-legacy-0.0.1-SNAPSHOT.jar' -Port 8090
Start-ServiceProcess -Name 'gateway' -JarRelPath 'campus-gateway\target\campus-gateway-0.0.1-SNAPSHOT.jar' -Port $GatewayPort -EnvVars @{ GATEWAY_PORT = "$GatewayPort" }

# ---------------- 5. 启动前端开发服务器 ----------------
if (-not $SkipFrontend) {
  Write-Step '启动新前端（campus-web Vite）'
  $npmCmd = Get-Command npm.cmd -ErrorAction SilentlyContinue
  if (-not $npmCmd) {
    Write-Warn2 '未找到 npm.cmd，跳过前端启动（请安装 Node.js 后手动启动 campus-web）'
  } else {
    if (-not (Test-Path (Join-Path $webDir 'node_modules'))) {
      Write-Warn2 '未找到 campus-web/node_modules，执行 npm.cmd install ...'
      Push-Location $webDir
      try {
        & $npmCmd.Source install --no-audit --no-fund
        if ($LASTEXITCODE -ne 0) { throw 'npm install 失败' }
      } finally {
        Pop-Location
      }
    }
    $env:VITE_GATEWAY_TARGET = "http://127.0.0.1:$GatewayPort"
    $viteOut = Join-Path $logsDir 'campus-web.log'
    $viteErr = Join-Path $logsDir 'campus-web.err.log'
    $viteProc = Start-Process -FilePath 'cmd.exe' `
      -ArgumentList '/c', 'npm.cmd run dev -- --host 127.0.0.1 --port 5173' `
      -WorkingDirectory $webDir -RedirectStandardOutput $viteOut -RedirectStandardError $viteErr `
      -WindowStyle Hidden -PassThru
    Write-Host "    [启动] campus-web(Vite)  PID=$($viteProc.Id)  端口=5173  日志=logs/campus-web.log"
    [void]$records.Add([pscustomobject]@{ name = 'campus-web'; pid = [int]$viteProc.Id; port = 5173; log = $viteOut; errLog = $viteErr })
  }
} else {
  Write-Warn2 '已跳过新前端（-SkipFrontend）'
}

# ---------------- 6. 等待端口就绪 ----------------
Write-Step '等待服务端口就绪（最多约 90 秒）'
$waitNames = @{
  'user-service'    = 8081
  'catalog-service' = 8082
  'order-service'   = 8083
  'seckill-service' = 8084
  'admin-service'   = 8085
  'legacy'          = 8090
  'gateway'         = $GatewayPort
}
if (-not $SkipFrontend) { $waitNames['campus-web'] = 5173 }

$failed = @()
foreach ($name in @('user-service', 'catalog-service', 'order-service', 'seckill-service', 'admin-service', 'legacy', 'gateway', 'campus-web')) {
  if (-not $waitNames.ContainsKey($name)) { continue }
  $port = [int]$waitNames[$name]
  $ok = Wait-PortOpen -Port $port -TimeoutSeconds 90
  if ($ok) {
    Write-Ok "$name 端口 $port 已就绪"
  } else {
    Write-Err2 "$name 端口 $port 启动超时，请查看 logs/$name.log 与 logs/$name.err.log"
    $failed += $name
  }
  # 前端/网关等主进程 PID 以真实监听者为准更新记录，便于 stop-dev 准确停止
  $realPid = Get-PortOwner $port
  if ($realPid) {
    foreach ($r in $records) {
      if ($r.port -eq $port) { $r.pid = [int]$realPid }
    }
  }
}

# 保存 PID 记录
try {
  @($records) | ConvertTo-Json -Depth 4 | Set-Content -Path $pidsFile -Encoding UTF8
} catch {
  Write-Warn2 "写入 PID 记录失败：$($_.Exception.Message)"
}

Write-Host ''
if ($failed.Count -eq 0) {
  Write-Host '============================================================' -ForegroundColor Green
  Write-Host '  校园食刻启动完成！' -ForegroundColor Green
  Write-Host "  开发前端： http://127.0.0.1:5173/login" -ForegroundColor Green
  Write-Host "  门户入口： http://127.0.0.1:$GatewayPort/portal/index.html （网关托管的生产构建）" -ForegroundColor Green
  Write-Host "  网关地址： http://127.0.0.1:$GatewayPort" -ForegroundColor Green
  Write-Host '  停止服务： 运行 scripts\stop-dev.bat（或 .\stop-dev.bat）' -ForegroundColor Green
  Write-Host "  日志目录： $logsDir" -ForegroundColor Green
  Write-Host '  演示账号： 学生 13800138002 / 商家A 13900000001 / 商家B 13900000002 / 管理员 13900000000' -ForegroundColor Green
  Write-Host '============================================================' -ForegroundColor Green
  exit 0
} else {
  Write-Err2 "部分服务启动失败：$($failed -join ', ')。请查看 logs 目录下对应日志。"
  exit 1
}
