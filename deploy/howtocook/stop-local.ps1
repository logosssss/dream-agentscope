param(
  [int]$Port = 18080,
  [string]$InstallDir = (Join-Path $env:LOCALAPPDATA 'dream-agentscope\howtocook')
)
$ErrorActionPreference = 'Stop'
$pidFile = Join-Path $InstallDir 'howtocook.pid'

if (Test-Path $pidFile) {
  $pidValue = (Get-Content $pidFile -ErrorAction SilentlyContinue | Select-Object -First 1)
  if ($pidValue -match '^\d+$') {
    $proc = Get-Process -Id ([int]$pidValue) -ErrorAction SilentlyContinue
    if ($proc) {
      Stop-Process -Id $proc.Id -Force
      Write-Output "stopped howtocook-mcp pid=$($proc.Id)"
    }
  }
  Remove-Item -Force -ErrorAction SilentlyContinue $pidFile
}
$listening = Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue
if ($listening) {
  foreach ($conn in $listening) {
    $p = Get-Process -Id $conn.OwningProcess -ErrorAction SilentlyContinue
    if ($p -and $p.ProcessName -eq 'node') {
      Stop-Process -Id $p.Id -Force
      Write-Output "stopped listener on port $Port pid=$($p.Id)"
    }
  }
}
