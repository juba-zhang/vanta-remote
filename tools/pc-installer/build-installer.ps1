# VANTA PC —— 打 Windows 单文件安装器（.exe）
#
# 流程：jlink 精简运行时 → jpackage 生成原生启动器 → 7z 打包 → IExpress 封成单文件安装器
# 不需要管理员权限，也不依赖 WiX / Inno Setup（jpackage --type exe 才需要 WiX，这里绕开）。
#
# 用法：powershell -NoProfile -ExecutionPolicy Bypass -File tools\pc-installer\build-installer.ps1
#       可选 -Root <项目根> -Out <输出目录> -Version <版本号>

param(
    [string]$Root = '',
    [string]$Out = '',
    [string]$Version = '2.0'
)

$ErrorActionPreference = 'Stop'
if (-not $Root) { $Root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path }
if (-not $Out) { $Out = Join-Path $Root 'out' }

$jdkBin = ''
if ($env:JAVA_HOME) { $jdkBin = Join-Path $env:JAVA_HOME 'bin' }
if (-not $jdkBin -or -not (Test-Path (Join-Path $jdkBin 'jpackage.exe'))) { $jdkBin = 'D:\1ruanjian\jdk-25\bin' }
$jlink = Join-Path $jdkBin 'jlink.exe'
$jpackage = Join-Path $jdkBin 'jpackage.exe'
foreach ($t in @($jlink, $jpackage)) {
    if (-not (Test-Path $t)) { throw "缺少工具: $t（需要 JDK 17+）" }
}
$sevenZip = 'C:\Windows\System32\7z.exe'
if (-not (Test-Path $sevenZip)) { throw '缺少 7z.exe（Windows 自带）' }
$iexpress = Join-Path $env:SystemRoot 'System32\iexpress.exe'
if (-not (Test-Path $iexpress)) { throw '缺少 iexpress.exe' }

$jar = Join-Path $Out 'vanta-pc.jar'
if (-not (Test-Path $jar)) { throw "找不到 $jar，请先运行 build.ps1 -Pc" }

$pkg = Join-Path $Out 'pcpkg'
if (Test-Path $pkg) { Remove-Item $pkg -Recurse -Force }
New-Item -ItemType Directory -Force -Path (Join-Path $pkg 'input'), (Join-Path $pkg 'setup') | Out-Null
Copy-Item $jar (Join-Path $pkg 'input\vanta-pc.jar') -Force

Write-Host '== 1/5 生成图标 (ICO)' -ForegroundColor Cyan
$pngPath = Join-Path $Root 'res\mipmap-xxxhdpi\ic_launcher.png'
if (-not (Test-Path $pngPath)) { throw "缺少图标: $pngPath" }
$png = [System.IO.File]::ReadAllBytes($pngPath)
$ms = New-Object System.IO.MemoryStream
$bw = New-Object System.IO.BinaryWriter($ms)
$bw.Write([UInt16]0); $bw.Write([UInt16]1); $bw.Write([UInt16]1)
$bw.Write([byte]192); $bw.Write([byte]192); $bw.Write([byte]0); $bw.Write([byte]0)
$bw.Write([UInt16]1); $bw.Write([UInt16]32)
$bw.Write([UInt32]$png.Length); $bw.Write([UInt32]22)
$bw.Write($png); $bw.Flush()
[System.IO.File]::WriteAllBytes((Join-Path $pkg 'vanta.ico'), $ms.ToArray())
$bw.Close()

Write-Host '== 2/5 jlink 精简运行时' -ForegroundColor Cyan
& $jlink --add-modules java.base,java.desktop,java.datatransfer,java.logging,java.xml,jdk.crypto.ec,jdk.unsupported `
    --strip-debug --no-header-files --no-man-pages --compress=zip-6 `
    --output (Join-Path $pkg 'runtime')
if ($LASTEXITCODE -ne 0) { throw 'jlink 失败' }

# 可选：把 ffmpeg.exe 一起打进去（有的话），没有则 PC 端自动回退 JPEG 直传
$ffSrc = Join-Path $Root 'tools\ffmpeg\ffmpeg.exe'
if (Test-Path $ffSrc) {
    Copy-Item $ffSrc (Join-Path $pkg 'input\ffmpeg.exe') -Force
    $ffSize = [math]::Round((Get-Item $ffSrc).Length / 1MB, 1)
    Write-Host "  含 ffmpeg.exe（$ffSize MB）：桌面端可解 H.264/H.265" -ForegroundColor DarkGray
} else {
    Write-Host "  未找到 tools\ffmpeg\ffmpeg.exe：安装包不含解码器，PC 端走 JPEG 直传" -ForegroundColor DarkYellow
}
Write-Host '== 3/5 jpackage 生成原生启动器' -ForegroundColor Cyan
& $jpackage --type app-image --name 'VANTA PC' --app-version $Version --vendor 'VANTA' `
    --description 'VANTA 远程控制 PC 客户端' `
    --input (Join-Path $pkg 'input') --main-jar 'vanta-pc.jar' --main-class 'com.vanta.pc.VantaPc' `
    --icon (Join-Path $pkg 'vanta.ico') --runtime-image (Join-Path $pkg 'runtime') `
    --java-options '-Xmx512m' --dest (Join-Path $pkg 'app')
if ($LASTEXITCODE -ne 0) { throw 'jpackage 失败' }

Write-Host '== 4/5 打包 payload.zip' -ForegroundColor Cyan
Push-Location (Join-Path $pkg 'app\VANTA PC')
& $sevenZip a -tzip -mx=5 (Join-Path $pkg 'setup\payload.zip') '.\*' -r | Out-Null
Pop-Location
$payload = Join-Path $pkg 'setup\payload.zip'
if (-not (Test-Path $payload)) { throw 'payload.zip 生成失败' }

Copy-Item (Join-Path $PSScriptRoot 'install.ps1') (Join-Path $pkg 'setup\install.ps1') -Force
Copy-Item (Join-Path $PSScriptRoot 'setup.cmd') (Join-Path $pkg 'setup\setup.cmd') -Force
[System.IO.File]::WriteAllText(
    (Join-Path $pkg 'setup\install.ps1'),
    [System.IO.File]::ReadAllText((Join-Path $PSScriptRoot 'install.ps1'), [System.Text.Encoding]::UTF8),
    (New-Object System.Text.UTF8Encoding($true)))

Write-Host '== 5/5 IExpress 封装成单文件安装器' -ForegroundColor Cyan
$targetExe = Join-Path $Out ("VANTA-PC-$Version-Setup.exe")
$sedLines = @(
    '[Version]',
    'Class=IEXPRESS',
    'SEDVersion=3',
    '[Options]',
    'PackagePurpose=InstallApp',
    'ShowInstallProgramWindow=1',
    'HideExtractAnimation=0',
    'UseLongFileName=1',
    'InsideCompressed=0',
    'CAB_FixedSize=0',
    'CAB_ResvCodeSigning=0',
    'RebootMode=N',
    'InstallPrompt=',
    'DisplayLicense=',
    'FinishMessage=',
    "TargetName=$targetExe",
    'FriendlyName=VANTA PC Setup',
    'AppLaunched=cmd /c setup.cmd',
    'PostInstallCmd=<None>',
    'AdminQuietInstCmd=',
    'UserQuietInstCmd=',
    'SourceFiles=SourceFiles',
    '[Strings]',
    'FILE0="payload.zip"',
    'FILE1="setup.cmd"',
    'FILE2="install.ps1"',
    '[SourceFiles]',
    "SourceFiles0=$(Join-Path $pkg 'setup')\",
    '[SourceFiles0]',
    '%FILE0%=',
    '%FILE1%=',
    '%FILE2%='
)
$sedPath = Join-Path $pkg 'vanta.sed'
[System.IO.File]::WriteAllLines($sedPath, $sedLines, (New-Object System.Text.UnicodeEncoding($false, $false)))
if (Test-Path $targetExe) { Remove-Item $targetExe -Force }
& $iexpress /N /Q $sedPath | Out-Null
Start-Sleep -Seconds 8
if (-not (Test-Path $targetExe)) { throw "IExpress 未生成安装器: $targetExe" }

$archiveScript = Join-Path $Root 'tools\archive-installers.ps1'
if (-not (Test-Path -LiteralPath $archiveScript -PathType Leaf)) { throw "安装包归档脚本不存在：$archiveScript" }
$archivedInstallers = @(& $archiveScript -Files $targetExe)
if ($archivedInstallers.Count -ne 1 -or -not (Test-Path -LiteralPath $archivedInstallers[0] -PathType Leaf)) {
    throw '安装器生成成功，但归档失败'
}
Write-Host "已归档: $($archivedInstallers[0])" -ForegroundColor Green

$size = [math]::Round((Get-Item $targetExe).Length / 1MB, 1)
Write-Host ""
Write-Host "安装器: $targetExe  ($size MB)" -ForegroundColor Green
Write-Host "安装位置: %LOCALAPPDATA%\Programs\VANTA PC"
Write-Host "特性: 桌面 + 开始菜单快捷方式，可从「应用和功能」卸载"
