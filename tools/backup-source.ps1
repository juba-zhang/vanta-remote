<#
.SYNOPSIS
    按「客户端 / 版本」备份源码：D:\deepseek\VANTA\VANTA-源码\<客户端>\<版本>\

.DESCRIPTION
    四种客户端各自一个目录，每个版本一个子目录（不带日期）：
        桌面端-Tauri\0.8.0\
        安卓端-Flutter\2.0.2\
        安卓端-Java\1.11\
        桌面端-Java\2.5\

    默认备份「当前工作区」的所有端；-History 会额外把历史版本从 git 里导出（tag 或版本号变更点）。

.PARAMETER Client
    要备份哪几端，默认 all。tauri / flutter / android / pc 可单独指定。

.PARAMETER History
    同时补齐历史版本（从 git tag 与版本文件变更历史导出）。

.PARAMETER Force
    目标版本目录已存在时也重写（默认跳过）。

.PARAMETER Destination
    备份根目录，默认 D:\deepseek\VANTA\VANTA-源码（VANTA_SOURCE_BACKUP 可覆盖）。

.EXAMPLE
    .\tools\backup-source.ps1 -History
    .\tools\backup-source.ps1 -Client tauri
#>
param(
    [ValidateSet('all', 'tauri', 'flutter', 'android', 'pc')]
    [string[]]$Client = @('all'),

    [switch]$History,
    [switch]$Force,

    [string]$Destination = '',
    [string]$RepoRoot = ''
)

$ErrorActionPreference = 'Stop'

if (-not $RepoRoot) { $RepoRoot = Split-Path -Parent $PSScriptRoot }
if (-not $Destination) {
    $Destination = if ($env:VANTA_SOURCE_BACKUP) { $env:VANTA_SOURCE_BACKUP } else { 'D:\deepseek\VANTA\VANTA-源码' }
}
$RepoRoot = (Resolve-Path -LiteralPath $RepoRoot).Path

if ($Client -contains 'all') { $Client = @('tauri', 'flutter', 'android', 'pc') }

# ------------------------------------------------------------------ git 调用（进度走 stderr，不能让它变成异常）
function Invoke-Git {
    param([string[]]$Arguments)
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $out = & git -C $RepoRoot @Arguments 2>&1 | Out-String
        return @{ Code = $LASTEXITCODE; Out = $out }
    }
    finally { $ErrorActionPreference = $prev }
}

# ------------------------------------------------------------------ 各端定义
$clients = [ordered]@{
    tauri   = @{
        Name      = '桌面端-Tauri'
        TagPrefix = 'tauri-v'
        VersionFile = 'pc-tauri/src-tauri/tauri.conf.json'
        VersionPattern = '"version"\s*:\s*"([^"]+)"'
        Paths     = @('pc-tauri')
    }
    flutter = @{
        Name      = '安卓端-Flutter'
        TagPrefix = 'android-v'
        VersionFile = 'flutter_app/android/app/build.gradle'
        VersionPattern = 'versionName\s+"([^"]+)"'
        # Flutter 的 Gradle 工程直接引用仓库顶层的 src/ 与 res/
        Paths     = @('flutter_app', 'src', 'res', 'AndroidManifest.xml', 'build.gradle', 'build.ps1', 'probe', 'relay.p12')
    }
    android = @{
        Name      = '安卓端-Java'
        TagPrefix = 'android-v'
        VersionFile = 'AndroidManifest.xml'
        VersionPattern = 'android:versionName="([^"]+)"'
        Paths     = @('src', 'res', 'AndroidManifest.xml', 'build.gradle', 'build.ps1', 'probe', 'relay.p12')
    }
    pc      = @{
        Name      = '桌面端-Java'
        TagPrefix = 'pc-v'
        VersionFile = 'pc/src/com/vanta/pc/VantaPc.java'
        VersionPattern = 'VERSION\s*=\s*"([^"]+)"'
        Paths     = @('pc', 'src/com/vanta/remote/net', 'tools/pc-installer', 'docs/win7.md', 'relay.p12')
    }
}

$excludeDirs = @('target', 'node_modules', 'gen', 'build', '.dart_tool', '.gradle', '.kotlin', '.idea', '.git')
$excludeFiles = @('ffmpeg.exe', '*.apk', '*.zip', '*.exe', '*.msi')

function Read-VersionAt {
    # 读某个提交（或工作区）里的版本号
    param([string]$Relative, [string]$Pattern, [string]$Rev = '')
    $text = ''
    if ($Rev) {
        $r = Invoke-Git @('show', "${Rev}:$Relative")
        if ($r.Code -ne 0) { return '' }
        $text = $r.Out
    }
    else {
        $p = Join-Path $RepoRoot ($Relative -replace '/', '\')
        if (-not (Test-Path -LiteralPath $p)) { return '' }
        $text = [System.IO.File]::ReadAllText($p)
    }
    $m = [regex]::Match($text, $Pattern)
    if ($m.Success) { return $m.Groups[1].Value }
    return ''
}

function Copy-FromWorktree {
    # 工作区 -> <dest>\<client>\<version>，保持相对路径
    param([string]$Dest, [string[]]$Paths)

    foreach ($rel in $Paths) {
        $src = Join-Path $RepoRoot ($rel -replace '/', '\')
        if (-not (Test-Path -LiteralPath $src)) { continue }
        $dst = Join-Path $Dest ($rel -replace '/', '\')
        New-Item -ItemType Directory -Path (Split-Path -Parent $dst) -Force | Out-Null

        if ((Get-Item -LiteralPath $src).PSIsContainer) {
            $roboArgs = @($src, $dst, '/E', '/NFL', '/NDL', '/NJH', '/NJS', '/R:1', '/W:1', '/XD') + $excludeDirs + @('/XF') + $excludeFiles
            $null = & robocopy @roboArgs 2>&1
            if ($LASTEXITCODE -ge 8) { throw "robocopy 失败（exit $LASTEXITCODE）：$rel" }
        }
        else {
            Copy-Item -LiteralPath $src -Destination $dst -Force
        }
    }
}

function Copy-FromGit {
    # 某个提交 -> <dest>，保持相对路径；不在该提交里的路径自动跳过
    param([string]$Dest, [string[]]$Paths, [string]$Rev)

    $existing = @()
    foreach ($rel in $Paths) {
        $r = Invoke-Git @('cat-file', '-e', "${Rev}:$rel")
        if ($r.Code -eq 0) { $existing += $rel }
    }
    if (-not $existing) { return $false }

    New-Item -ItemType Directory -Path $Dest -Force | Out-Null
    $tmp = Join-Path $env:TEMP ('vanta-src-' + [guid]::NewGuid().ToString('N') + '.tar')
    try {
        $arch = Invoke-Git (@('archive', '--format=tar', "--output=$tmp", $Rev, '--') + $existing)
        if ($arch.Code -ne 0) { throw "git archive 失败: $($arch.Out)" }
        & tar -xf $tmp -C $Dest
        if ($LASTEXITCODE -ne 0) { throw "tar 解包失败（exit $LASTEXITCODE）" }
    }
    finally { Remove-Item $tmp -Force -ErrorAction SilentlyContinue }
    return $true
}

function Write-VersionInfo {
    param([string]$Dest, [string]$ClientName, [string]$Version, [string]$Source, [string]$Note = '')

    $files = @(Get-ChildItem -LiteralPath $Dest -Recurse -File -Force -ErrorAction SilentlyContinue)
    $bytes = ($files | Measure-Object Length -Sum).Sum
    $newest = ($files | Sort-Object LastWriteTime -Descending | Select-Object -First 1).LastWriteTime

    $lines = @(
        "VANTA 源码备份 — $ClientName $Version"
        '========================================'
        "客户端     : $ClientName"
        "版本       : $Version"
        "来源       : $Source"
        "备份时间   : $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')"
        "文件数     : $($files.Count)"
        "占用       : $([math]::Round($bytes / 1MB, 1)) MB"
    )
    if ($newest) { $lines += "最后修改   : $($newest.ToString('yyyy-MM-dd HH:mm:ss'))（发布时）" }
    if ($Note) { $lines += "说明       : $Note" }
    $lines += @(
        ''
        '未包含：构建产物（target/ node_modules/ gen/ build/ .dart_tool/ .gradle/）、'
        '        二进制（ffmpeg.exe rm*.apk *.zip *.exe）与 .git。'
        ''
        '构建入口见仓库 README.md 的「构建」章节。'
    )
    [System.IO.File]::WriteAllText((Join-Path $Dest '版本信息.txt'), ($lines -join "`r`n"), (New-Object System.Text.UTF8Encoding($true)))
}

function Get-VersionCommits {
    # 扫版本文件历史，返回 版本号 -> 该版本最后一次提交（即发布时的状态）
    param([string]$VersionFile, [string]$VersionPattern)

    $log = Invoke-Git @('log', '--format=%H', '--full-history', '--', $VersionFile)
    if ($log.Code -ne 0) { return @{} }
    $map = [ordered]@{}
    foreach ($c in ($log.Out -split "`r?`n")) {
        $c = $c.Trim()
        if (-not $c) { continue }
        $v = Read-VersionAt -Relative $VersionFile -Pattern $VersionPattern -Rev $c
        if ($v -and -not $map.Contains($v)) { $map[$v] = $c }
    }
    return $map
}

# ------------------------------------------------------------------ 空间
New-Item -ItemType Directory -Path $Destination -Force | Out-Null
$driveLetter = $Destination.Substring(0, 2).TrimEnd(':')
$free = [math]::Round((Get-PSDrive $driveLetter).Free / 1GB, 1)
if ($free -lt 2) { throw "$driveLetter 盘只剩 $free GB，先清理旧备份再继续" }

Write-Host "== 源码备份 -> $Destination"
$summary = @()

foreach ($key in $Client) {
    $spec = $clients[$key]
    $version = Read-VersionAt -Relative $spec.VersionFile -Pattern $spec.VersionPattern
    if (-not $version) { Write-Host "   [$key] 跳过：读不到版本号"; continue }

    $dest = Join-Path (Join-Path $Destination $spec.Name) $version
    if ((Test-Path -LiteralPath $dest) -and -not $Force) {
        Write-Host "   [$($spec.Name)] $version 已存在，跳过（-Force 覆盖）"
    }
    else {
        if (Test-Path -LiteralPath $dest) { Remove-Item -LiteralPath $dest -Recurse -Force }
        Copy-FromWorktree -Dest $dest -Paths $spec.Paths
        $hash = (Invoke-Git @('rev-parse', '--short', 'HEAD')).Out.Trim()
        Write-VersionInfo -Dest $dest -ClientName $spec.Name -Version $version -Source "工作区（commit $hash）" -Note '当前维护版本'
        Write-Host "   [$($spec.Name)] $version <- 工作区"
    }
    $summary += "$($spec.Name)\$version"
}

# ------------------------------------------------------------------ 历史版本
if ($History) {
    Write-Host ''
    Write-Host '== 补齐历史版本'
    $tags = @((Invoke-Git @('tag', '-l')).Out -split "`r?`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ })

    foreach ($key in $Client) {
        $spec = $clients[$key]
        $done = @{}

        # 1) 该端自己的 tag
        foreach ($t in $tags) {
            if (-not $t.StartsWith($spec.TagPrefix)) { continue }
            $v = $t.Substring($spec.TagPrefix.Length)
            if ($key -eq 'flutter' -and $v -notlike '2.*') { continue }   # android-v1.x 属于 Java 端
            if ($key -eq 'android' -and $v -like '2.*') { continue }
            $dest = Join-Path (Join-Path $Destination $spec.Name) $v
            if ((Test-Path -LiteralPath $dest) -and -not $Force) { $done[$v] = $true; continue }
            if (Copy-FromGit -Dest $dest -Paths $spec.Paths -Rev $t) {
                Write-VersionInfo -Dest $dest -ClientName $spec.Name -Version $v -Source "git tag $t" -Note '历史版本（按 tag 导出）'
                Write-Host "   [$($spec.Name)] $v <- tag $t"
                $done[$v] = $true
            }
        }

        # 2) 老版本的合并 tag（v1.4 … v2.4，Java 安卓时代）
        if ($key -eq 'android') {
            foreach ($t in $tags) {
                if ($t -notmatch '^v\d+\.\d+$') { continue }
                $v = $t.Substring(1)
                if ($done.ContainsKey($v)) { continue }
                $dest = Join-Path (Join-Path $Destination $spec.Name) $v
                if ((Test-Path -LiteralPath $dest) -and -not $Force) { continue }
                if (Copy-FromGit -Dest $dest -Paths $spec.Paths -Rev $t) {
                    Write-VersionInfo -Dest $dest -ClientName $spec.Name -Version $v -Source "git tag $t" -Note '历史版本（早期合并 tag）'
                    Write-Host "   [$($spec.Name)] $v <- tag $t"
                }
            }
        }

        # 3) 没打 tag 的版本：按版本文件历史补
        $byCommit = Get-VersionCommits -VersionFile $spec.VersionFile -VersionPattern $spec.VersionPattern
        foreach ($v in $byCommit.Keys) {
            if ($done.ContainsKey($v)) { continue }
            if ($key -eq 'flutter' -and $v -notlike '2.*') { continue }
            if ($key -eq 'android' -and $v -like '2.*') { continue }
            $dest = Join-Path (Join-Path $Destination $spec.Name) $v
            if ((Test-Path -LiteralPath $dest) -and -not $Force) { continue }
            $c = $byCommit[$v]
            if (Copy-FromGit -Dest $dest -Paths $spec.Paths -Rev $c) {
                Write-VersionInfo -Dest $dest -ClientName $spec.Name -Version $v -Source "git commit $($c.Substring(0, 7))（版本文件里最后一次是 $v）" -Note '历史版本（按版本号变更补）'
                Write-Host "   [$($spec.Name)] $v <- commit $($c.Substring(0, 7))"
            }
        }
    }
}

# ------------------------------------------------------------------ 总览
$rootReadme = Join-Path $Destination 'README-备份说明.md'
$readme = @"
# VANTA 源码备份

按「客户端 / 版本」存放，一个客户端一个目录，版本号就是子目录名（不带日期）：

``````
桌面端-Tauri\      0.2.0  0.3.0  0.4.0  0.5.0  0.6.0  0.7.0  0.8.0
安卓端-Flutter\    2.0.0  2.0.2
安卓端-Java\       1.4 … 1.11  2.0 … 2.4
桌面端-Java\       2.5
``````

- 每个版本目录内是当时的源码树，另有 ``版本信息.txt``（来源 tag/commit、文件数、构建入口）。
- 不含构建产物与二进制：``target/ node_modules/ gen/ build/ .dart_tool/ .gradle/``、``ffmpeg.exe *.apk *.zip *.exe``、``.git``。
- 新版本发布时 ``tools/publish.ps1`` 会自动把对应端的新版本备份进来（已存在则跳过）。
- 手动补：``.\tools\backup-source.ps1 -History``；只补某一端：``-Client tauri``。
"@
[System.IO.File]::WriteAllText($rootReadme, $readme, (New-Object System.Text.UTF8Encoding($true)))

Write-Host ''
Write-Host '===== 完成 ====='
foreach ($s in $summary) { Write-Host "  $s" }
Get-ChildItem -LiteralPath $Destination -Directory | Sort-Object Name | ForEach-Object {
    $vers = @(Get-ChildItem -LiteralPath $_.FullName -Directory | Sort-Object Name | ForEach-Object { $_.Name })
    $mb = [math]::Round((Get-ChildItem -LiteralPath $_.FullName -Recurse -File -Force | Measure-Object Length -Sum).Sum / 1MB, 1)
    "  {0,-16} {1,3} 个版本 {2,8} MB : {3}" -f $_.Name, $vers.Count, $mb, ($vers -join ' ')
}
