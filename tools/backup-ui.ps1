<#
.SYNOPSIS
    按「客户端 / 版本」备份界面代码：D:\deepseek\VANTA\VANTA-UI\<客户端>\<版本>\

.DESCRIPTION
    只备份「界面」本身，不含网络 / 被控 / root / 业务逻辑，也不含 Rust 后端与构建产物：

        桌面端-Tauri  pc-tauri/ui/（构建产物：index.html + assets）+ pc-tauri/ui-src/（React 源码）
        安卓端-Flutter flutter_app/lib/ + FlutterMainActivity.kt + src/com/vanta/remote/ui/ + res/
        安卓端-Java   src/com/vanta/remote/ui/ + res/ + AndroidManifest.xml
        桌面端-Java   pc/src/com/vanta/pc/

    publish.ps1 每次发版后会自动调用（-History 除外）；手动补历史版本：
        .\tools\backup-ui.ps1 -History
        .\tools\backup-ui.ps1 -Client tauri -Force      # 重写当前版本

.PARAMETER Client
    要备份哪几端，默认 all。tauri / flutter / android / pc 可单独指定。

.PARAMETER History
    从 git tag 补齐所有历史版本（已存在的版本目录默认跳过）。

.PARAMETER Force
    目标版本目录已存在时也重写。

.PARAMETER Destination
    备份根目录，默认 D:\deepseek\VANTA\VANTA-UI（VANTA_UI_BACKUP 可覆盖）。

.PARAMETER RepoRoot
    仓库根目录，默认本脚本的上一级。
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
    $Destination = if ($env:VANTA_UI_BACKUP) { $env:VANTA_UI_BACKUP } else { 'D:\deepseek\VANTA\VANTA-UI' }
}
$RepoRoot = (Resolve-Path -LiteralPath $RepoRoot).Path

if ($Client -contains 'all') { $Client = @('tauri', 'flutter', 'android', 'pc') }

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

# ------------------------------------------------------------------ 各端定义（客户端名与已有目录保持一致）
$clients = [ordered]@{
    tauri   = @{
        Name     = '桌面端-Tauri'
        TagPrefix = 'tauri-v'
        VersionFile = 'pc-tauri/src-tauri/tauri.conf.json'
        VersionPattern = '"version"\s*:\s*"([^"]+)"'
        Paths    = @('pc-tauri/ui', 'pc-tauri/ui-src')
        Note     = @(
            '  pc-tauri/ui/index.html                Tauri 加载的页面（frontendDist）'
            '  pc-tauri/ui/assets/                   构建产物：app.js + index.css'
            '  pc-tauri/ui-src/                      0.12.0 起的前端源码（React + TS + Tailwind）'
        )
    }
    flutter = @{
        Name     = '安卓端-Flutter'
        TagPrefix = 'android-v'
        VersionFile = 'flutter_app/android/app/build.gradle'
        VersionPattern = 'versionName\s+"([^"]+)"'
        Paths    = @(
            'flutter_app/lib',
            'flutter_app/android/app/src/main/java/com/vanta/remote/ui/FlutterMainActivity.kt',
            'src/com/vanta/remote/ui',
            'res'
        )
        Note     = @(
            '  flutter_app/lib/                     Flutter 界面（main.dart、glass/、vanta_liquid_dock.dart）'
            '  .../ui/FlutterMainActivity.kt        MethodChannel 桥接'
            '  src/com/vanta/remote/ui/             原生 Activity（控制页、被控页、账号页、Ui 设计系统）'
            '  res/                                 图标与资源'
        )
    }
    android = @{
        Name     = '安卓端-Java'
        TagPrefix = 'android-v'
        VersionFile = 'AndroidManifest.xml'
        VersionPattern = 'android:versionName="([^"]+)"'
        Paths    = @('src/com/vanta/remote/ui', 'res', 'AndroidManifest.xml')
        Note     = @('  src/com/vanta/remote/ui/  原生 Java 自绘 UI', '  res/                     资源', '  AndroidManifest.xml      入口声明')
    }
    pc      = @{
        Name     = '桌面端-Java'
        TagPrefix = 'pc-v'
        VersionFile = 'pc/src/com/vanta/pc/VantaPc.java'
        VersionPattern = 'VERSION\s*=\s*"([^"]+)"'
        Paths    = @('pc/src/com/vanta/pc')
        Note     = @('  pc/src/com/vanta/pc/  Swing 自绘 UI（UuUi / VantaPc / Account*）')
    }
}

$excludeDirs = @('target', 'node_modules', 'dist', 'gen', 'build', '.dart_tool', '.gradle', '.kotlin', '.idea', '.git')
$excludeFiles = @('*.log', '*.bak', '*.bak-*')

function Read-VersionAt {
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
    param([string]$Dest, [string[]]$Paths)
    $copied = @()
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
        $copied += $rel
    }
    return $copied
}

function Copy-FromGit {
    param([string]$Dest, [string[]]$Paths, [string]$Rev)
    $existing = @()
    foreach ($rel in $Paths) {
        $r = Invoke-Git @('cat-file', '-e', "${Rev}:$rel")
        if ($r.Code -eq 0) { $existing += $rel }
    }
    if (-not $existing) { return $false }

    New-Item -ItemType Directory -Path $Dest -Force | Out-Null
    $tmp = Join-Path $env:TEMP ('vanta-ui-' + [guid]::NewGuid().ToString('N') + '.tar')
    try {
        $arch = Invoke-Git (@('archive', '--format=tar', "--output=$tmp", $Rev, '--') + $existing)
        if ($arch.Code -ne 0) { throw "git archive 失败: $($arch.Out)" }
        & tar -xf $tmp -C $Dest
        if ($LASTEXITCODE -ne 0) { throw "tar 解包失败（exit $LASTEXITCODE）" }
    }
    finally { Remove-Item $tmp -Force -ErrorAction SilentlyContinue }
    return $true
}

function Write-UiReadme {
    param($Spec, [string]$Dest, [string]$Version, [string]$Source, [string]$Note = '')

    $files = @(Get-ChildItem -LiteralPath $Dest -Recurse -File -Force -ErrorAction SilentlyContinue)
    $bytes = ($files | Measure-Object Length -Sum).Sum
    $lines = @(
        "VANTA $($Spec.Name) UI 代码 · 版本 $Version",
        '',
        '本目录内容（相对仓库根）：'
    )
    $lines += $Spec.Note
    $lines += @(
        '',
        "来源     : $Source",
        "文件数   : $($files.Count)",
        "占用     : $([math]::Round($bytes / 1KB, 1)) KB",
        "备份时间 : $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')"
    )
    if ($Note) { $lines += "说明     : $Note" }
    $tail = if ($Spec.Name -eq '桌面端-Tauri') {
        @(
            '只含界面代码与构建产物（ui/ 是 Tauri 实际加载的前端包），不含 Rust 后端。',
            '完整源码见 D:\deepseek\VANTA\VANTA-源码；实现与实测记录见 docs/desktop-ui.md。'
        )
    }
    else {
        @(
            '只含界面代码，不含 net/ host/ root/ util/ 与构建产物。',
            '完整源码见 D:\deepseek\VANTA\VANTA-源码；实现与实测记录见 docs/flutter-ui.md。'
        )
    }
    $lines += @('')
    $lines += $tail
    [System.IO.File]::WriteAllText((Join-Path $Dest 'README.txt'), ($lines -join "`r`n"), (New-Object System.Text.UTF8Encoding($true)))
}

function Update-Manifest {
    $lines = @(
        '# VANTA UI 代码备份清单',
        '',
        "- 备份时间：$(Get-Date -Format 'yyyy-MM-dd')（由 tools/backup-ui.ps1 生成）",
        "- 仓库：$RepoRoot",
        '- 口径：有 git tag 的按 tag 导出精确快照；工作区版本取自当前工作区',
        ''
    )
    $totalVers, $totalFiles, $totalBytes = 0, 0, 0
    foreach ($name in ($clients.Values | ForEach-Object { $_.Name })) {
        $root = Join-Path $Destination $name
        if (-not (Test-Path -LiteralPath $root)) { continue }
        $vers = @(Get-ChildItem -LiteralPath $root -Directory | Sort-Object { [version]($_.Name -replace '[^\d.]', '') })
        if (-not $vers) { continue }
        $lines += "## $name（$($vers.Count) 个版本）"
        $lines += ''
        $lines += '| 版本 | 文件数 | 大小 |'
        $lines += '|---|---|---|'
        $subFiles, $subBytes = 0, 0
        foreach ($v in $vers) {
            $f = @(Get-ChildItem -LiteralPath $v.FullName -Recurse -File -Force -ErrorAction SilentlyContinue)
            $b = ($f | Measure-Object Length -Sum).Sum
            $subFiles += $f.Count; $subBytes += $b
            $lines += "| $($v.Name) | $($f.Count) | $([math]::Round($b / 1KB, 1)) KB |"
        }
        $lines += ''
        $lines += "小计：$subFiles 个文件，$([math]::Round($subBytes / 1MB, 2)) MB"
        $lines += ''
        $totalVers += $vers.Count; $totalFiles += $subFiles; $totalBytes += $subBytes
    }
    $lines += '## 合计'
    $lines += ''
    $lines += "- 版本数：$totalVers"
    $lines += "- 文件数：$totalFiles"
    $lines += "- 总大小：$([math]::Round($totalBytes / 1MB, 2)) MB"
    [System.IO.File]::WriteAllText((Join-Path $Destination '清单.md'), ($lines -join "`r`n"), (New-Object System.Text.UTF8Encoding($true)))
}

# ------------------------------------------------------------------ 空间
New-Item -ItemType Directory -Path $Destination -Force | Out-Null
$driveLetter = $Destination.Substring(0, 2).TrimEnd(':')
$free = [math]::Round((Get-PSDrive $driveLetter).Free / 1GB, 1)
if ($free -lt 1) { throw "$driveLetter 盘只剩 $free GB，先清理旧备份再继续" }

Write-Host "== UI 代码备份 -> $Destination"
$summary = @()

# ------------------------------------------------------------------ 当前工作区版本
foreach ($key in $Client) {
    $spec = $clients[$key]
    $version = Read-VersionAt -Relative $spec.VersionFile -Pattern $spec.VersionPattern
    if (-not $version) { Write-Host "   [$($spec.Name)] 跳过：读不到版本号"; continue }

    $dest = Join-Path (Join-Path $Destination $spec.Name) $version
    if ((Test-Path -LiteralPath $dest) -and -not $Force) {
        Write-Host "   [$($spec.Name)] $version 已存在，跳过（-Force 覆盖）"
        $summary += "$($spec.Name)\$version"
        continue
    }
    if (Test-Path -LiteralPath $dest) { Remove-Item -LiteralPath $dest -Recurse -Force }
    $copied = Copy-FromWorktree -Dest $dest -Paths $spec.Paths
    $hash = (Invoke-Git @('rev-parse', '--short', 'HEAD')).Out.Trim()
    Write-UiReadme -Spec $spec -Dest $dest -Version $version -Source "工作区（commit $hash）"
    Write-Host "   [$($spec.Name)] $version <- 工作区（$($copied.Count) 个路径）"
    $summary += "$($spec.Name)\$version"
}

# ------------------------------------------------------------------ 历史版本（按 tag）
if ($History) {
    Write-Host ''
    Write-Host '== 按 tag 补齐历史版本'
    $tags = @((Invoke-Git @('tag', '-l')).Out -split "`r?`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ })

    foreach ($key in $Client) {
        $spec = $clients[$key]
        foreach ($t in $tags) {
            if (-not $t.StartsWith($spec.TagPrefix)) { continue }
            $v = $t.Substring($spec.TagPrefix.Length)
            if ($key -eq 'flutter' -and $v -notlike '2.*') { continue }
            if ($key -eq 'android' -and $v -like '2.*') { continue }

            $dest = Join-Path (Join-Path $Destination $spec.Name) $v
            if ((Test-Path -LiteralPath $dest) -and -not $Force) { continue }
            if (Copy-FromGit -Dest $dest -Paths $spec.Paths -Rev $t) {
                Write-UiReadme -Spec $spec -Dest $dest -Version $v -Source "git tag $t" -Note '历史版本（按 tag 导出）'
                Write-Host "   [$($spec.Name)] $v <- tag $t"
            }
        }
    }
}

Update-Manifest

Write-Host ''
Write-Host '===== 完成 ====='
foreach ($s in $summary) { Write-Host "  $s" }
Get-ChildItem -LiteralPath $Destination -Directory | Sort-Object Name | ForEach-Object {
    $vers = @(Get-ChildItem -LiteralPath $_.FullName -Directory | Sort-Object Name | ForEach-Object { $_.Name })
    if ($vers) { "  {0,-12} {1,3} 个版本 : {2}" -f $_.Name, $vers.Count, ($vers -join ' ') }
}
