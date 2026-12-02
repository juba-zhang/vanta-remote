# 校验所有 PowerShell 脚本是 UTF-8 带 BOM
# 原因：Windows PowerShell 5.1 读无 BOM 的 UTF-8 中文脚本会按 GBK 解析，
# 报「字符串缺少终止符」；用编辑器/工具改写脚本后 BOM 容易丢失。
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path

$files = @()
$files += Get-ChildItem -LiteralPath (Join-Path $root 'tools') -Filter *.ps1 -File -Recurse |
    Where-Object { $_.FullName -notmatch '\\sdk\\' }
$buildPs1 = Join-Path $root 'build.ps1'
if (Test-Path -LiteralPath $buildPs1) { $files += Get-Item -LiteralPath $buildPs1 }

$bad = @()
foreach ($f in $files) {
    $bytes = [System.IO.File]::ReadAllBytes($f.FullName)
    $hasBom = ($bytes.Length -ge 3 -and $bytes[0] -eq 0xEF -and $bytes[1] -eq 0xBB -and $bytes[2] -eq 0xBF)
    if (-not $hasBom) { $bad += $f.FullName }
    $errs = $null
    [void][System.Management.Automation.Language.Parser]::ParseFile($f.FullName, [ref]$null, [ref]$errs)
    if ($errs -and $errs.Count -gt 0) {
        $bad += $f.FullName
        Write-Host ("解析错误 {0}: {1}" -f $f.Name, $errs[0].Message) -ForegroundColor Red
    }
}

if ($bad.Count -gt 0) {
    Write-Host ("有 {0} 个脚本缺少 BOM 或无法解析：" -f $bad.Count) -ForegroundColor Red
    $bad | Sort-Object -Unique | ForEach-Object { Write-Host ('  ' + $_.Replace($root + '\', '')) }
    exit 1
}

Write-Host ("OK: {0} 个 PowerShell 脚本均为 UTF-8 带 BOM 且可解析" -f $files.Count) -ForegroundColor Green
