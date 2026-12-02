param(
    [Parameter(Mandatory = $true)][string]$Tag,
    [string]$Name = '',
    [string]$BodyFile,
    [string[]]$Assets = @()
)

# 手工建/复用 GitHub Release 并上传资产（tools\publish.ps1 走自动流程，这个是补传用）。
#   .\tools\release.ps1 -Tag tauri-v0.8.0 -Name 'VANTA 桌面端 0.8.0' -Assets out\VANTA-Tauri-0.8.0-Setup.exe
#
# 全部 REST 调用经 curl.exe（本机 schannel 不通），上传走 uploads.github.com。

$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\lib\github.ps1"

if (-not $Name) { $Name = $Tag }

$token = Get-VantaToken
Write-Host "== 令牌就绪，仓库 $script:VantaRepo"

$body = ''
if ($BodyFile -and (Test-Path -LiteralPath $BodyFile)) { $body = Read-Utf8 $BodyFile }

$rel = Get-VantaRelease -Tag $Tag -Token $token
if ($rel) {
    Write-Host "== release $Tag 已存在（id=$($rel.id)），复用"
}
else {
    $rel = New-VantaRelease -Tag $Tag -Name $Name -Body $body -Token $token
    Write-Host "== 已创建 release $Tag（id=$($rel.id)）"
}

foreach ($f in $Assets) {
    if (-not (Test-Path -LiteralPath $f)) { Write-Host "   跳过（不存在）: $f"; continue }
    Send-VantaAsset -Release $rel -File $f -Token $token | Out-Null
}

Write-Host "== 完成: $($rel.html_url)"
