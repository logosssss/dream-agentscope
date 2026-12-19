param(
  [int]$Port = 18080,
  [string]$InstallDir = (Join-Path $env:LOCALAPPDATA 'dream-agentscope\howtocook')
)
$ErrorActionPreference = 'Stop'
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$preload = Join-Path $scriptDir 'loopback-preload.cjs'
$entry = Join-Path $InstallDir 'node_modules\howtocook-mcp\build\index.js'
$logs = Join-Path $InstallDir 'logs'
$pidFile = Join-Path $InstallDir 'howtocook.pid'

if (-not (Test-Path $entry)) {
  New-Item -ItemType Directory -Force -Path $InstallDir | Out-Null
  $nodeDir = Split-Path -Parent (Get-Command node.exe).Source
  $npm = Join-Path $nodeDir 'npm.cmd'
  & $npm install --prefix $InstallDir --no-audit --no-fund 'howtocook-mcp@0.2.2'
  if ($LASTEXITCODE -ne 0) { throw 'npm install howtocook-mcp@0.2.2 failed' }
}

$listening = Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue
if ($listening) {
  $addrs = ($listening | Select-Object -ExpandProperty LocalAddress -Unique) -join ','
  if ($addrs -eq '127.0.0.1') {
    Write-Output "howtocook-mcp already listening on 127.0.0.1:$Port"
    exit 0
  }
  throw "port $Port is already in use on $addrs; stop it first"
}

New-Item -ItemType Directory -Force -Path $logs | Out-Null
$node = (Get-Command node.exe).Source
$argLine = "--require `"$preload`" `"$entry`" --transport http --port $Port"
$proc = Start-Process -FilePath $node -ArgumentList $argLine -WindowStyle Hidden -PassThru `
  -RedirectStandardOutput (Join-Path $logs 'howtocook.out.log') `
  -RedirectStandardError (Join-Path $logs 'howtocook.err.log')
Set-Content -Path $pidFile -Value $proc.Id -Encoding ASCII

for ($i = 0; $i -lt 20; $i++) {
  Start-Sleep -Milliseconds 500
  try {
    $health = Invoke-RestMethod -Uri "http://127.0.0.1:$Port/health" -TimeoutSec 2
    Write-Output "howtocook-mcp started pid=$($proc.Id) on 127.0.0.1:$Port health=$($health | ConvertTo-Json -Compress)"
    exit 0
  } catch {
    if ($proc.HasExited) { throw "howtocook-mcp exited early; see $logs\howtocook.err.log" }
  }
}
throw "howtocook-mcp did not become healthy on 127.0.0.1:$Port; see $logs"
