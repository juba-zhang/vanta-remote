param(
    [string]$Root = '',
    [string]$Bundle = ''
)

$ErrorActionPreference = 'Stop'
if (-not $Root) { $Root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path }
if (-not $Bundle) {
    $configPath = Join-Path $Root 'pc-tauri\src-tauri\tauri.conf.json'
    $config = Get-Content -LiteralPath $configPath -Raw -Encoding UTF8 | ConvertFrom-Json
    $Bundle = Join-Path $Root ("pc-tauri\src-tauri\target\release\bundle\nsis\VANTA_{0}_x64-setup.exe" -f $config.version)
}
if (-not (Test-Path -LiteralPath $Bundle -PathType Leaf)) { throw "找不到 Tauri 安装包：$Bundle" }
$archivedPaths = @(& (Join-Path $Root 'tools\archive-installers.ps1') -Files $Bundle)
if (($null -ne $LASTEXITCODE -and $LASTEXITCODE -ne 0) -or $archivedPaths.Count -ne 1 -or -not (Test-Path -LiteralPath $archivedPaths[0] -PathType Leaf)) {
    throw "Tauri 安装包归档失败（返回 $($archivedPaths.Count) 个路径，exit=$LASTEXITCODE）"
}
Write-Host "已归档: $($archivedPaths[0])"
