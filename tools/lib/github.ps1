# VANTA GitHub 发布公共库
# 被 tools\publish.ps1 与 tools\release.ps1 dot-source。
#
# 只做三件事：拿令牌、调 REST API（一律走 curl.exe）、用临时 deploy key 推送。
# 之所以不用 Invoke-RestMethod：本机 schannel 链路会报「基础连接已经关闭」，
# 而 curl.exe 走 OpenSSL 一切正常；git 的 https 传输同样被重置，只能 SSH over 443。

$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$script:VantaRepo = 'juba-zhang/vanta-remote'
$script:VantaSshUrl = 'ssh://git@ssh.github.com:443/juba-zhang/vanta-remote.git'

function Write-Utf8NoBom {
    param([string]$Path, [string]$Text)
    $enc = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllText($Path, $Text, $enc)
}

function Read-Utf8 {
    param([string]$Path)
    return [System.IO.File]::ReadAllText($Path, [System.Text.Encoding]::UTF8)
}

function Invoke-GitNative {
    # 跑 git 并返回 @{ Code; Out }。git 会把进度/换行符警告写到 stderr，
    # 在 $ErrorActionPreference='Stop' 下会被 PowerShell 当成终止性错误，所以这里临时放宽。
    param([string[]]$GitArgs)
    $old = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $out = (& git @GitArgs 2>&1) | Out-String
        $code = $LASTEXITCODE
    }
    finally { $ErrorActionPreference = $old }
    return [pscustomobject]@{ Code = $code; Out = $out }
}

function Get-VantaToken {
    # 优先环境变量，其次 git 凭据管理器（Windows 凭据里存的 GitHub PAT）。
    if ($env:VANTA_GH_TOKEN) { return $env:VANTA_GH_TOKEN.Trim() }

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

    $tok = (($out -split "`r?`n") | Where-Object { $_ -like 'password=*' }) -replace '^password=', ''
    if (-not $tok) {
        throw '拿不到 GitHub 令牌：设置 $env:VANTA_GH_TOKEN，或先 git push 一次让凭据管理器存下 token'
    }
    return $tok.Trim()
}

function Invoke-Gh {
    # 返回 @{ Status = <int>; Data = <对象或 $null> }
    param(
        [string]$Method = 'GET',
        [string]$Path,
        [object]$Body = $null,
        [string]$Token,
        [string]$ContentType,
        [string]$UploadFile,
        [int]$TimeoutSec = 900
    )

    if ($Path -like 'https://*') { $url = $Path } else { $url = "https://api.github.com$Path" }

    $tmpOut = Join-Path $env:TEMP ('vanta-gh-' + [guid]::NewGuid().ToString('N') + '.json')
    $cargs = @('-s', '-o', $tmpOut, '-w', '%{http_code}', '--max-time', "$TimeoutSec",
        '--ssl-no-revoke',
        '-X', $Method,
        '-H', "Authorization: token $Token",
        '-H', 'Accept: application/vnd.github+json')

    try {
        if ($Body -ne $null) {
            $reqPath = $tmpOut + '.req'
            Write-Utf8NoBom $reqPath ($Body | ConvertTo-Json -Depth 8 -Compress)
            $cargs += @('-H', 'Content-Type: application/json', '--data-binary', "@$reqPath")
        }
        elseif ($UploadFile) {
            $ct = if ($ContentType) { $ContentType } else { 'application/octet-stream' }
            $cargs += @('-H', "Content-Type: $ct", '--data-binary', "@$UploadFile")
        }
        elseif ($ContentType) {
            $cargs += @('-H', "Content-Type: $ContentType")
        }

        # 本机到 api.github.com 偶尔会被重置（curl exit 56/35/52），重试几次即可。
        $raw = $null
        for ($attempt = 1; $attempt -le 4; $attempt++) {
            $raw = & curl.exe @cargs $url
            if ($LASTEXITCODE -eq 0) { break }
            if ($attempt -eq 4) { throw "curl 调用失败（exit $LASTEXITCODE，已重试 4 次）: $Method $url" }
            Write-Host "   curl 重试 $attempt/4（exit $LASTEXITCODE）"
            Start-Sleep -Seconds (2 * $attempt)
        }

        $status = 0
        [int]::TryParse(("$raw").Trim(), [ref]$status) | Out-Null

        $data = $null
        if (Test-Path $tmpOut) {
            $text = Read-Utf8 $tmpOut
            if ($text -and $text.Trim()) {
                try { $data = $text | ConvertFrom-Json } catch { $data = $text }
            }
        }
        return [pscustomobject]@{ Status = $status; Data = $data; Url = $url }
    }
    finally {
        if (Test-Path $tmpOut) { Remove-Item $tmpOut -Force -ErrorAction SilentlyContinue }
        if (Test-Path ($tmpOut + '.req')) { Remove-Item ($tmpOut + '.req') -Force -ErrorAction SilentlyContinue }
    }
}

function Get-VantaRelease {
    param([string]$Tag, [string]$Token)
    $r = Invoke-Gh -Path "/repos/$script:VantaRepo/releases/tags/$Tag" -Token $Token
    if ($r.Status -eq 200) { return $r.Data }
    if ($r.Status -eq 404) { return $null }
    throw "查询 release 失败（HTTP $($r.Status)）: $Tag"
}

function New-VantaRelease {
    param([string]$Tag, [string]$Name, [string]$Body, [string]$Token)
    $payload = @{
        tag_name         = $Tag
        name             = $Name
        body             = [string]$Body
        target_commitish = 'main'
        draft            = $false
        prerelease       = $false
    }
    $r = Invoke-Gh -Method POST -Path "/repos/$script:VantaRepo/releases" -Body $payload -Token $Token
    if ($r.Status -ne 201) { throw "创建 release 失败（HTTP $($r.Status)）: $($r.Data | ConvertTo-Json -Depth 4)" }
    return $r.Data
}

function Send-VantaAsset {
    # 已存在同名且大小一致的资产就跳过；返回 $true 表示这次真的上传了。
    param([object]$Release, [string]$File, [string]$Token, [string]$AssetName)

    if (-not (Test-Path -LiteralPath $File)) { throw "文件不存在: $File" }
    $size = (Get-Item -LiteralPath $File).Length
    if (-not $AssetName) { $AssetName = Split-Path $File -Leaf }

    $current = Get-VantaRelease -Tag $Release.tag_name -Token $Token
    if ($current) {
        $hit = $current.assets | Where-Object { $_.name -eq $AssetName }
        if ($hit -and [int64]$hit.size -eq [int64]$size -and $hit.state -eq 'uploaded') {
            Write-Host "   已有同名同大小资产，跳过: $AssetName"
            return $false
        }
        if ($hit) {
            Write-Host "   同名资产大小不同（$($hit.size) -> $size），先删除旧资产"
            $d = Invoke-Gh -Method DELETE -Path "/repos/$script:VantaRepo/releases/assets/$($hit.id)" -Token $Token
            if ($d.Status -notin @(204, 200)) { throw "删除旧资产失败（HTTP $($d.Status)）" }
        }
    }

    $mb = [math]::Round($size / 1MB, 2)
    Write-Host "   上传 $AssetName ($mb MB)"
    $url = "https://uploads.github.com/repos/$script:VantaRepo/releases/$($Release.id)/assets?name=$([uri]::EscapeDataString($AssetName))"
    $r = Invoke-Gh -Method POST -Path $url -UploadFile $File -Token $Token -ContentType 'application/octet-stream'
    if ($r.Status -ne 201) {
        $msg = if ($r.Data -is [string]) { $r.Data } else { $r.Data | ConvertTo-Json -Depth 4 }
        throw "上传失败（HTTP $($r.Status)）: $msg"
    }
    Write-Host "   ok $($r.Data.name) $($r.Data.state) $($r.Data.size) B"
    return $true
}

function Push-VantaGit {
    # 用一次性 deploy key 走 SSH 443 推送；成功或失败都会删除远端 key 与本地私钥。
    param(
        [string]$Token,
        [string[]]$RefSpecs,
        [string[]]$Branch,
        [int]$Retry = 3
    )

    # -Branch 是 -RefSpecs 的便捷别名（简单函数不会拒绝未知命名参数，会被塞进 $args，
    # 于是漏传时既不报错也不推送 —— 这里显式兜住）。
    if ($Branch) { $RefSpecs = @(@($RefSpecs) + @($Branch) | Where-Object { $_ }) }
    if (-not $RefSpecs) { throw 'Push-VantaGit 没有收到要推送的 ref（用 -RefSpecs 或 -Branch）' }

    $dir = Join-Path $env:TEMP ('vanta-deploy-' + [guid]::NewGuid().ToString('N').Substring(0, 8))
    New-Item -ItemType Directory -Path $dir -Force | Out-Null
    $keyPath = Join-Path $dir 'id_ed25519'

    # 调用方（publish.ps1 / release.ps1）会提供 $RepoRoot；单独 dot-source 本库时回落到仓库根，
    # 否则 git -C '' 会把后面的 'push' 当成目录，报 "fatal: cannot change to 'push'"。
    $repo = $RepoRoot
    if (-not $repo) { $repo = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path }

    try {
        # PowerShell 5.1 会把「空字符串实参」直接丢掉，`-N ''` 于是让 -N 吃掉了后面的
        # -C，ssh-keygen 只打用法说明、连私钥都不生成。改用 Start-Process 传原始命令行，
        # 让 C 运行时的 `-N ""` 解析成一个真正的空串（不加密码）。
        $keyArg = '-q -t ed25519 -f "' + $keyPath + '" -N "" -C vanta-deploy-temp'
        $kg = Start-Process -FilePath 'ssh-keygen' -ArgumentList $keyArg -Wait -PassThru -NoNewWindow
        if ($kg.ExitCode -ne 0) { throw "ssh-keygen 失败（exit $($kg.ExitCode)）" }
        if (-not (Test-Path $keyPath)) { throw 'ssh-keygen 失败，生成的私钥不存在' }
        if ((Read-Utf8 $keyPath) -match 'bcrypt') { throw '生成的 deploy 私钥带密码，ssh 无法免密使用' }
        $pub = (Read-Utf8 "$keyPath.pub").Trim()

        $created = Invoke-Gh -Method POST -Path "/repos/$script:VantaRepo/keys" -Token $Token `
            -Body @{ title = 'vanta-publish-temp'; key = $pub; read_only = $false }
        if ($created.Status -ne 201) { throw "添加 deploy key 失败（HTTP $($created.Status)）" }
        $keyId = $created.Data.id
        Write-Host "   临时 deploy key id=$keyId"

        try {
            # ssh 不认 Windows 反斜杠路径（会被当成转义），必须统一成正斜杠
            $keyUnix = $keyPath -replace '\\', '/'
            $dirUnix = $dir -replace '\\', '/'
            $env:GIT_SSH_COMMAND = "ssh -i $keyUnix -o IdentitiesOnly=yes -o StrictHostKeyChecking=no -o LogLevel=ERROR -o UserKnownHostsFile=$dirUnix/known_hosts -p 443"
            foreach ($ref in $RefSpecs) {
                $done = $false
                for ($i = 1; $i -le $Retry -and -not $done; $i++) {
                    Write-Host "   git push $ref （第 $i 次）"
                    # git 把正常进度也写到 stderr，而 $ErrorActionPreference='Stop' 下 PowerShell 会把
                    # native stderr 包成 NativeCommandError 直接终止脚本。临时放宽成 Continue，
                    # 用 2>&1 合并后再判断 exit code。
                    $old = $ErrorActionPreference
                    $ErrorActionPreference = 'Continue'
                    try {
                        $log = (& git -C $repo push --porcelain $script:VantaSshUrl $ref 2>&1) | Out-String
                        $code = $LASTEXITCODE
                    }
                    finally { $ErrorActionPreference = $old }

                    if ($code -eq 0) {
                        $done = $true
                        ($log -split "`r?`n") | Where-Object { $_ -and $_.Trim() -and $_ -notmatch '^To ' } |
                            ForEach-Object { Write-Host "   $_" }
                    }
                    else {
                        Write-Host "   push 失败（exit $code）"
                        (($log -split "`r?`n") | Where-Object { $_ -and $_.Trim() } | Select-Object -Last 4) |
                            ForEach-Object { Write-Host "   $_" }
                        if ($i -lt $Retry) { Start-Sleep -Seconds 3 }
                    }
                }
                if (-not $done) { throw "推送失败: $ref" }
            }
        }
        finally {
            $env:GIT_SSH_COMMAND = $null
            $del = Invoke-Gh -Method DELETE -Path "/repos/$script:VantaRepo/keys/$keyId" -Token $Token
            Write-Host "   删除临时 deploy key（HTTP $($del.Status)）"
        }
    }
    finally {
        Remove-Item $dir -Recurse -Force -ErrorAction SilentlyContinue
    }
}