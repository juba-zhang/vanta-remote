param(
    [Parameter(Mandatory=$true)][string]$Dest,
    [Parameter(Mandatory=$true)][string]$Zip
)
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [Text.Encoding]::UTF8

Write-Host "解压到: $Dest"
if (Test-Path $Dest) { Remove-Item $Dest -Recurse -Force }
New-Item -ItemType Directory -Force -Path $Dest | Out-Null
Expand-Archive -LiteralPath $Zip -DestinationPath $Dest -Force

$exe = Join-Path $Dest 'VANTA PC.exe'
if (-not (Test-Path $exe)) { throw "解压后没有找到 VANTA PC.exe（实际目录：$Dest）" }

# ---- 快捷方式（桌面 + 开始菜单）----
$ws = New-Object -ComObject WScript.Shell
$pairs = @(
    (Join-Path ([Environment]::GetFolderPath('Desktop')) 'VANTA PC.lnk'),
    (Join-Path ([Environment]::GetFolderPath('Programs')) 'VANTA PC.lnk')
)
foreach ($path in $pairs) {
    $lnk = $ws.CreateShortcut($path)
    $lnk.TargetPath = $exe
    $lnk.WorkingDirectory = $Dest
    $lnk.IconLocation = $exe
    $lnk.Description = 'VANTA 远程控制 PC 客户端'
    $lnk.Save()
}

# ---- 卸载脚本 ----
$uninstall = Join-Path $Dest 'uninstall.ps1'
$un = @"
`$ErrorActionPreference = 'SilentlyContinue'
`$dest = Split-Path -Parent `$MyInvocation.MyCommand.Path
Get-Process -Name 'VANTA PC' | ForEach-Object { `$_.Kill() }
Start-Sleep -Milliseconds 600
Remove-Item (Join-Path ([Environment]::GetFolderPath('Desktop')) 'VANTA PC.lnk') -Force
Remove-Item (Join-Path ([Environment]::GetFolderPath('Programs')) 'VANTA PC.lnk') -Force
Remove-Item 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\VANTA PC' -Recurse -Force
# 用临时 cmd 延迟删除自身目录（脚本文件正在被读，不能立即删）
`$tmp = Join-Path `$env:TEMP ('vanta-uninst-' + [guid]::NewGuid().ToString('N') + '.cmd')
`$lines = @(
  '@echo off',
  'ping -n 3 127.0.0.1 >nul',
  ('rd /s /q "' + `$dest + '"'),
  ('if exist "' + `$dest + '" ( ping -n 3 127.0.0.1 >nul & rd /s /q "' + `$dest + '" )'),
  ('del "%~f0"')
)
[System.IO.File]::WriteAllLines(`$tmp, `$lines, [System.Text.Encoding]::ASCII)
Start-Process -FilePath `$tmp -WindowStyle Hidden
"@
[System.IO.File]::WriteAllText($uninstall, $un, (New-Object Text.UTF8Encoding($true)))
$unCmd = Join-Path $Dest 'uninstall.cmd'
[System.IO.File]::WriteAllText($unCmd, "@echo off`r`nchcp 65001 >nul`r`npowershell -NoProfile -ExecutionPolicy Bypass -File `"%~dp0uninstall.ps1`"`r`n", (New-Object Text.ASCIIEncoding))

# ---- 注册表卸载项（让它在「应用和功能」里出现）----
$key = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\VANTA PC'
New-Item -Path $key -Force | Out-Null
$size = [int]((Get-ChildItem $Dest -Recurse -File | Measure-Object Length -Sum).Sum / 1024)
Set-ItemProperty -Path $key -Name DisplayName -Value 'VANTA PC'
Set-ItemProperty -Path $key -Name DisplayVersion -Value '1.6'
Set-ItemProperty -Path $key -Name Publisher -Value 'VANTA'
Set-ItemProperty -Path $key -Name InstallLocation -Value $Dest
Set-ItemProperty -Path $key -Name DisplayIcon -Value $exe
Set-ItemProperty -Path $key -Name UninstallString -Value ('powershell -NoProfile -ExecutionPolicy Bypass -File "' + $uninstall + '"')
Set-ItemProperty -Path $key -Name NoModify -Value 1 -Type DWord
Set-ItemProperty -Path $key -Name NoRepair -Value 1 -Type DWord
Set-ItemProperty -Path $key -Name EstimatedSize -Value $size -Type DWord

Write-Host "安装完成：$exe"