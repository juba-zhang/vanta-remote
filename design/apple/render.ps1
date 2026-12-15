param(
  [ValidateSet('all', 'pc-light', 'pc-dark', 'android-light', 'android-dark', 'pc-states-light', 'pc-states-dark', 'android-states-light', 'android-states-dark')]
  [string]$Only = 'all'
)

$ErrorActionPreference = 'Continue'
$edge = 'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe'
$dir = $PSScriptRoot
Add-Type -AssemblyName System.Drawing

function Render-Shot {
  param($Html, $Theme, $OutName, [int]$WinW, [int]$WinH, [int]$Dsf, [int]$CropW, [int]$CropH)
  $tmp = Join-Path $env:TEMP ("vanta-shot-" + [guid]::NewGuid().ToString('N') + '.png')
  $prof = Join-Path $env:TEMP ("vanta-edge-" + [guid]::NewGuid().ToString('N'))
  $url = "file:///" + (($dir -replace '\\', '/') + "/${Html}?theme=${Theme}")
  $edgeArgs = @(
    '--headless=new', '--disable-gpu', '--hide-scrollbars', '--no-first-run',
    "--user-data-dir=$prof", "--force-device-scale-factor=$Dsf",
    "--window-size=$WinW,$WinH", "--screenshot=$tmp", $url
  )
  $log = & $edge @edgeArgs 2>&1 | Out-String
  for ($i = 0; $i -lt 120 -and -not (Test-Path $tmp); $i++) { Start-Sleep -Milliseconds 100 }
  if (-not (Test-Path $tmp)) { throw "screenshot failed: $OutName`n$log" }
  $src = [System.Drawing.Image]::FromFile($tmp)
  try {
    $cw = if ($CropW -gt 0) { $CropW } else { $src.Width }
    $ch = if ($CropH -gt 0) { $CropH } else { $src.Height }
    if ($cw -ne $src.Width -or $ch -ne $src.Height) {
      $bmp = New-Object System.Drawing.Bitmap $cw, $ch
      $g = [System.Drawing.Graphics]::FromImage($bmp)
      $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
      $dst = New-Object System.Drawing.Rectangle 0, 0, $cw, $ch
      $srect = New-Object System.Drawing.Rectangle 0, 0, $cw, $ch
      $g.DrawImage($src, $dst, $srect, [System.Drawing.GraphicsUnit]::Pixel)
      $g.Dispose()
      $bmp.Save((Join-Path $dir $OutName), [System.Drawing.Imaging.ImageFormat]::Png)
      $bmp.Dispose()
    } else {
      $src.Save((Join-Path $dir $OutName), [System.Drawing.Imaging.ImageFormat]::Png)
    }
    $check = [System.Drawing.Image]::FromFile((Join-Path $dir $OutName))
    "$OutName  $($check.Width)x$($check.Height)  $( [math]::Round((Get-Item (Join-Path $dir $OutName)).Length/1KB) ) KB"
    $check.Dispose()
  } finally {
    $src.Dispose()
    Remove-Item $tmp -Force -ErrorAction SilentlyContinue
    Remove-Item $prof -Recurse -Force -ErrorAction SilentlyContinue
  }
}

$pc = @{ Html = 'pc.html'; WinW = 1600; WinH = 1000; Dsf = 2; CropW = 3200; CropH = 2000 }
$an = @{ Html = 'android.html'; WinW = 600; WinH = 1000; Dsf = 3; CropW = 1080; CropH = 2400 }
$pcs = @{ Html = 'pc-states.html'; WinW = 1600; WinH = 1000; Dsf = 2; CropW = 3200; CropH = 2000 }
$ans = @{ Html = 'android-states.html'; WinW = 1600; WinH = 1000; Dsf = 2; CropW = 3200; CropH = 2000 }

if ($Only -in 'all', 'pc-light')      { Render-Shot @pc -Theme 'light' -OutName 'pc-main-light.png' }
if ($Only -in 'all', 'pc-dark')       { Render-Shot @pc -Theme 'dark'  -OutName 'pc-main-dark.png' }
if ($Only -in 'all', 'android-light') { Render-Shot @an -Theme 'light' -OutName 'android-main-light.png' }
if ($Only -in 'all', 'android-dark')  { Render-Shot @an -Theme 'dark'  -OutName 'android-main-dark.png' }
if ($Only -in 'all', 'pc-states-light') { Render-Shot @pcs -Theme 'light' -OutName 'pc-states-light.png' }
if ($Only -in 'all', 'pc-states-dark')  { Render-Shot @pcs -Theme 'dark'  -OutName 'pc-states-dark.png' }
if ($Only -in 'all', 'android-states-light') { Render-Shot @ans -Theme 'light' -OutName 'android-states-light.png' }
if ($Only -in 'all', 'android-states-dark')  { Render-Shot @ans -Theme 'dark'  -OutName 'android-states-dark.png' }
