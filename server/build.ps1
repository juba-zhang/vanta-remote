# 编译两个平台的 vanta-server
$ErrorActionPreference = "Stop"
$go = "D:\1ruanjian\go\bin"
if (-not (Test-Path "$go\go.exe")) { throw "找不到 $go\go.exe，改脚本里的路径" }

$env:PATH = "$go;" + $env:PATH
$env:GOCACHE = "D:\1ruanjian\go-cache"
$env:GOPATH = "D:\1ruanjian\gopath"
$env:CGO_ENABLED = "0"

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location "$root\src"
New-Item -ItemType Directory -Force -Path "$root\bin" | Out-Null
$ldflags = "-s -w"

Write-Host "windows/amd64 ..."
$env:GOOS = "windows"; $env:GOARCH = "amd64"
& go build -trimpath -ldflags $ldflags -o "$root\bin\vanta-server.exe" .
if ($LASTEXITCODE -ne 0) { throw "windows 构建失败" }

Write-Host "linux/arm64 ..."
$env:GOOS = "linux"; $env:GOARCH = "arm64"
& go build -trimpath -ldflags $ldflags -o "$root\bin\vanta-server-arm64" .
if ($LASTEXITCODE -ne 0) { throw "arm64 构建失败" }

Get-ChildItem "$root\bin" | Select-Object Name, @{n = "MB"; e = { [math]::Round($_.Length / 1MB, 2) } } | Format-Table -AutoSize
