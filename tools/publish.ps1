param(
    # 要发布的端；all = 桌面 Tauri + 安卓 Flutter（android / pc 为已停止维护的 Java 版本，仅在需要补发存档时显式指定）
    [ValidateSet('tauri', 'flutter', 'android', 'pc', 'all')]
    [string[]]$Target = @('all'),

    # 跳过构建，直接用现有产物发版（补传/重发时用）
    [switch]$NoBuild,

    # 自动提交工作区改动，提交信息为 "release: <tag>"
    [switch]$Commit,

    # 允许工作区有未提交改动照常发版（默认拒绝，避免发出去的包和仓库对不上）
    [switch]$AllowDirty,

    # 自定义发版说明文件（Markdown）；不给就自动用「上次同前缀 tag..HEAD」的提交列表
    [string]$NotesFile,

    # 只打印计划，不构建、不推送、不建 release
    [switch]$DryRun,

    # 跳过源码备份（默认每次发版都会把源码备份到 D:\deepseek\VANTA\VANTA-源码）
    [switch]$NoBackup,

    # 跳过 UI 代码备份（默认每次发版都会把界面代码备份到 D:\deepseek\VANTA\VANTA-UI）
    [switch]$NoUiBackup,

    # 桌面端发版后不自动把新版本装到本机（默认静默安装到注册表里已安装的 VANTA 目录）
    [switch]$NoLocalInstall
)

# VANTA 一条命令发版：构建 -> 归档 -> 提交 -> 打 tag -> 推送 -> 建 Release -> 上传资产 -> 本机安装桌面端
#
#   .\tools\publish.ps1                       # 发两端（桌面 Tauri + 安卓 Flutter，版本号各自从各自文件读）
#   .\tools\publish.ps1 -Target tauri         # 只发桌面端
#   .\tools\publish.ps1 -Target flutter -NoBuild
#   .\tools\publish.ps1 -Commit -Target tauri # 顺手把改动提交掉再发
#   .\tools\publish.ps1 -DryRun               # 只看计划
#
# 注：android（Java 轻量版）与 pc（Java/Win7 版）已停止维护，仍可显式 -Target 发存档版本。
#
# 重复执行是安全的：tag 已存在就复用、release 已存在就复用、同名同大小的资产跳过。

$ErrorActionPreference = 'Stop'
$RepoRoot = Split-Path -Parent $PSScriptRoot
. "$PSScriptRoot\lib\github.ps1"

# 备份与归档统一放在 D:\deepseek\VANTA\ 下（安装包 / 源码 / UI / 会话记忆），工作区保持干净
$BackupHome = if ($env:VANTA_BACKUP_HOME) { $env:VANTA_BACKUP_HOME } else { 'D:\deepseek\VANTA' }
$InstallersRoot = if ($env:VANTA_INSTALLERS_DIR) { $env:VANTA_INSTALLERS_DIR } else { Join-Path $BackupHome 'VANTA-安装包' }
$SourceBackupRoot = if ($env:VANTA_SOURCE_BACKUP) { $env:VANTA_SOURCE_BACKUP } else { Join-Path $BackupHome 'VANTA-源码' }
$UiBackupRoot = if ($env:VANTA_UI_BACKUP) { $env:VANTA_UI_BACKUP } else { Join-Path $BackupHome 'VANTA-UI' }
$DevRoot = if ($env:VANTA_DEV_ROOT) { $env:VANTA_DEV_ROOT } else { 'D:\1ruanjian\vanta-dev' }

function Get-RepoFile {
    param([string]$Relative)
    $p = Join-Path $RepoRoot $Relative
    if (-not (Test-Path -LiteralPath $p)) { throw "找不到 $Relative（仓库根: $RepoRoot）" }
    return $p
}

function Read-VersionFrom {
    param([string]$Relative, [string]$Pattern)
    $text = Read-Utf8 (Get-RepoFile $Relative)
    $m = [regex]::Match($text, $Pattern)
    if (-not $m.Success) { throw "在 $Relative 里没匹配到版本号：$Pattern" }
    return $m.Groups[1].Value
}

function Get-ShortHash { (Get-FileHash -LiteralPath $args[0] -Algorithm SHA256).Hash }

function Save-Archive {
    # 把产物复制到安装包归档目录；同名同内容就跳过，同名不同内容加 hash 后缀。
    param([string]$Source, [string]$Dir, [string]$ArchiveName)

    if (-not (Test-Path -LiteralPath $Source)) { throw "产物不存在: $Source" }
    $targetDir = Join-Path $InstallersRoot $Dir
    New-Item -ItemType Directory -Path $targetDir -Force | Out-Null
    $target = Join-Path $targetDir $ArchiveName

    if (Test-Path -LiteralPath $target) {
        if ((Get-ShortHash $target) -eq (Get-ShortHash $Source)) {
            Write-Host "   归档已是最新: $ArchiveName"
            return $target
        }
        $suffix = (Get-ShortHash $Source).Substring(0, 12).ToLower()
        $target = Join-Path $targetDir ([System.IO.Path]::GetFileNameWithoutExtension($ArchiveName) + "-$suffix" + [System.IO.Path]::GetExtension($ArchiveName))
        if (Test-Path -LiteralPath $target) {
            Write-Host "   归档已存在: $(Split-Path $target -Leaf)"
            return $target
        }
    }
    Copy-Item -LiteralPath $Source -Destination $target -Force
    Write-Host "   已归档: $(Split-Path $target -Leaf)"
    return $target
}

function Invoke-TauriBuild {
    param([string]$Version)
    Get-Process vanta-desktop* -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue
    Start-Sleep -Milliseconds 800

    $env:RUSTUP_HOME = Join-Path $DevRoot 'rustup'
    $env:CARGO_HOME = Join-Path $DevRoot 'cargo'
    $env:PATH = (Join-Path $DevRoot 'cargo\bin') + ';' + $env:PATH
    $llvm = 'C:\Program Files\LLVM\bin'
    if (Test-Path $llvm) { $env:LIBCLANG_PATH = $llvm }

    Push-Location (Join-Path $RepoRoot 'pc-tauri')
    try {
        # 0.12.0 起前端是 React（ui-src/），Tauri 打包的是 ui/ 里构建好的静态产物：先构建前端
        $uiLog = Join-Path $RepoRoot 'out\ui-build-publish.log'
        $prevErr2 = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try {
            & npm --prefix ui-src run build 2>&1 | Tee-Object -FilePath $uiLog | Out-Host
            $uiCode = $LASTEXITCODE
        }
        finally { $ErrorActionPreference = $prevErr2 }
        if ($uiCode -ne 0) { throw "前端构建失败（exit $uiCode），见 out\ui-build-publish.log" }

        $log = Join-Path $RepoRoot 'out\tauri-build-publish.log'
        $prevErr = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try {
            & npx --yes '@tauri-apps/cli@^2' build 2>&1 | Tee-Object -FilePath $log | Out-Host
            $buildCode = $LASTEXITCODE
        }
        finally { $ErrorActionPreference = $prevErr }
        if ($buildCode -ne 0) { throw "Tauri 构建失败（exit $buildCode），见 out\tauri-build-publish.log" }
    }
    finally { Pop-Location }

    $src = Join-Path $RepoRoot "pc-tauri\src-tauri\target\release\bundle\nsis\VANTA_${Version}_x64-setup.exe"
    return (Save-Archive -Source $src -Dir 'Windows-Tauri' -ArchiveName "VANTA-Tauri-$Version-Setup.exe")
}

function Invoke-FlutterBuild {
    param([string]$Version)
    $flutter = Join-Path $DevRoot 'flutter324\flutter\bin\flutter.bat'
    if (-not (Test-Path $flutter)) { throw "找不到 Flutter: $flutter" }

    $env:JAVA_HOME = Join-Path $DevRoot 'jdk17\jdk-17.0.2'
    $env:GRADLE_USER_HOME = Join-Path $DevRoot 'gradle-home'
    $env:PUB_CACHE = Join-Path $DevRoot 'pub-cache'
    # 国内直连 storage.googleapis.com 取 Flutter 引擎 AAR 会被 reset，构建挂在
    # :app:checkReleaseAarMetadata；固定走 flutter-io.cn 镜像（docs/flutter-ui.md 坑 8）。
    if (-not $env:FLUTTER_STORAGE_BASE_URL) { $env:FLUTTER_STORAGE_BASE_URL = 'https://storage.flutter-io.cn' }
    if (-not $env:PUB_HOSTED_URL) { $env:PUB_HOSTED_URL = 'https://pub.flutter-io.cn' }
    $env:PATH = (Join-Path $DevRoot 'jdk17\jdk-17.0.2\bin') + ';' + (Split-Path $flutter) + ';' + $env:PATH

    # Flutter 只认 ANDROID_HOME / ANDROID_SDK_ROOT，不读 android/local.properties 里的 sdk.dir
    if (-not $env:ANDROID_HOME) {
        $sdk = Join-Path $RepoRoot 'tools\sdk'
        if (Test-Path -LiteralPath $sdk) {
            $env:ANDROID_HOME = $sdk
            $env:ANDROID_SDK_ROOT = $sdk
        }
    }
    if (-not $env:ANDROID_HOME) { throw '找不到 Android SDK：请设置 ANDROID_HOME，或把 SDK 放到 tools\sdk' }

    Push-Location (Join-Path $RepoRoot 'flutter_app')
    try {
        $log = Join-Path $RepoRoot 'out\flutter-build-publish.log'
        # flutter.bat 会往 stderr 打进度（例如 git fetch --tags 失败），Stop 偏好下会被包成
        # NativeCommandError 直接终止脚本，这里临时放宽成 Continue，只认退出码。
        $prevErr = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try {
            # 先走 --no-pub：依赖已解析时最快，也不会因为断网卡在 pub get。
            # 失败时再放开 pub 解析重试一次（首次构建或 pubspec 变更时才需要）。
            & $flutter build apk --release --no-pub 2>&1 | Tee-Object -FilePath $log | Out-Host
            $buildCode = $LASTEXITCODE
            if ($buildCode -ne 0) {
                Write-Host '   --no-pub 构建失败，重试一次并允许 pub 解析依赖' -ForegroundColor DarkYellow
                & $flutter build apk --release 2>&1 | Tee-Object -FilePath $log -Append | Out-Host
                $buildCode = $LASTEXITCODE
            }
        }
        finally { $ErrorActionPreference = $prevErr }
        if ($buildCode -ne 0) { throw "Flutter 构建失败（exit $buildCode），见 out\flutter-build-publish.log" }
    }
    finally { Pop-Location }

    $src = Join-Path $RepoRoot 'flutter_app\build\app\outputs\flutter-apk\app-release.apk'
    return (Save-Archive -Source $src -Dir '安卓-Flutter' -ArchiveName "vanta-flutter-v$Version.apk")
}

function Invoke-AndroidBuild {
    param([string]$Version)
    $env:JAVA_HOME = if (Test-Path 'D:\1ruanjian\jdk-25') { 'D:\1ruanjian\jdk-25' } else { $env:JAVA_HOME }
    $log = Join-Path $RepoRoot 'out\android-build-publish.log'
    Push-Location $RepoRoot
    try {
        & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $RepoRoot 'build.ps1') 2>&1 |
            Tee-Object -FilePath $log | Out-Host
        if ($LASTEXITCODE -ne 0) { throw "安卓 Java 构建失败（exit $LASTEXITCODE），见 out\android-build-publish.log" }
    }
    finally { Pop-Location }

    $src = Join-Path $RepoRoot "out\vanta-v$Version.apk"
    return (Save-Archive -Source $src -Dir '安卓-Java' -ArchiveName "vanta-v$Version.apk")
}

function Invoke-PcBuild {
    param([string]$Version)
    $script = Join-Path $RepoRoot 'tools\pc-installer\build-installer.ps1'
    $log = Join-Path $RepoRoot 'out\pc-build-publish.log'
    Push-Location $RepoRoot
    try {
        & powershell -NoProfile -ExecutionPolicy Bypass -File $script 2>&1 |
            Tee-Object -FilePath $log | Out-Host
        if ($LASTEXITCODE -ne 0) { throw "桌面 Java 构建失败（exit $LASTEXITCODE），见 out\pc-build-publish.log" }
    }
    finally { Pop-Location }

    $out = @()
    foreach ($flavor in 'full', 'lite') {
        $src = Join-Path $RepoRoot "out\VANTA-PC-$Version-win7-$flavor.zip"
        $out += (Save-Archive -Source $src -Dir 'Windows 7' -ArchiveName "VANTA-PC-$Version-win7-$flavor.zip")
    }
    return $out
}

function Install-LocalDesktop {
    # 每次桌面端发新版，把新版本静默安装到本机已安装的 VANTA 目录（保持本机与发布版本一致）。
    param([string]$Setup)

    if (-not (Test-Path -LiteralPath $Setup)) { Write-Host "   跳过本机安装（找不到安装包）: $Setup"; return }
    $app = Get-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*' -ErrorAction SilentlyContinue |
        Where-Object { $_.DisplayName -eq 'VANTA' } | Select-Object -First 1
    if (-not $app -or -not $app.InstallLocation) {
        Write-Host '   跳过本机安装（注册表里没有已安装的 VANTA）'
        return
    }
    $dir = $app.InstallLocation.Trim('"')
    Get-Process vanta-desktop* -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue
    Start-Sleep -Milliseconds 600
    Write-Host "   静默安装到本机: $dir"
    # NSIS 要求 /D= 是最后一个参数且不加引号；安装路径固定为 D:\1ruanjian\VANTA（无空格）
    $p = Start-Process -FilePath $Setup -ArgumentList '/S', "/D=$dir" -PassThru -Wait
    if ($p.ExitCode -ne 0) {
        Write-Host "   !! 本机安装失败（exit $($p.ExitCode)）" -ForegroundColor Red
        return
    }
    $exe = Join-Path $dir 'vanta-desktop.exe'
    if (Test-Path -LiteralPath $exe) {
        Write-Host "   本机已安装: VANTA $((Get-Item -LiteralPath $exe).VersionInfo.ProductVersion)"
    }
}

function Get-AutoNotes {
    # 自动生成更新说明：取「上一个同前缀 tag 到 HEAD」的提交标题。
    param([string]$TagPrefix, [string]$Tag, [string]$Label)

    # 按创建时间倒序取最近的一个同前缀 tag（不能用字典序：安卓 Java 与 Flutter 共用 android-v* 前缀）
    $all = @(& git -C $RepoRoot for-each-ref --sort=-creatordate --format='%(refname:short)' "refs/tags/$TagPrefix*" 2>$null)
    $prev = $all | Where-Object { $_ -and $_ -ne $Tag } | Select-Object -First 1

    if ($prev) {
        $lines = @(& git -C $RepoRoot log "$prev..HEAD" --pretty='- %s' 2>$null)
        $range = "$prev..HEAD"
    }
    else {
        $lines = @(& git -C $RepoRoot log -15 --pretty='- %s' 2>$null)
        $range = '最近 15 次提交'
    }
    $lines = $lines | Where-Object { $_ -and $_.Trim() }

    $sb = New-Object System.Text.StringBuilder
    [void]$sb.AppendLine("$Label 自动发版。")
    [void]$sb.AppendLine('')
    [void]$sb.AppendLine("## 变更（$range）")
    if ($lines.Count -eq 0) { [void]$sb.AppendLine('- 无代码变更（仅重新打包）') }
    else { foreach ($l in $lines) { [void]$sb.AppendLine($l) } }
    [void]$sb.AppendLine('')
    [void]$sb.AppendLine('完整说明见仓库 README。')
    return $sb.ToString()
}

function Get-TargetSpecs {
    param([string[]]$Keys)
    if ($Keys -contains 'all') { $Keys = @('tauri', 'flutter') }
    foreach ($k in @('android', 'pc')) {
        if ($Keys -contains $k) { Write-Host "  注意：$k 版已停止维护，本次为存档版本补发" -ForegroundColor Yellow }
    }

    $specs = @()
    if ($Keys -contains 'tauri') {
        $ver = (Read-Utf8 (Get-RepoFile 'pc-tauri\src-tauri\tauri.conf.json') | ConvertFrom-Json).version
        $specs += [pscustomobject]@{
            Key = 'tauri'; Version = $ver; Tag = "tauri-v$ver"; Label = 'VANTA 桌面端（Tauri）'
            Build = { param($v) Invoke-TauriBuild $v }
        }
    }
    if ($Keys -contains 'flutter') {
        $ver = Read-VersionFrom 'flutter_app\android\app\build.gradle' 'versionName\s+"([^"]+)"'
        $specs += [pscustomobject]@{
            Key = 'flutter'; Version = $ver; Tag = "android-v$ver"; Label = 'VANTA 安卓端（Flutter）'
            Build = { param($v) Invoke-FlutterBuild $v }
        }
    }
    if ($Keys -contains 'android') {
        $ver = Read-VersionFrom 'AndroidManifest.xml' 'android:versionName="([^"]+)"'
        $specs += [pscustomobject]@{
            Key = 'android'; Version = $ver; Tag = "android-v$ver"; Label = 'VANTA 安卓端（Java，轻量）'
            Build = { param($v) Invoke-AndroidBuild $v }
        }
    }
    if ($Keys -contains 'pc') {
        $ver = Read-VersionFrom 'pc\src\com\vanta\pc\VantaPc.java' 'static final String VERSION = "([^"]+)"'
        $specs += [pscustomobject]@{
            Key = 'pc'; Version = $ver; Tag = "pc-v$ver"; Label = 'VANTA 桌面端（Java / Win7）'
            Build = { param($v) Invoke-PcBuild $v }
        }
    }
    return $specs
}

# ------------------------------------------------------------------ 计划
$specs = Get-TargetSpecs -Keys $Target

Write-Host ''
Write-Host '===== VANTA 发版计划 ====='
foreach ($s in $specs) { Write-Host ("  {0,-9} 版本 {1,-8} tag {2}" -f $s.Key, $s.Version, $s.Tag) }
Write-Host "  归档目录: $InstallersRoot"
Write-Host "  构建: $(if ($NoBuild) { '跳过（-NoBuild）' } else { '执行' })"
Write-Host ''

if ($DryRun) { Write-Host '（-DryRun：只列计划，未做任何改动）'; return }

$token = Get-VantaToken
Write-Host "== 令牌就绪（$($token.Length) 位），仓库 $script:VantaRepo"

# ------------------------------------------------------------------ 构建 + 归档
$built = @{}
foreach ($s in $specs) {
    Write-Host ''
    Write-Host "== [$($s.Key)] $($s.Label) v$($s.Version)"
    if ($NoBuild) {
        Write-Host '   跳过构建'
        continue
    }
    $assets = & $s.Build $s.Version
    $assets = @($assets | Where-Object { $_ })
    foreach ($a in $assets) { Write-Host "   产物: $a" }
    $built[$s.Key] = $assets
}

# 已存在产物的（-NoBuild）从归档目录反查
function Get-AssetsFor {
    param($spec)
    if ($built.ContainsKey($spec.Key) -and $built[$spec.Key].Count -gt 0) { return $built[$spec.Key] }
    $map = @{
        tauri   = @('Windows-Tauri', "VANTA-Tauri-$($spec.Version)-Setup.exe")
        flutter = @('安卓-Flutter', "vanta-flutter-v$($spec.Version).apk")
        android = @('安卓-Java', "vanta-v$($spec.Version).apk")
    }
    if ($spec.Key -eq 'pc') {
        return @(
            (Join-Path $InstallersRoot "Windows 7\VANTA-PC-$($spec.Version)-win7-full.zip"),
            (Join-Path $InstallersRoot "Windows 7\VANTA-PC-$($spec.Version)-win7-lite.zip")
        )
    }
    $e = $map[$spec.Key]
    return @(Join-Path $InstallersRoot (Join-Path $e[0] $e[1]))
}

# ------------------------------------------------------------------ 提交 + tag
$tags = @($specs | ForEach-Object { $_.Tag })

$dirty = @(& git -C $RepoRoot status --porcelain 2>$null) | Where-Object { $_ -and $_.Trim() }
if ($dirty.Count -gt 0) {
    if ($Commit) {
        Write-Host ''
        Write-Host "== 提交工作区改动（$($dirty.Count) 项）"
        $add = Invoke-GitNative @('-C', $RepoRoot, 'add', '-A')
        if ($add.Code -ne 0) { throw "git add 失败：$($add.Out)" }
        $msgPath = Join-Path $env:TEMP ('vanta-commit-' + [guid]::NewGuid().ToString('N') + '.txt')
        Write-Utf8NoBom $msgPath ("release: " + ($tags -join ', ') + "`n`n自动发版提交（tools/publish.ps1）")
        # 注意：变量名不能叫 $commit —— PowerShell 变量名不区分大小写，会撞上 [switch]$Commit 参数
        $commitRes = Invoke-GitNative @('-C', $RepoRoot, 'commit', '-F', $msgPath, '--quiet')
        Remove-Item $msgPath -Force -ErrorAction SilentlyContinue
        if ($commitRes.Code -ne 0) { throw "提交失败：$($commitRes.Out)" }
        Write-Host '   已提交'
    }
    elseif (-not $AllowDirty) {
        Write-Host ''
        Write-Host '!! 工作区有未提交改动，发出去的包会和仓库对不上：'
        $dirty | Select-Object -First 10 | ForEach-Object { Write-Host "   $_" }
        throw '请先提交，或加 -Commit 让脚本自动提交，或加 -AllowDirty 强行继续'
    }
}

Write-Host ''
Write-Host '== 打 tag'
$remoteTags = @{}
foreach ($s in $specs) {
    # 先问远端：tag 已经在远端（例如上次只建了 Release，GitHub 自动打的 tag）就不再本地造一个
    # 指向新提交的同名 tag，否则 push 会因非快进而失败。
    $probe = Invoke-Gh -Path "/repos/$script:VantaRepo/git/ref/tags/$($s.Tag)" -Token $token
    if ($probe.Status -eq 200) {
        $remoteTags[$s.Tag] = $true
        Write-Host "   $($s.Tag) 远端已存在，跳过创建与推送"
        continue
    }
    if ($probe.Status -ne 404) { throw "查询远端 tag 失败（HTTP $($probe.Status)）: $($s.Tag)" }

    $exists = @(& git -C $RepoRoot tag --list $s.Tag 2>$null) | Where-Object { $_ }
    if ($exists) { Write-Host "   $($s.Tag) 本地已存在，复用"; continue }
    $tg = Invoke-GitNative @('-C', $RepoRoot, 'tag', '-a', $s.Tag, '-m', $s.Tag)
    if ($tg.Code -ne 0) { throw "打 tag 失败: $($s.Tag)（$($tg.Out)）" }
    Write-Host "   已创建 $($s.Tag)"
}

# ------------------------------------------------------------------ 源码备份
# 每做一版都留一份可读源码，万一以后要回滚/对比，不用翻构建产物。
if (-not $NoBackup) {
    Write-Host ''
    Write-Host '== 备份源码'
    $backupClients = @($specs | ForEach-Object { $_.Key })
    & (Join-Path $PSScriptRoot 'backup-source.ps1') -Client $backupClients -RepoRoot $RepoRoot
    Write-Host "   位置: $SourceBackupRoot"
}

# ------------------------------------------------------------------ UI 代码备份
# 每版单独留一份「界面」代码（不含网络/被控/Rust 后端），方便对比与回滚某一版的 UI。
if (-not $NoUiBackup) {
    Write-Host ''
    Write-Host '== 备份 UI 代码'
    $uiClients = @($specs | ForEach-Object { $_.Key })
    & (Join-Path $PSScriptRoot 'backup-ui.ps1') -Client $uiClients -RepoRoot $RepoRoot
    Write-Host "   位置: $UiBackupRoot"
}

# ------------------------------------------------------------------ 推送
Write-Host ''
Write-Host '== 推送到 GitHub'
$pushRefs = @('main') + @($specs | Where-Object { -not $remoteTags.ContainsKey($_.Tag) } | ForEach-Object { $_.Tag })
Push-VantaGit -Token $token -RefSpecs $pushRefs

# ------------------------------------------------------------------ release + 资产
Write-Host ''
foreach ($s in $specs) {
    Write-Host "== Release $($s.Tag)"
    $body = if ($NotesFile -and (Test-Path $NotesFile)) {
        Read-Utf8 (Resolve-Path $NotesFile)
    }
    else {
        Get-AutoNotes -TagPrefix ($s.Tag -replace '\d[\d.]*$', '') -Tag $s.Tag -Label $s.Label
    }

    $rel = Get-VantaRelease -Tag $s.Tag -Token $token
    if ($rel) {
        Write-Host "   已存在 release（id=$($rel.id)），复用"
    }
    else {
        $rel = New-VantaRelease -Tag $s.Tag -Name "$($s.Label) $($s.Version)" -Body $body -Token $token
        Write-Host "   已创建 release（id=$($rel.id)）"
    }

    $assets = Get-AssetsFor $s
    foreach ($a in $assets) {
        if (-not (Test-Path -LiteralPath $a)) {
            Write-Host "   跳过（产物不存在）: $a"
            continue
        }
        Send-VantaAsset -Release $rel -File $a -Token $token | Out-Null
    }
    Write-Host "   $($rel.html_url)"
}

# ------------------------------------------------------------------ 本机安装桌面端
# 用户要求：桌面端每次出新版本，本机也装上最新版（静默覆盖安装到原目录）。
$desktopSpec = @($specs | Where-Object { $_.Key -eq 'tauri' }) | Select-Object -First 1
if ($desktopSpec -and -not $NoLocalInstall) {
    Write-Host ''
    Write-Host '== 安装桌面端到本机'
    $setup = @(Get-AssetsFor $desktopSpec) | Where-Object { $_ -match 'Setup\.exe$' } | Select-Object -First 1
    Install-LocalDesktop -Setup $setup
}

Write-Host ''
Write-Host '===== 发版完成 ====='
foreach ($s in $specs) { Write-Host "  $($s.Tag)  ->  https://github.com/$script:VantaRepo/releases/tag/$($s.Tag)" }
