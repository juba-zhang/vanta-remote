param(
    [Parameter(Mandatory = $true)][string]$Tag,
    [string]$Name = $Tag,
    [string]$BodyFile,
    [string[]]$Assets = @()
)

# 建 GitHub Release 并上传产物。
# 令牌来源：环境变量 VANTA_GH_TOKEN，否则用 git 已保存的凭据（凭据管理器里的 GitHub token）。
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$Repo = 'juba-zhang/vanta-remote'

function Get-GitHubToken {
    if ($env:VANTA_GH_TOKEN) { return $env:VANTA_GH_TOKEN }
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = 'git'
    $psi.Arguments = 'credential fill'
    $psi.RedirectStandardInput = $true
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.UseShellExecute = $false
    $p = [System.Diagnostics.Process]::Start($psi)
    $p.StandardInput.WriteLine('protocol=https')
    $p.StandardInput.WriteLine('host=github.com')
    $p.StandardInput.WriteLine('')
    $p.StandardInput.Close()
    $out = $p.StandardOutput.ReadToEnd()
    $p.WaitForExit(15000) | Out-Null
    $tok = (($out -split "`r?`n") | Where-Object { $_ -like 'password=*' }) -replace 'password=', ''
    if (-not $tok) { throw '拿不到 GitHub 令牌：设置 $env:VANTA_GH_TOKEN，或先 git push 让凭据管理器存一次' }
    return $tok
}

$token = Get-GitHubToken
$headers = @{ Authorization = "token $token"; 'User-Agent' = 'vanta-release' }

$body = ''
if ($BodyFile -and (Test-Path $BodyFile)) {
    $body = Get-Content -Raw -Encoding UTF8 $BodyFile
}

Write-Host "== 创建 release $Tag"
$json = @{
    tag_name         = $Tag
    name             = $Name
    body             = [string]$body
    target_commitish = 'main'
    draft            = $false
    prerelease       = $false
} | ConvertTo-Json -Depth 4

$rel = $null
try {
    $rel = Invoke-RestMethod -Uri "https://api.github.com/repos/$Repo/releases/tags/$Tag" -Headers $headers
    Write-Host "   该 tag 已有 release，直接复用"
} catch {
    $rel = $null
}
if (-not $rel) {
    $rel = Invoke-RestMethod -Method Post -Uri "https://api.github.com/repos/$Repo/releases" `
        -Headers $headers -ContentType 'application/json; charset=utf-8' `
        -Body ([System.Text.Encoding]::UTF8.GetBytes($json))
}
Write-Host "   id=$($rel.id)  $($rel.html_url)"

$existing = @{}
foreach ($a in $rel.assets) { $existing[$a.name] = $true }

foreach ($f in $Assets) {
    if (-not (Test-Path $f)) { Write-Host "   跳过（不存在）: $f"; continue }
    $name = Split-Path $f -Leaf
    if ($existing.ContainsKey($name)) { Write-Host "   已存在，跳过: $name"; continue }
    $mb = [math]::Round((Get-Item $f).Length / 1MB, 2)
    Write-Host "== 上传 $name ($mb MB)"
    $url = "https://uploads.github.com/repos/$Repo/releases/$($rel.id)/assets?name=$([uri]::EscapeDataString($name))"
    $up = Invoke-RestMethod -Method Post -Uri $url -Headers $headers `
        -ContentType 'application/octet-stream' -InFile $f -TimeoutSec 900
    Write-Host "   ok $($up.name) $($up.state)"
}

Write-Host "== 完成: $($rel.html_url)"
