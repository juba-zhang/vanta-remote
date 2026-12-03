# 备份路由器上的账号服务数据到本机（唯一备份位置：D:\deepseek\服务器-备份\<日期>\）
#
# 用法：
#   .\tools\backup-server.ps1 -Note 清空前
#   $env:VANTA_ROUTER_PASS = '***'; .\tools\backup-server.ps1 -Note 部署后 -Config -Keys
#
# 规则：路由器上不保留任何备份；日期由文件夹体现，文件名不再带日期。
[CmdletBinding()]
param(
    [string]$Note = '快照',
    [string]$Destination = 'D:\deepseek\服务器-备份',
    [string]$RouterHost = '192.168.1.1',
    [string]$User = 'root',
    [string]$Password = $env:VANTA_ROUTER_PASS,
    [string]$WinScp = 'D:\1ruanjian\WinSCP\WinSCP.com',
    [switch]$Config,
    [switch]$Keys
)

$ErrorActionPreference = 'Stop'

if (-not $Password) {
    $sec = Read-Host "路由器 $RouterHost 的 $User 密码" -AsSecureString
    $ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($sec)
    try { $Password = [Runtime.InteropServices.Marshal]::PtrToStringAuto($ptr) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr) }
}
if (-not (Test-Path $WinScp)) { throw "找不到 WinSCP：$WinScp" }

$date = Get-Date -Format 'yyyy-MM-dd'
$dir = Join-Path $Destination $date
New-Item -ItemType Directory -Path $dir -Force | Out-Null

$planned = @()
$planned += @{ Remote = '/etc/vanta/account.json'; Local = (Join-Path $dir "account-$Note.json"); Desc = "账号库快照（$Note）" }
if ($Config) {
    $planned += @{ Remote = '/etc/config/vanta'; Local = (Join-Path $dir 'vanta.config.txt'); Desc = 'UCI 配置（relay_otp、端口等）' }
    $planned += @{ Remote = '/etc/init.d/vanta'; Local = (Join-Path $dir 'vanta.init.sh'); Desc = '启动脚本' }
}
if ($Keys) {
    $planned += @{ Remote = '/etc/vanta/token.key'; Local = (Join-Path $dir 'token.key'); Desc = '账号 token 签名密钥（换掉会让所有客户端掉线）' }
    $planned += @{ Remote = '/etc/vanta/relay.crt'; Local = (Join-Path $dir 'relay.crt'); Desc = '中继 TLS 证书' }
    $planned += @{ Remote = '/etc/vanta/relay.key'; Local = (Join-Path $dir 'relay.key'); Desc = '中继 TLS 私钥' }
}

$tmp = Join-Path $env:TEMP ('vanta-bk-' + [guid]::NewGuid().ToString('N').Substring(0, 8) + '.winscp')
$lines = @('option batch abort', 'option confirm off',
    "open scp://${User}:${Password}@${RouterHost}:22/ -hostkey=* -timeout=20")
foreach ($p in $planned) {
    if (Test-Path $p.Local) { Remove-Item $p.Local -Force }
    $lines += ('get "{0}" "{1}"' -f $p.Remote, $p.Local)
}
$lines += 'exit'
[System.IO.File]::WriteAllLines($tmp, $lines, (New-Object System.Text.UTF8Encoding($false)))

try {
    & $WinScp /ini=nul /script=$tmp 2>&1 | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "WinSCP 拉取失败（exit $LASTEXITCODE），检查密码/网络" }
}
finally {
    Remove-Item $tmp -Force -ErrorAction SilentlyContinue
}

# 追加到当天的 说明.md
$doc = Join-Path $dir '说明.md'
if (-not (Test-Path $doc)) {
    $head = @(
        "# $date 备份说明",
        '',
        '本文件夹由 `tools/backup-server.ps1` 生成，记录当天所有快照。',
        '',
        '| 文件 | 大小 | 是什么 |',
        '|---|---|---|'
    )
    [System.IO.File]::WriteAllLines($doc, $head, (New-Object System.Text.UTF8Encoding($false)))
}

$rows = @()
foreach ($p in $planned) {
    if (-not (Test-Path $p.Local)) { continue }
    $size = (Get-Item $p.Local).Length
    $rows += ('| `{0}` | {1:N0} B | {2} |' -f (Split-Path $p.Local -Leaf), $size, $p.Desc)
    Write-Host ("已备份 {0}（{1:N0} B）" -f (Split-Path $p.Local -Leaf), $size)
}
Add-Content -Path $doc -Value $rows -Encoding UTF8

Write-Host ""
Write-Host "目录：$dir"
Write-Host "说明：$doc"
