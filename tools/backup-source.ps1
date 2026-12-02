<#
.SYNOPSIS
    把当前版本的源码备份到 D:\deepseek\VANTA-源码\<日期时间>_<版本>。

.DESCRIPTION
    每做一版备份一次，保留可直接打开的目录树（不含构建产物、依赖缓存和工具链）。
    排除：out/ dist/ target/ node_modules/ gen/ build/ .dart_tool/ .gradle/ .kotlin/ .idea/
          .memsearch/ tools/sdk/ tools/ffmpeg/ ffmpeg.exe *.apk
    包含：src/ res/ probe/ pc/ pc-tauri/{ui,src-tauri/src,...} flutter_app/(lib+android 源码)
          server/ tools/*.ps1 docs/ 以及 版本信息.txt（记录 commit、各端版本、文件数）。

.PARAMETER Label
    目录名里的版本标记，默认自动读取各端版本号，例如 tauri-0.8.0_android-2.0.2。

.PARAMETER Destination
    备份根目录，默认 D:\deepseek\VANTA-源码（可用环境变量 VANTA_SOURCE_BACKUP 覆盖）。

.PARAMETER WithGit
    连 .git 一起备份（多 21 MB，但能 git log / 直接切分支）。

.EXAMPLE
    .\tools\backup-source.ps1
    .\tools\backup-source.ps1 -Label v0.8.0 -WithGit
#>
param(
    [string]$Label = '',
    [string]$Destination = '',
    [string]$RepoRoot = '',
    [switch]$WithGit
)

$ErrorActionPreference = 'Stop'

if (-not $RepoRoot) { $RepoRoot = Split-Path -Parent $PSScriptRoot }
if (-not $Destination) {
    $Destination = if ($env:VANTA_SOURCE_BACKUP) { $env:VANTA_SOURCE_BACKUP } else { 'D:\deepseek\VANTA-源码' }
}
$RepoRoot = (Resolve-Path -LiteralPath $RepoRoot).Path

function Read-TextOrEmpty {
    param([string]$Path)
    if (Test-Path -LiteralPath $Path) { return [System.IO.File]::ReadAllText($Path) }
    return ''
}

function Get-VersionOf {
    param([string]$Relative, [string]$Pattern)
    $text = Read-TextOrEmpty (Join-Path $RepoRoot $Relative)
    if (-not $text) { return '' }
    $m = [regex]::Match($text, $Pattern)
    if ($m.Success) { return $m.Groups[1].Value }
    return ''
}

# ------------------------------------------------------------------ 版本标记
$versions = [ordered]@{
    tauri   = Get-VersionOf 'pc-tauri\src-tauri\tauri.conf.json' '"version"\s*:\s*"([^"]+)"'
    flutter = Get-VersionOf 'flutter_app\android\app\build.gradle' 'versionName\s+"([^"]+)"'
    android = Get-VersionOf 'AndroidManifest.xml' 'android:versionName="([^"]+)"'
    pc      = Get-VersionOf 'pc\src\com\vanta\pc\VantaPc.java' 'VERSION\s*=\s*"([^"]+)"'
}

if (-not $Label) {
    $Label = (@('tauri', 'flutter') | ForEach-Object { if ($versions[$_]) { "$_-$($versions[$_])" } }) -join '_'
    if (-not $Label) { $Label = 'vanta' }
}

$stamp = Get-Date -Format 'yyyyMMdd-HHmm'
$target = Join-Path $Destination "${stamp}_$Label"
$n = 1
while (Test-Path -LiteralPath $target) {
    $n++
    $target = Join-Path $Destination "${stamp}_$Label`_$n"
}

Write-Host "== 源码备份"
Write-Host "   来源: $RepoRoot"
Write-Host "   目标: $target"

New-Item -ItemType Directory -Path $Destination -Force | Out-Null

# 空间检查：一份源码约 250-300 MB
$drive = (Split-Path -Qualifier $Destination)
$free = [math]::Round((Get-PSDrive $drive.TrimEnd(':')).Free / 1GB, 1)
if ($free -lt 3) { throw "$drive 盘只剩 $free GB，先清理旧备份再继续" }

$excludeDirs = @(
    'out', 'dist', 'node_modules', 'target', 'gen', 'build', '.dart_tool',
    '.gradle', '.kotlin', '.idea', '.memsearch', '.git', 'sdk', 'ffmpeg', 'bin'
)
if ($WithGit) { $excludeDirs = $excludeDirs | Where-Object { $_ -ne '.git' } }

$xdArgs = @()
foreach ($d in $excludeDirs) { $xdArgs += $d }
$xffiles = @('ffmpeg.exe', '*.apk', '*.zip', '*.exe', '*.msi')

# robocopy 用非零才算失败：0/1/2/3 都是成功
$roboArgs = @($RepoRoot, $target, '/E', '/NFL', '/NDL', '/NJH', '/NJS', '/R:1', '/W:1', '/XD') + $xdArgs + @('/XF') + $xffiles
$log = & robocopy @roboArgs 2>&1
$code = $LASTEXITCODE
if ($code -ge 8) {
    throw ("robocopy 失败（exit $code）：`n" + (($log | Select-Object -Last 15) -join "`n"))
}

# ------------------------------------------------------------------ 版本信息
$gitBranch = 'unknown'; $gitCommit = 'unknown'; $gitTag = ''
try {
    $gitBranch = (& git -C $RepoRoot rev-parse --abbrev-ref HEAD 2>$null | Select-Object -First 1)
    $gitCommit = (& git -C $RepoRoot rev-parse --short HEAD 2>$null | Select-Object -First 1)
    $gitTag = (& git -C $RepoRoot describe --tags --abbrev=0 2>$null | Select-Object -First 1)
}
catch { }

$files = Get-ChildItem -LiteralPath $target -Recurse -File -Force
$bytes = ($files | Measure-Object Length -Sum).Sum
$excludedText = ($excludeDirs -join '、') + '、' + ($xffiles -join '、')

$info = @"
VANTA 源码备份
================
备份时间   : $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')
版本标记   : $Label
桌面 Tauri : $(if ($versions.tauri) { $versions.tauri } else { '-' })
安卓 Flutter: $(if ($versions.flutter) { $versions.flutter } else { '-' })
安卓 Java  : $(if ($versions.android) { $versions.android } else { '-' })   (已停止维护，存档)
桌面 Java  : $(if ($versions.pc) { $versions.pc } else { '-' })   (已停止维护，存档)

Git 分支   : $gitBranch
Git 提交   : $gitCommit
Git tag    : $(if ($gitTag) { $gitTag } else { '-' })

文件数     : $($files.Count)
占用       : $([math]::Round($bytes / 1MB, 1)) MB

未备份的内容（构建产物/依赖/工具链，可重新生成或下载）：
  $excludedText
  .git（除非用 -WithGit 备份）

怎么用：
  1. 直接看：这个目录就是仓库源码树，用编辑器打开即可。
  2. 要能提交/对比历史：在别处 git clone 仓库，再把这个目录的内容覆盖过去；
     或者本目录是用 -WithGit 备份的，直接 git status / git checkout 就能用。
  3. 构建：见 README.md 的「构建」章节（桌面 cd pc-tauri && npx @tauri-apps/cli@^2 build；
     安卓 cd flutter_app && flutter build apk --release；工具链不在备份里）。
"@
[System.IO.File]::WriteAllText((Join-Path $target '版本信息.txt'), $info, (New-Object System.Text.UTF8Encoding($true)))

Write-Host ("   完成: {0} 个文件, {1} MB" -f $files.Count, [math]::Round($bytes / 1MB, 1))
Write-Host ("   信息: " + (Join-Path $target '版本信息.txt'))

return $target
