param(
    [Parameter(Mandatory = $true)][string[]]$Files,
    [string]$InstallerName,
    [string]$ArchiveRoot = $env:VANTA_INSTALLERS_DIR,
    [switch]$IgnoreUnknown
)

$ErrorActionPreference = 'Stop'
if ($InstallerName -and $Files.Count -ne 1) { throw '指定安装包名称时只能传入一个文件' }
if (-not $ArchiveRoot) {
    $backupHome = if ($env:VANTA_BACKUP_HOME) { $env:VANTA_BACKUP_HOME } else { 'D:\deepseek\VANTA' }
    $ArchiveRoot = Join-Path $backupHome 'VANTA-安装包'
}
$ArchiveRoot = [IO.Path]::GetFullPath($ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($ArchiveRoot))

function Copy-VerifiedInstaller([string]$Source, [string]$Folder, [string]$Name) {
    $sourceHash = (Get-FileHash -LiteralPath $Source -Algorithm SHA256).Hash
    $stem = [IO.Path]::GetFileNameWithoutExtension($Name)
    $extension = [IO.Path]::GetExtension($Name)
    $alternateName = "$stem-$($sourceHash.Substring(0, 12).ToLowerInvariant())$extension"

    foreach ($candidate in @($Name, $alternateName)) {
        $destination = Join-Path $Folder $candidate
        if (-not (Test-Path -LiteralPath $destination)) {
            $staging = Join-Path $Folder ('.' + [guid]::NewGuid().ToString('N') + '.tmp')
            try {
                [IO.File]::Copy($Source, $staging)
                if ((Get-FileHash -LiteralPath $staging -Algorithm SHA256).Hash -ne $sourceHash) {
                    throw "安装包复制校验失败：$Source"
                }
                try { [IO.File]::Move($staging, $destination) }
                catch [IO.IOException] { if (-not (Test-Path -LiteralPath $destination -PathType Leaf)) { throw } }
            } finally {
                if (Test-Path -LiteralPath $staging -PathType Leaf) { Remove-Item -LiteralPath $staging }
            }
        }
        if ((Test-Path -LiteralPath $destination -PathType Leaf) -and
            (Get-FileHash -LiteralPath $destination -Algorithm SHA256).Hash -eq $sourceHash) {
            return $destination
        }
    }
    throw "无法归档同名安装包：$Name"
}

$archivedPaths = New-Object System.Collections.Generic.List[string]
foreach ($file in $Files) {
    $name = if ($InstallerName) { $InstallerName } else { Split-Path -Leaf $file }
    if ($name -match '^VANTA_(?<version>\d[\w.+-]*)_(?<arch>x64|x86|arm64)-setup\.exe$') {
        $architecture = if ($Matches.arch -eq 'x64') { '' } else { '-' + $Matches.arch }
        $name = "VANTA-Tauri-$($Matches.version)$architecture-Setup.exe"
    } elseif ($name -match '^VANTA_(?<version>\d[\w.+-]*)_(?<arch>x64|x86|arm64)_(?<language>[\w-]+)\.msi$') {
        $name = "VANTA-Tauri-$($Matches.version)-$($Matches.arch)-$($Matches.language).msi"
    }

    $category = switch -Regex ($name) {
        '^VANTA-Tauri-\d[\w.+-]*\.(exe|msi)$' { 'Windows-Tauri'; break }
        '^VANTA-PC-\d[\w.+-]*-win7-(full|lite)(-[0-9a-f]{12})?\.zip$' { 'Windows 7'; break }
        '^VANTA-PC-\d[\w.+-]*-Setup(-[0-9a-f]{12})?\.exe$' { 'Windows-Java'; break }
        '^vanta-flutter-v\d[\w.+-]*\.apk$' { '安卓-Flutter'; break }
        '^vanta-v\d[\w.+-]*\.apk$' { '安卓-Java'; break }
    }
    if (-not $category) {
        if ($IgnoreUnknown) { continue }
        throw "无法识别安装包类型：$name"
    }

    $source = Get-Item -LiteralPath $file
    if ($source.PSIsContainer -or $source.Length -eq 0) { throw "安装包不是有效文件：$file" }
    $folder = Join-Path $ArchiveRoot $category
    if (-not (Test-Path -LiteralPath $folder -PathType Container)) { New-Item -ItemType Directory -Path $folder -Force | Out-Null }
    $archivedPaths.Add((Copy-VerifiedInstaller $source.FullName $folder $name))
}
$archivedPaths.ToArray()
