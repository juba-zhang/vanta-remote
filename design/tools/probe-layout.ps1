#             headless Edge + CDP          Runtime.evaluate    
#    powershell -NoProfile -ExecutionPolicy Bypass -File design\tools\probe-layout.ps1 [-Url http://127.0.0.1:5199] [-Pages dashboard,devices]
param(
  [string]$Url = 'http://127.0.0.1:5199',
  [string]$Edge = 'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe',
  [string[]]$Pages = @('dashboard', 'devices', 'assist', 'workspace', 'files', 'settings'),
  [string]$Theme = '',
  [string]$ShotDir = ''
)
$ErrorActionPreference = 'Stop'
$port = 9333 + (Get-Random -Maximum 300)
$profileDir = Join-Path $env:TEMP ("eprobe-" + [guid]::NewGuid().ToString('N').Substring(0, 8))
$proc = Start-Process $Edge -PassThru -ArgumentList @(
  '--headless=new', '--disable-gpu', '--no-first-run', "--remote-debugging-port=$port",
  "--user-data-dir=$profileDir", '--window-size=1440,900', 'about:blank'
)
Start-Sleep -Milliseconds 1800

$id = 0
$ws = $null
function Send-Cdp([string]$method, $params) {
  $script:id++
  $want = $script:id
  $json = @{ id = $want; method = $method; params = $params } | ConvertTo-Json -Depth 8 -Compress
  $bytes = [Text.Encoding]::UTF8.GetBytes($json)
  $ws.SendAsync((New-Object System.ArraySegment[byte] -ArgumentList (,$bytes)),
    [Net.WebSockets.WebSocketMessageType]::Text, $true, [Threading.CancellationToken]::None).Wait()
  while ($true) {
    $sb = New-Object System.Text.StringBuilder
    do {
      $buf = New-Object byte[] 262144
      $r = $ws.ReceiveAsync((New-Object System.ArraySegment[byte] -ArgumentList (,$buf)),
        [Threading.CancellationToken]::None).Result
      if ($r.Count -gt 0) { [void]$sb.Append([Text.Encoding]::UTF8.GetString($buf, 0, $r.Count)) }
    } while (-not $r.EndOfMessage)
    $text = $sb.ToString()
    try { $obj = $text | ConvertFrom-Json } catch { continue }
    if ($obj.PSObject.Properties.Name -contains 'id' -and $obj.id -eq $want) { return $obj }
  }
}

$probe = @'
(() => {
  const cs = el => getComputedStyle(el);
  const all = [...document.querySelectorAll('*')];
  const main = document.querySelector('main');
  const aside = document.querySelector('aside');
  const header = document.querySelector('header');
  const doc = document.documentElement;
  const pick = el => el ? { bg: cs(el).backgroundColor, blur: cs(el).backdropFilter, shadow: cs(el).boxShadow.slice(0, 70) } : null;

  //        12-16     > 300     
  const cards = all.filter(el => {
    const r = el.getBoundingClientRect();
    const rad = parseFloat(cs(el).borderTopLeftRadius);
    return r.width > 300 && rad >= 10 && rad <= 24;
  }).slice(0, 3).map(el => ({
    w: Math.round(el.getBoundingClientRect().width),
    rad: cs(el).borderTopLeftRadius,
    bg: cs(el).backgroundColor,
    shadow: cs(el).boxShadow.slice(0, 50)
  }));

  //     min-h-[52px]    
  const rows = all.filter(el => (el.getAttribute('class') || '').includes('min-h-[52px]')).map(el => {
    const t = el.querySelector('.text-body, [class*="text-body"]');
    return { h: Math.round(el.getBoundingClientRect().height), txt: (t ? t.textContent : el.textContent || '').trim().slice(0, 14) };
  }).slice(0, 6);

  //                 
  const sizes = {};
  all.forEach(el => {
    if (!el.childElementCount && el.textContent.trim()) {
      const f = cs(el).fontSize; sizes[f] = (sizes[f] || 0) + 1;
    }
  });

  //                  
  const bgs = new Set();
  all.forEach(el => { const b = cs(el).backgroundColor; if (b && b !== 'rgba(0, 0, 0, 0)') bgs.add(b); });

  const title = all.find(el => parseFloat(cs(el).fontSize) >= 27 && el.textContent.trim());

  return JSON.stringify({
    overflowX: doc.scrollWidth - doc.clientWidth,
    pageH: main ? Math.round(main.scrollHeight) : 0,
    viewH: window.innerHeight,
    title: title ? { t: title.textContent.trim().slice(0, 10), size: cs(title).fontSize, mt: Math.round(title.getBoundingClientRect().top) } : null,
    sizes, bgCount: bgs.size,
    sidebar: pick(aside), chrome: pick(header),
    cards, rows,
    tiny: all.filter(el => !el.childElementCount && el.textContent.trim() && parseFloat(cs(el).fontSize) < 11)
      .map(el => el.textContent.trim().slice(0, 12)).slice(0, 5)
  });
})()
'@

try {
  $ver = Invoke-RestMethod "http://127.0.0.1:$port/json/version" -TimeoutSec 15
  $ws = New-Object Net.WebSockets.ClientWebSocket
  $ws.ConnectAsync([Uri]$ver.webSocketDebuggerUrl, [Threading.CancellationToken]::None).Wait()
  $null = Send-Cdp 'Target.createTarget' @{ url = 'about:blank' }
  $targets = Invoke-RestMethod "http://127.0.0.1:$port/json/list" -TimeoutSec 15
  $pageUrl = ($targets | Where-Object { $_.type -eq 'page' } | Select-Object -First 1).webSocketDebuggerUrl
  $ws.Dispose()
  $ws = New-Object Net.WebSockets.ClientWebSocket
  $ws.ConnectAsync([Uri]$pageUrl, [Threading.CancellationToken]::None).Wait()
  $id = 0
  $null = Send-Cdp 'Page.enable' @{}
  $null = Send-Cdp 'Runtime.enable' @{}
  $null = Send-Cdp 'Emulation.setEmulatedMedia' @{ features = @(@{ name = 'prefers-reduced-transparency'; value = 'no-preference' }, @{ name = 'prefers-reduced-motion'; value = 'no-preference' }, @{ name = 'prefers-contrast'; value = 'no-preference' }) }

  foreach ($p in $Pages) {
    $q = "?page=$p"; if ($Theme) { $q += "&theme=$Theme" }
    $null = Send-Cdp 'Page.navigate' @{ url = "$Url/$q" }
    Start-Sleep -Milliseconds 2400
    $res = Send-Cdp 'Runtime.evaluate' @{ expression = $probe; returnByValue = $true }
    "=== $p$(if($Theme){" ($Theme)"})"
    if ($res.result.result.value) { $res.result.result.value } else { "    " }
    if ($ShotDir) {
      $shot = Send-Cdp 'Page.captureScreenshot' @{ format = 'png' }
      if ($shot.result.data) {
        if (-not (Test-Path $ShotDir)) { New-Item -ItemType Directory -Path $ShotDir -Force | Out-Null }
        $name = if ($Theme) { "v15-$p-$Theme.png" } else { "v15-$p.png" }
        [IO.File]::WriteAllBytes((Join-Path $ShotDir $name), [Convert]::FromBase64String($shot.result.data))
        "shot -> $name"
      }
    }
  }
} finally {
  if ($ws) { $ws.Dispose() }
  Stop-Process -Id $proc.Id -Force -ErrorAction SilentlyContinue
  Start-Sleep -Milliseconds 300
  Remove-Item $profileDir -Recurse -Force -ErrorAction SilentlyContinue
}
