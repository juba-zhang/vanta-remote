param(
    [string]$ArchiveRoot = $env:VANTA_INSTALLERS_DIR,
    [switch]$IncludeUnknown
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$sourceDir = Join-Path $projectRoot 'out'
if (-not $ArchiveRoot) {
    $backupHome = if ($env:VANTA_BACKUP_HOME) { $env:VANTA_BACKUP_HOME } else { 'D:\deepseek\VANTA' }
    $ArchiveRoot = Join-Path $backupHome 'VANTA-安装包'
}
$archiveScript = Join-Path $PSScriptRoot 'archive-installers.ps1'
if (-not (Test-Path -LiteralPath $sourceDir -PathType Container)) { throw "Missing output directory: $sourceDir" }
$files = @(Get-ChildItem -LiteralPath $sourceDir -File | Where-Object {
    ($_.Extension -in @('.exe', '.apk', '.msi', '.zip')) -and
    ($_.Name -ne 'res.zip') -and ($_.Name -ne 'jre8.zip') -and (-not $_.Name.StartsWith('app-'))
})
if ($files.Count -eq 0) { throw "No installer files found: $sourceDir" }

$archiveParameters = @{ Files = $files.FullName; ArchiveRoot = $ArchiveRoot }
if ($IncludeUnknown) { $archiveParameters.IgnoreUnknown = $true }
$archivedPaths = @(& $archiveScript @archiveParameters)
if ($archivedPaths.Count -eq 0) { throw 'Installer archive found no recognized packages' }
foreach ($path in $archivedPaths) { Write-Host $path }
Write-Host "Archived $($archivedPaths.Count) build outputs"

# Older Tauri binaries only remain under target/release; archive the latest configured bundle too.
$tauriConfig = Get-Content -LiteralPath (Join-Path $projectRoot 'pc-tauri\src-tauri\tauri.conf.json') -Raw -Encoding UTF8 | ConvertFrom-Json
$tauriBundle = Join-Path $projectRoot ("pc-tauri\src-tauri\target\release\bundle\nsis\VANTA_{0}_x64-setup.exe" -f $tauriConfig.version)
if (Test-Path -LiteralPath $tauriBundle -PathType Leaf) {
    $tauriPaths = @(& (Join-Path $PSScriptRoot 'archive-tauri.ps1') -Root $projectRoot -Bundle $tauriBundle)
    if ($tauriPaths.Count -eq 0) { throw 'Latest Tauri bundle archive failed' }
    foreach ($path in $tauriPaths) { Write-Host $path }
}
