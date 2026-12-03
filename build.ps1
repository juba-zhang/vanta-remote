param(
    [switch]$Clean,
    [switch]$Probe,
    [switch]$Relay,
    [switch]$Pc,
    [switch]$Installer,
    [string]$SdkRoot = '',
    [string]$JdkHome = ''
)

# 飞鱼遥控 —— 手工构建脚本（不依赖 Gradle / Android Studio）
# 流程：aapt2 编译资源 -> aapt2 link 出壳 -> javac -> d8 -> 塞 dex -> zipalign -> apksigner
#
# 可用参数 / 环境变量：
#   -SdkRoot (ANDROID_HOME / ANDROID_SDK_ROOT)  Android SDK 路径，默认本项目 tools\sdk
#   -JdkHome (JAVA_HOME)                        JDK 路径
#
# ⚠ 已停止维护：安卓原生层 2026-12 整体迁移到 Kotlin（src 下已无 .java），
#   本脚本对应的 Java 版（安卓 1.10 / 1.11）只能从 git tag `android-v1.11` 检出后构建。
#   当前主线构建：cd flutter_app; flutter build apk --release

Write-Host ''
Write-Host ' 安卓端 Java 版已停止维护（最后一版 1.11），src 下已无 .java 文件。' -ForegroundColor Yellow
Write-Host ' 源码存档： git tag android-v1.11  ->  git archive android-v1.11 | tar -x' -ForegroundColor Yellow
Write-Host ' 当前主线： cd flutter_app; flutter build apk --release' -ForegroundColor Yellow
Write-Host ''
exit 1

$ErrorActionPreference = 'Continue'

try {
    [Console]::OutputEncoding = [System.Text.Encoding]::UTF8
    $OutputEncoding = [System.Text.Encoding]::UTF8
} catch { }

$Root = $PSScriptRoot

if (-not $SdkRoot) { $SdkRoot = $env:ANDROID_HOME }
if (-not $SdkRoot) { $SdkRoot = $env:ANDROID_SDK_ROOT }
if (-not $SdkRoot) { $SdkRoot = Join-Path $Root 'tools\sdk' }

if (-not $JdkHome) { $JdkHome = $env:JAVA_HOME }
if (-not $JdkHome) { $JdkHome = 'D:\1ruanjian\jdk-25' }

$Sdk = $SdkRoot
$BuildTools = Join-Path $Sdk 'build-tools\35.0.0'
$AndroidJar = Join-Path $Sdk 'platforms\android-35\android.jar'
$JavaHome = $JdkHome

$env:JAVA_HOME = $JavaHome
$env:PATH = "$JavaHome\bin;$BuildTools;$env:PATH"

foreach ($p in @($AndroidJar, (Join-Path $BuildTools 'aapt2.exe'), (Join-Path $BuildTools 'd8.bat'))) {
    if (-not (Test-Path $p)) { throw "缺少构建组件: $p" }
}

$Out = Join-Path $Root 'out'
$Gen = Join-Path $Out 'gen'
$Cls = Join-Path $Out 'classes'
$DexDir = Join-Path $Out 'dex'
$ResZip = Join-Path $Out 'res.zip'
$Unsigned = Join-Path $Out 'app-unsigned.apk'
$Aligned = Join-Path $Out 'app-aligned.apk'
$Keystore = Join-Path $Root 'tools\debug.keystore'
# 安卓端版本号：独立于桌面端（桌面端版本在 pc/src/com/vanta/pc/VantaPc.java 的 VERSION）
$Version = '1.11'
$FinalApk = Join-Path $Out ("vanta-v" + $Version + ".apk")

function Step($msg) { Write-Host "`n== $msg" -ForegroundColor Cyan }

if ($Clean) {
    foreach ($d in @($Out, $Gen)) { if (Test-Path $d) { Remove-Item $d -Recurse -Force } }
}
New-Item -ItemType Directory -Force -Path $Gen, $Cls, $DexDir | Out-Null

# ---------------------------------------------------------------- 1. 资源
Step '1/7 aapt2 编译资源'
$resDir = Join-Path $Root 'res'
if (-not (Test-Path $resDir)) { throw '缺少 res 目录' }
& (Join-Path $BuildTools 'aapt2.exe') compile --dir $resDir -o $ResZip
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile 失败' }

Step '2/7 aapt2 链接生成 APK 壳 + R.java'
& (Join-Path $BuildTools 'aapt2.exe') link `
    -o $Unsigned `
    -I $AndroidJar `
    --manifest (Join-Path $Root 'AndroidManifest.xml') `
    --java $Gen `
    --min-sdk-version 24 `
    --target-sdk-version 34 `
    --version-code 14 `
    --version-name 1.11 `
    --auto-add-overlay `
    $ResZip
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link 失败' }
$RJava = Join-Path $Gen 'com\vanta\remote\R.java'
if (-not (Test-Path $RJava)) { throw "没有生成 R.java: $RJava" }

# ---------------------------------------------------------------- 2. javac
Step '3/7 javac 编译 Java'
$sources = @()
$sources += (Get-ChildItem -Path (Join-Path $Root 'src') -Recurse -Filter *.java | ForEach-Object { $_.FullName })
$sources += $RJava
$argFile = Join-Path $Out 'sources.txt'
($sources | ForEach-Object { '"' + ($_ -replace '\\', '\\') + '"' }) | Set-Content -Encoding ASCII $argFile

$javacOk = $false
# JDK 25 已不支持 -source 8，优先尝试老写法（Android 常用的 bootclasspath 方式）
$baseArgs = @('-nowarn', '-encoding', 'UTF-8', '-d', $Cls)
$attempts = @(
    @('-source', '8', '-target', '8', '-bootclasspath', $AndroidJar),
    @('--release', '11', '-classpath', $AndroidJar),
    @('--release', '17', '-classpath', $AndroidJar)
)
foreach ($a in $attempts) {
    Write-Host ("   javac " + ($a -join ' '))
    & javac @baseArgs @a "@$argFile" 2>&1 | ForEach-Object { Write-Host $_ }
    if ($LASTEXITCODE -eq 0) { $javacOk = $true; Write-Host "   -> OK ($($a -join ' '))"; break }
    Get-ChildItem $Cls -Recurse -Filter *.class -ErrorAction SilentlyContinue | Remove-Item -Force
}
if (-not $javacOk) { throw 'javac 编译失败' }

# ---------------------------------------------------------------- 3. d8
Step '4/7 d8 生成 classes.dex'
$classJar = Join-Path $Out 'classes.jar'
if (Test-Path $classJar) { Remove-Item $classJar -Force }
& jar cf $classJar -C $Cls .
if ($LASTEXITCODE -ne 0) { throw '打包 classes.jar 失败' }
& (Join-Path $BuildTools 'd8.bat') --release --min-api 24 --lib $AndroidJar --output $DexDir $classJar 2>&1 |
    ForEach-Object { Write-Host $_ }
if ($LASTEXITCODE -ne 0) { throw 'd8 失败' }
$dexFile = Join-Path $DexDir 'classes.dex'
if (-not (Test-Path $dexFile)) { throw "d8 未产出 classes.dex" }

# ---------------------------------------------------------------- 4. 组装 apk
Step '5/7 把 classes.dex 写入 APK'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open($Unsigned, 'Update')
try {
    $existing = $zip.GetEntry('classes.dex')
    if ($existing) { $existing.Delete() }
    [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
        $zip, $dexFile, 'classes.dex', [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
} finally {
    $zip.Dispose()
}

Step '6/7 zipalign'
if (Test-Path $Aligned) { Remove-Item $Aligned -Force }
& (Join-Path $BuildTools 'zipalign.exe') -p -f 4 $Unsigned $Aligned
if ($LASTEXITCODE -ne 0) { throw 'zipalign 失败' }

Step '7/7 签名'
if (-not (Test-Path $Keystore)) {
    Write-Host '   生成调试签名证书…'
    & keytool -genkeypair -keystore $Keystore -alias feiyu -keyalg RSA -keysize 2048 `
        -validity 10000 -storepass feiyu123 -keypass feiyu123 `
        -dname 'CN=Feiyu Remote, OU=Dev, O=Feiyu, L=CN, S=CN, C=CN' 2>&1 |
        ForEach-Object { Write-Host $_ }
    if ($LASTEXITCODE -ne 0) { throw 'keytool 生成签名失败' }
}
if (Test-Path $FinalApk) { Remove-Item $FinalApk -Force }
& (Join-Path $BuildTools 'apksigner.bat') sign `
    --ks $Keystore --ks-key-alias feiyu `
    --ks-pass pass:feiyu123 --key-pass pass:feiyu123 `
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true `
    --out $FinalApk $Aligned
if ($LASTEXITCODE -ne 0) { throw 'apksigner 失败' }

Step '校验'
& (Join-Path $BuildTools 'apksigner.bat') verify --print-certs $FinalApk 2>&1 | Select-Object -First 6 |
    ForEach-Object { Write-Host $_ }
if ($LASTEXITCODE -ne 0) { throw 'APK 签名校验失败' }

$archivedApks = @(& (Join-Path $Root 'tools\archive-installers.ps1') -Files $FinalApk)
if ($archivedApks.Count -ne 1 -or -not (Test-Path -LiteralPath $archivedApks[0] -PathType Leaf)) {
    throw 'APK 归档失败'
}
Write-Host "已归档: $($archivedApks[0])" -ForegroundColor Green

$size = [math]::Round((Get-Item $FinalApk).Length / 1KB, 1)
Write-Host "`n构建成功: $FinalApk ($size KB)" -ForegroundColor Green
Write-Host "安装: adb install -r `"$FinalApk`"" -ForegroundColor Green

# ---------------------------------------------------------------- 可选：公网中继服务器
if ($Relay) {
    Step '附加：构建公网中继服务器 (vanta-relay.jar)'
    $relayOut = Join-Path $Out 'relay'
    if (Test-Path $relayOut) { Remove-Item $relayOut -Recurse -Force }
    New-Item -ItemType Directory -Force -Path $relayOut | Out-Null
    & javac -nowarn -encoding UTF-8 -source 8 -target 8 -d $relayOut (Join-Path $Root 'tools\relay\VantaRelay.java') 2>&1 |
        ForEach-Object { Write-Host $_ }
    if ($LASTEXITCODE -ne 0) { throw '中继编译失败' }
    $relayJar = Join-Path $Out 'vanta-relay.jar'
    if (Test-Path $relayJar) { Remove-Item $relayJar -Force }
    & jar cfe $relayJar VantaRelay -C $relayOut . 2>&1 | ForEach-Object { Write-Host $_ }
    if ($LASTEXITCODE -ne 0) { throw "中继 jar 打包失败（文件可能被正在运行的中继进程占用）: $relayJar" }
    Write-Host "中继: $relayJar" -ForegroundColor Green
    Write-Host "启动: java -jar `"$relayJar`" --port 9000 --tls-auto" -ForegroundColor Green
}

# ---------------------------------------------------------------- 可选：root 探针 jar
if ($Probe) {
    Step '附加：构建 root 注入/抓屏探针 (vanta-probe.jar)'
    $probeOut = Join-Path $Out 'probe'
    if (Test-Path $probeOut) { Remove-Item $probeOut -Recurse -Force }
    New-Item -ItemType Directory -Force -Path "$probeOut\classes", "$probeOut\dex" | Out-Null

    $probeSrc = Join-Path $Root 'probe\src'
    $probeFiles = @()
    $probeFiles += (Get-ChildItem -Path $probeSrc -Recurse -Filter *.java | ForEach-Object { $_.FullName })
    $probeFiles += (Get-ChildItem -Path (Join-Path $Root 'src\com\vanta\remote\net') -Filter *.java | ForEach-Object { $_.FullName })
    $probeFiles += (Join-Path $Root 'src\com\vanta\remote\host\NalParser.java')
    $probeFiles += (Join-Path $Root 'src\com\vanta\remote\host\SpsParser.java')
    $probeFiles += (Join-Path $Root 'src\com\vanta\remote\host\Capturer.java')
    $probeFiles += (Join-Path $Root 'src\com\vanta\remote\root\InputInject.java')
    $probeFiles += (Join-Path $Root 'src\com\vanta\remote\root\ActivityThreadHolder.java')
    $probeFiles += (Join-Path $Root 'src\com\vanta\remote\root\ScreenEncoder.java')
    $probeFiles += (Join-Path $Root 'src\com\vanta\remote\root\AudioEncoder.java')
    $probeFiles += (Join-Path $Root 'src\com\vanta\remote\root\FileOps.java')

    $pArgFile = Join-Path $probeOut 'sources.txt'
    ($probeFiles | ForEach-Object { '"' + ($_ -replace '\\', '\\') + '"' }) | Set-Content -Encoding ASCII $pArgFile
    & javac -nowarn -encoding UTF-8 -d "$probeOut\classes" --release 11 -classpath $AndroidJar "@$pArgFile" 2>&1 |
        ForEach-Object { Write-Host $_ }
    if ($LASTEXITCODE -ne 0) { throw '探针 javac 失败' }
    & jar cf "$probeOut\probe-classes.jar" -C "$probeOut\classes" .
    & (Join-Path $BuildTools 'd8.bat') --release --min-api 24 --lib $AndroidJar --output "$probeOut\dex" "$probeOut\probe-classes.jar" 2>&1 |
        ForEach-Object { Write-Host $_ }
    if ($LASTEXITCODE -ne 0) { throw '探针 d8 失败' }
    $probeJar = Join-Path $Out 'vanta-probe.jar'
    if (Test-Path $probeJar) { Remove-Item $probeJar -Force }
    & jar cf $probeJar -C "$probeOut\dex" . 2>&1 | ForEach-Object { Write-Host $_ }
    if ($LASTEXITCODE -ne 0) { throw "探针 jar 打包失败: $probeJar" }
    Write-Host "探针: $probeJar" -ForegroundColor Green
}
# ---------------------------------------------------------------- 可选：PC 桌面客户端
if ($Pc) {
    Step '附加：构建 PC 桌面客户端 (vanta-pc.jar)'
    $pcOut = Join-Path $Out 'pc'
    if (Test-Path $pcOut) { Remove-Item $pcOut -Recurse -Force }
    New-Item -ItemType Directory -Force -Path "$pcOut\classes" | Out-Null

    $pcFiles = @()
    $pcFiles += (Get-ChildItem -Path (Join-Path $Root 'src\com\vanta\remote\net') -Filter *.java | ForEach-Object { $_.FullName })
    $pcFiles += (Get-ChildItem -Path (Join-Path $Root 'pc\src') -Recurse -Filter *.java | ForEach-Object { $_.FullName })

    $pcArgFile = Join-Path $pcOut 'sources.txt'
    ($pcFiles | ForEach-Object { '"' + ($_ -replace '\\', '\\') + '"' }) | Set-Content -Encoding ASCII $pcArgFile
    & javac -nowarn -encoding UTF-8 -d "$pcOut\classes" "@$pcArgFile" 2>&1 | ForEach-Object { Write-Host $_ }
    if ($LASTEXITCODE -ne 0) { throw 'PC javac 失败' }

    $pcJar = Join-Path $Out 'vanta-pc.jar'
    if (Test-Path $pcJar) { Remove-Item $pcJar -Force }
    & jar cfe $pcJar com.vanta.pc.VantaPc -C "$pcOut\classes" . -C (Join-Path $Root 'pc\resources') . 2>&1 | ForEach-Object { Write-Host $_ }
    if ($LASTEXITCODE -ne 0) { throw "PC jar 打包失败: $pcJar" }
    Write-Host "PC 客户端: $pcJar" -ForegroundColor Green
    Write-Host '运行: java -jar "' -NoNewline -ForegroundColor Gray; Write-Host $pcJar -NoNewline; Write-Host '"'
}
# ---------------------------------------------------------------- 可选：Windows 单文件安装器
if ($Installer) {
    Step '附加：打包 Windows 安装器 (.exe)'
    & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $Root 'tools\pc-installer\build-installer.ps1') -Root $Root -Out $Out
    if ($LASTEXITCODE -ne 0) { throw '安装器打包失败' }
}
