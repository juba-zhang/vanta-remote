param(
    [string]$SourceDirectory = '',
    [string]$ArchiveRoot = $env:VANTA_INSTALLERS_DIR
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
if (-not $SourceDirectory) { $SourceDirectory = Join-Path $projectRoot 'out' }
$SourceDirectory = [IO.Path]::GetFullPath($ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($SourceDirectory))
$archiveScript = Join-Path $PSScriptRoot 'archive-installers.ps1'
$packages = @(
    [PSCustomObject]@{ Source = (Join-Path $SourceDirectory 'VANTA-PC-Win7-full.zip'); Name = 'VANTA-PC-2.5-win7-full.zip' },
    [PSCustomObject]@{ Source = (Join-Path $SourceDirectory 'VANTA-PC-Win7-lite.zip'); Name = 'VANTA-PC-2.5-win7-lite.zip' }
)
foreach ($package in $packages) {
    if (-not (Test-Path -LiteralPath $package.Source -PathType Leaf)) { throw "Missing Win7 package: $($package.Source)" }
}
foreach ($package in $packages) {
    $result = @(& $archiveScript -Files $package.Source -InstallerName $package.Name -ArchiveRoot $ArchiveRoot)
    if ($result.Count -ne 1 -or -not (Test-Path -LiteralPath $result[0] -PathType Leaf)) {
        throw "Win7 package archive failed: $($package.Name)"
    }
    Write-Host "Archived $($package.Name) -> $($result[0])"
}
