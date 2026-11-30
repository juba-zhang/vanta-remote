param(
    [string]$JdkHome = ''
)

# 把账号服务打进桌面端安装包：
#   1) 用 jlink 生成精简 JRE（java.base + jdk.httpserver，约 32 MB）
#   2) 复制 vanta-account.jar
#   3) 一起放进 pc-tauri/src-tauri/resources/account/，由 tauri bundle.resources 带进安装包
#
# 用法：.\tools\bundle-account.ps1            （在仓库根目录跑，之后再 tauri build）

$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$Root = Split-Path $PSScriptRoot -Parent
if (-not $JdkHome) { $JdkHome = $env:JAVA_HOME }
if (-not $JdkHome) { $JdkHome = 'D:\1ruanjian\jdk-25' }

$jlink = Join-Path $JdkHome 'bin\jlink.exe'
if (-not (Test-Path $jlink)) { throw "找不到 jlink: $jlink" }

$Jar = Join-Path $Root 'out\vanta-account.jar'
if (-not (Test-Path $Jar)) {
    throw "找不到 $Jar，先构建账号服务：javac + jar 打出 out\vanta-account.jar"
}

$ResDir = Join-Path $Root 'pc-tauri\src-tauri\resources\account'
$JreDir = Join-Path $ResDir 'jre'
Remove-Item -Recurse -Force $JreDir -ErrorAction SilentlyContinue
Remove-Item -Force (Join-Path $ResDir 'vanta-account.jar') -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $ResDir | Out-Null

Write-Host '== jlink 生成精简 JRE（java.base + jdk.httpserver）'
& $jlink --add-modules java.base,jdk.httpserver --strip-debug --no-header-files `
    --no-man-pages --compress=zip-6 --output $JreDir
if ($LASTEXITCODE -ne 0) { throw 'jlink 失败' }

Copy-Item $Jar (Join-Path $ResDir 'vanta-account.jar') -Force

# 校验：用取出来的 JRE 跑一次 jar，能打印用法才算成
$java = Join-Path $JreDir 'bin\java.exe'
$out = & $java -jar (Join-Path $ResDir 'vanta-account.jar') --help 2>&1
if ($LASTEXITCODE -ne 0 -and "$out" -notmatch '用法') {
    throw "打包后的 JRE 跑不起来 jar：$out"
}

$size = (Get-ChildItem $ResDir -Recurse | Measure-Object Length -Sum).Sum
Write-Host ("== 完成：{0}（{1} MB）" -f $ResDir, [math]::Round($size / 1MB, 1))
