param(
    [string]$Base = "http://192.168.1.1:9100",
    [string]$User = "zhang",
    [string]$Pass = "test123456"
)

$ErrorActionPreference = "Stop"
$tmp = Join-Path $env:TEMP "vanta-api-test"
New-Item -ItemType Directory -Force -Path $tmp | Out-Null
$script:fail = 0

function Post($path, $obj, $token) {
    $f = Join-Path $tmp ("body-" + [guid]::NewGuid().ToString("N") + ".json")
    [IO.File]::WriteAllText($f, ($obj | ConvertTo-Json -Compress), [Text.UTF8Encoding]::new($false))
    $a = @("-sS", "--max-time", "10", "-X", "POST", "$Base$path", "-H", "Content-Type: application/json", "--data-binary", "@$f")
    if ($token) { $a += @("-H", "Authorization: Bearer $token") }
    $r = & curl.exe @a
    Remove-Item $f -Force
    return $r
}

function GetApi($path, $token) {
    $a = @("-sS", "--max-time", "10", "$Base$path")
    if ($token) { $a += @("-H", "Authorization: Bearer $token") }
    return (& curl.exe @a)
}

# 断言 code 等于期望值
function Check($name, $raw, $expectCode = 0) {
    $json = $null
    try { $json = $raw | ConvertFrom-Json } catch {}
    $code = if ($json) { $json.code } else { -1 }
    if ($code -eq $expectCode) {
        Write-Host ("[PASS] {0}" -f $name) -ForegroundColor Green
    } else {
        $script:fail++
        Write-Host ("[FAIL] {0} → 期望 code={1} 实际 {2}" -f $name, $expectCode, $raw) -ForegroundColor Red
    }
    return $json
}

Write-Host "目标: $Base`n"

Check "health" (GetApi "/api/health" $null) | Out-Null

# 首次跑返回 0，重复跑返回 409，两者都算正常
$r1 = Post "/api/register" @{ username = $User; password = $Pass } $null
$c1 = ($r1 | ConvertFrom-Json).code
if ($c1 -eq 0) {
    Write-Host "[PASS] register（新建）" -ForegroundColor Green
} elseif ($c1 -eq 409) {
    Write-Host "[PASS] register（账号已存在，409 符合预期）" -ForegroundColor Green
} else {
    $script:fail++
    Write-Host ("[FAIL] register → " + $r1) -ForegroundColor Red
}
Check "register 重复应 409" (Post "/api/register" @{ username = $User; password = $Pass } $null) 409 | Out-Null

$login = Check "login" (Post "/api/login" @{ username = $User; password = $Pass } $null) 0
$tok = $login.token
if (-not $tok) { throw "登录失败，后续无法测试" }

Check "login 错密码应 401" (Post "/api/login" @{ username = $User; password = "definitely-wrong" } $null) 401 | Out-Null
Check "无 token 调 devices 应 401" (GetApi "/api/devices" $null) 401 | Out-Null

$rep = Check "report 新建设备" (Post "/api/device/report" @{ device_id = ""; name = "接口测试设备"; os = "linux" } $tok) 0
$did = $rep.device_id
$vc = $rep.verify_code

Check "devices" (GetApi "/api/devices" $tok) 0 | Out-Null
Check "lookup 同账号免 code" (GetApi "/api/device/lookup?device_id=$did&code=" $tok) 0 | Out-Null

# 跨账号：另建一个账号，验证 code 校验
$cross = "testcross"
$rc = (Post "/api/register" @{ username = $cross; password = $Pass } $null | ConvertFrom-Json).code
if ($rc -eq 0 -or $rc -eq 409) {
    Write-Host "[PASS] register 跨账号测试号" -ForegroundColor Green
} else {
    $script:fail++
    Write-Host ("[FAIL] register 跨账号测试号 code=" + $rc) -ForegroundColor Red
}
$t2 = (Post "/api/login" @{ username = $cross; password = $Pass } $null | ConvertFrom-Json).token
Check "lookup 跨账号错 code 应 403" (GetApi "/api/device/lookup?device_id=$did&code=000000" $t2) 403 | Out-Null
Check "lookup 跨账号对 code" (GetApi "/api/device/lookup?device_id=$did&code=$vc" $t2) 0 | Out-Null
Check "rename 跨账号应 404" (Post "/api/device/rename" @{ device_id = $did; name = "偷改" } $t2) 404 | Out-Null

Check "rename 本人" (Post "/api/device/rename" @{ device_id = $did; name = "改名后" } $tok) 0 | Out-Null
Check "delete 本人" (Post "/api/device/delete" @{ device_id = $did } $tok) 0 | Out-Null
Check "delete 已删设备应 404" (Post "/api/device/delete" @{ device_id = $did } $tok) 404 | Out-Null

Write-Host ""
if ($script:fail -eq 0) { Write-Host "全部通过" -ForegroundColor Green } else { Write-Host ("失败 " + $script:fail + " 项") -ForegroundColor Red }
