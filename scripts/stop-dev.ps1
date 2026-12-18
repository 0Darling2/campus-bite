<#
.SYNOPSIS
  停止由 scripts/start-dev.ps1 启动的所有服务（只按 logs/pids.json 记录停止，不影响 8080 等无关进程）。
#>
$ErrorActionPreference = 'Continue'

$root = Split-Path -Parent $PSScriptRoot
$pidsFile = Join-Path $root 'logs\pids.json'

if (-not (Test-Path $pidsFile)) {
  Write-Host '未找到 logs\pids.json，没有通过启动脚本运行的服务记录。' -ForegroundColor Yellow
  exit 0
}

$records = @()
try {
  $parsed = Get-Content -Raw -Encoding UTF8 $pidsFile | ConvertFrom-Json
  if ($parsed -is [System.Array]) { $records = $parsed } else { $records = @($parsed) }
} catch {
  Write-Host "读取 logs\pids.json 失败：$($_.Exception.Message)" -ForegroundColor Red
  exit 1
}

$targetPids = New-Object System.Collections.Generic.HashSet[int]
foreach ($r in $records) {
  if ($null -ne $r.pid -and [int]$r.pid -gt 0) { [void]$targetPids.Add([int]$r.pid) }
  if ($null -ne $r.port -and [int]$r.port -gt 0) {
    $conn = Get-NetTCPConnection -LocalPort ([int]$r.port) -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($conn) { [void]$targetPids.Add([int]$conn.OwningProcess) }
  }
}

# 逆序停止（前端/网关/业务服务/RabbitMQ）
$pidList = @($targetPids)
[array]::Reverse($pidList)
$stopped = 0
foreach ($procId in $pidList) {
  $proc = Get-Process -Id $procId -ErrorAction SilentlyContinue
  if ($proc) {
    try {
      Stop-Process -Id $procId -Force -ErrorAction Stop
      Write-Host "  已停止 $($proc.ProcessName) (PID $procId)" -ForegroundColor Green
      $stopped++
    } catch {
      Write-Host "  停止 PID $procId 失败：$($_.Exception.Message)" -ForegroundColor Yellow
    }
  }
}

Remove-Item $pidsFile -Force -ErrorAction SilentlyContinue
Write-Host "停止完成，共停止 $stopped 个进程。" -ForegroundColor Cyan
