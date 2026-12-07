#Requires -Version 5.1
<#
.SYNOPSIS
    备份当前 DSH 会话（会话本体 + 长期记忆 + 会话缓存 + 交接文档）到「会话记忆备份」目录。

.DESCRIPTION
    每 N 轮对话备份一次：默认要求距上次备份至少新增 2 轮（每 2 次对话），
    不满足则直接跳过并返回退出码 0。用于「每 2 次对话以后都备份这些文件」的约定。

    备份内容：
      session.v4.jsonl.zstd     会话本体（zstd 压缩 JSONL v4）
      memory\*.md               memsearch 长期记忆
      storages\session-*.json   该会话的项目缓存
      storages\session_projcache.json / workspace.json  会话索引
      handoff.md                交接文档（若存在则一并复制）

clean.md                  清理稿/长文（取工作区根目录与历史备份里最新的那份）
      说明.txt                  目录说明、轮数、校验值、恢复步骤

.PARAMETER SessionId
    会话 ID（形如 session-xxxxxxxx-....）。默认取该工作区最近写入的会话。

.PARAMETER Destination
    备份根目录，默认 D:\deepseek\VANTA\会话记忆备份。每次在 <日期>\<时分>\ 下建目录。

.PARAMETER MinTurnGap
    距上次备份至少新增多少轮才真正备份，默认 2。

.PARAMETER Force
    忽略 MinTurnGap 与「同轮数已备份」判断，强制备份。

.PARAMETER Workspace
    工作区路径，用于定位会话池与记忆目录，默认 D:\deepseek\Feiyu。

.EXAMPLE
    .\tools\backup-session.ps1
    不满足 2 轮间隔时什么都不做。

.EXAMPLE
    .\tools\backup-session.ps1 -Force
    强制立刻备份一份（发版前、重要节点前建议用）。
#>
[CmdletBinding()]
param(
    [string]$SessionId,
    [string]$Destination = 'D:\deepseek\VANTA\会话记忆备份',
    [int]$MinTurnGap = 2,
    [switch]$Force,
    [string]$Workspace = 'D:\deepseek\Feiyu'
)

$ErrorActionPreference = 'Stop'
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
$utf8Bom = New-Object System.Text.UTF8Encoding($true)

function Write-Utf8NoBom([string]$Path, [string]$Text) {
    [System.IO.File]::WriteAllText($Path, $Text, $utf8NoBom)
}

function Format-Size([long]$bytes) {
    if ($bytes -ge 1MB) { return ('{0:N2} MB' -f ($bytes / 1MB)) }
    if ($bytes -ge 1KB) { return ('{0:N1} KB' -f ($bytes / 1KB)) }
    return "$bytes B"
}

# ---------- 定位会话池 ----------
$dshRoot = Join-Path $env:USERPROFILE '.dsh'
if (-not (Test-Path $dshRoot)) { throw "找不到 .dsh 目录：$dshRoot" }

$wsName = '--' + ($Workspace -replace '[\\/:]', '-') + '--'
$pool = Join-Path (Join-Path $dshRoot 'sessions') $wsName
if (-not (Test-Path $pool)) {
    $candidates = Get-ChildItem (Join-Path $dshRoot 'sessions') -Directory -ErrorAction SilentlyContinue
    $hit = $candidates | Where-Object { $_.Name -like "*$(Split-Path $Workspace -Leaf)*" } | Select-Object -First 1
    if (-not $hit) { throw "找不到工作区会话池：$pool" }
    $pool = $hit.FullName
}

if ([string]::IsNullOrWhiteSpace($SessionId)) {
    $newest = Get-ChildItem $pool -Directory |
        Where-Object { $_.Name -like 'session-*' } |
        Sort-Object { (Get-Item (Join-Path $_.FullName 'session.v4.jsonl.zstd') -ErrorAction SilentlyContinue).LastWriteTime } -Descending |
        Select-Object -First 1
    if (-not $newest) { throw "会话池里没有 session-* 目录：$pool" }
    $SessionId = $newest.Name
}

$sessionDir = Join-Path $pool $SessionId
$sessionFile = Join-Path $sessionDir 'session.v4.jsonl.zstd'
if (-not (Test-Path $sessionFile)) { throw "找不到会话文件：$sessionFile" }

# ---------- 统计轮数 ----------
function Get-TurnCount([string]$File) {
    $env:VANTA_SESSION_FILE = $File
    $script = @'
const z = require('zlib'), fs = require('fs');
const raw = fs.readFileSync(process.env.VANTA_SESSION_FILE);

// 会话文件是多帧拼接的 zstd，必须逐帧解压（单次 zstdDecompressSync 只解第一帧）
function decodeAllFrames(buf) {
  const MAGIC = Buffer.from([0x28, 0xb5, 0x2f, 0xfd]);
  const bounds = [];
  let i = 0;
  while ((i = buf.indexOf(MAGIC, i)) >= 0) { bounds.push(i); i += 4; }
  if (bounds.length === 0) return z.zstdDecompressSync(buf);
  const out = [];
  let k = 0;
  while (k < bounds.length) {
    let next = k + 1;
    let end = next < bounds.length ? bounds[next] : buf.length;
    let decoded = null;
    for (;;) {
      try { decoded = z.zstdDecompressSync(buf.subarray(bounds[k], end)); break; }
      catch (e) {
        if (next < bounds.length) { next++; end = next < bounds.length ? bounds[next] : buf.length; continue; }
        break;
      }
    }
    if (decoded) out.push(decoded);
    k = next;
  }
  return Buffer.concat(out);
}

const text = decodeAllFrames(raw).toString('utf8');
let turns = 0, lines = 0;
for (const line of text.split('\n')) {
  if (!line) continue;
  lines++;
  if (line.indexOf('"turn/start"') >= 0) turns++;
}
process.stdout.write(JSON.stringify({ turns: turns, lines: lines, bytes: text.length }));
'@
    $tmp = Join-Path $env:TEMP ("vanta-turns-{0}.js" -f ([guid]::NewGuid().ToString('N')))
    Write-Utf8NoBom $tmp $script
    try {
        $out = & node $tmp
        return ($out | ConvertFrom-Json)
    } finally {
        Remove-Item $tmp -Force -ErrorAction SilentlyContinue
        Remove-Item env:VANTA_SESSION_FILE -ErrorAction SilentlyContinue
    }
}

$stat = Get-TurnCount $sessionFile

# ---------- 与上次备份比较 ----------
New-Item -ItemType Directory -Force -Path $Destination | Out-Null
$stateFile = Join-Path $Destination '.state.json'
$state = @{}
if (Test-Path $stateFile) {
    try {
        $raw = Get-Content $stateFile -Raw -Encoding UTF8 | ConvertFrom-Json
        foreach ($p in $raw.PSObject.Properties) { $state[$p.Name] = $p.Value }
    } catch { $state = @{} }
}
$lastTurns = 0
if ($state.ContainsKey($SessionId)) { $lastTurns = [int]$state[$SessionId] }
$gap = $stat.turns - $lastTurns

if (-not $Force) {
    if ($gap -lt $MinTurnGap) {
        Write-Output ("跳过：当前 {0} 轮，上次备份 {1} 轮，间隔 {2} 轮（需 ≥{3}）。" -f $stat.turns, $lastTurns, $gap, $MinTurnGap)
        exit 0
    }
}

# ---------- 建立备份目录 ----------
$stamp = Get-Date
$dateDir = Join-Path $Destination $stamp.ToString('yyyy-MM-dd')
$timeDir = $stamp.ToString('HHmm')
$target = Join-Path $dateDir $timeDir
if (Test-Path $target) {
    $i = 2
    while (Test-Path ("{0}-{1}" -f $target, $i)) { $i++ }
    $target = "{0}-{1}" -f $target, $i
}
New-Item -ItemType Directory -Force -Path $target | Out-Null

$copied = New-Object System.Collections.ArrayList
function Copy-Into([string]$Source, [string]$SubPath) {
    if (-not (Test-Path $Source)) { return }
    $destPath = Join-Path $target $SubPath
    $destDir = Split-Path $destPath -Parent
    New-Item -ItemType Directory -Force -Path $destDir | Out-Null
    Copy-Item $Source $destPath -Force
    $len = (Get-Item $destPath).Length
    [void]$copied.Add([pscustomobject]@{ Name = $SubPath; Length = $len })
}

# 1) 会话本体
Copy-Into $sessionFile 'session.v4.jsonl.zstd'

# 2) 长期记忆
$memDir = Join-Path $Workspace '.memsearch\memory'
if (Test-Path $memDir) {
    Get-ChildItem $memDir -File -Filter '*.md' | ForEach-Object {
        Copy-Into $_.FullName ('memory\' + $_.Name)
    }
}

# 3) 会话缓存与索引
$storageDir = Join-Path $dshRoot 'storages'
$statCandidates = @(
    (Join-Path (Join-Path $storageDir 'session_projcache\sessions') ("{0}.json" -f $SessionId)),
    (Join-Path $storageDir ("{0}.json" -f $SessionId))
)
foreach ($cand in $statCandidates) {
    if (Test-Path $cand) {
        Copy-Into $cand ('storages\' + (Split-Path $cand -Leaf))
        break
    }
}
Copy-Into (Join-Path $storageDir 'session_projcache.json') 'storages\session_projcache.json'
Copy-Into (Join-Path $storageDir 'workspace.json') 'storages\workspace.json'

# 4) 交接文档：以 docs\handoff.md 为唯一源，每次备份重写其中的 AUTO 状态块
function Get-GitText([string[]]$GitArgs) {
    try {
        $out = & git -C $Workspace @GitArgs 2>$null
        if ($LASTEXITCODE -eq 0 -and $out) { return (($out -join "`n").Trim()) }
    } catch { }
    return ''
}

function Get-FirstMatch([string]$Path, [string]$Pattern) {
    if (-not (Test-Path $Path)) { return '—' }
    $m = [regex]::Match([System.IO.File]::ReadAllText($Path), $Pattern)
    if ($m.Success) { return $m.Groups[1].Value }
    return '—'
}

function New-HandoffStatus {
    $turns = 0; $lines = 0
    if ($null -ne $script:stat) { $turns = $script:stat.turns; $lines = $script:stat.lines }

    $head = Get-GitText @('rev-parse', '--short', 'HEAD')
    $dirtyRaw = Get-GitText @('status', '--porcelain')
    $dirty = if ([string]::IsNullOrWhiteSpace($dirtyRaw)) { 0 } else { ($dirtyRaw -split "`n").Count }
    $logRaw = Get-GitText @('log', '--pretty=format:%h %s', '-5')
    $log = if ($logRaw) { (($logRaw -split "`n") | ForEach-Object { $_.Trim() }) -join '<br>' } else { '—' }
    $tagRaw = Get-GitText @('tag', '--sort=-creatordate')
    $tags = if ($tagRaw) {
        (($tagRaw -split "`n") | Where-Object { $_ -match '^(android|tauri|pc)-v' } | Select-Object -First 5) -join ' · '
    } else { '—' }

    $tauri = Get-FirstMatch (Join-Path $Workspace 'pc-tauri\src-tauri\tauri.conf.json') '"version"\s*:\s*"([^"]+)"'
    $flutter = Get-FirstMatch (Join-Path $Workspace 'flutter_app\android\app\build.gradle') 'versionName\s+"([^"]+)"'
    $javaAndroid = Get-FirstMatch (Join-Path $Workspace 'AndroidManifest.xml') 'android:versionName="([^"]+)"'
    $javaPc = Get-FirstMatch (Join-Path $Workspace 'pc\src\com\vanta\pc\VantaPc.java') 'VERSION\s*=\s*"([^"]+)"'

    $memDir = Join-Path $Workspace '.memsearch\memory'
    $memFiles = 0; $memLines = 0
    if (Test-Path $memDir) {
        $fs = Get-ChildItem $memDir -File -Filter '*.md'
        $memFiles = @($fs).Count
        foreach ($f in $fs) { $memLines += (Get-Content $f.FullName -Encoding UTF8).Count }
    }

    $backupDir = Join-Path (Join-Path $Destination $stamp.ToString('yyyy-MM-dd')) $timeDir
    $sb = New-Object System.Text.StringBuilder
    [void]$sb.AppendLine('<!-- AUTO:BEGIN -->')
    [void]$sb.AppendLine('> 本区块由 `tools\backup-session.ps1` 在每次备份时自动重写，手改会被覆盖。正文在上下面之外手写。')
    [void]$sb.AppendLine('')
    [void]$sb.AppendLine('| 项 | 值 |')
    [void]$sb.AppendLine('|---|---|')
    [void]$sb.AppendLine(('| 生成时间 | {0} |' -f $stamp.ToString('yyyy-MM-dd HH:mm:ss')))
    [void]$sb.AppendLine(('| 工作区 | `{0}` |' -f $Workspace))
    [void]$sb.AppendLine(('| 会话 | `{0}` |' -f $SessionId))
    [void]$sb.AppendLine(('| 规模 | {0} 轮 / {1:N0} 条事件 |' -f $turns, $lines))
    [void]$sb.AppendLine(('| 本次备份 | `{0}` |' -f $backupDir))
    [void]$sb.AppendLine(('| 桌面端 Tauri | **{0}** |' -f $tauri))
    [void]$sb.AppendLine(('| 安卓端 Flutter | **{0}** |' -f $flutter))
    [void]$sb.AppendLine(('| 安卓端 Java（停维护） | {0} |' -f $javaAndroid))
    [void]$sb.AppendLine(('| 桌面端 Java（停维护） | {0} |' -f $javaPc))
    [void]$sb.AppendLine(('| git HEAD | `{0}` · 未提交 {1} 项 |' -f $head, $dirty))
    [void]$sb.AppendLine(('| 最近提交 | {0} |' -f $log))
    [void]$sb.AppendLine(('| 最近发版 | {0} |' -f $tags))
    [void]$sb.AppendLine(('| 长期记忆 | {0} 天 / {1:N0} 行 |' -f $memFiles, $memLines))
    [void]$sb.Append('<!-- AUTO:END -->')
    return $sb.ToString()
}

$handoffSrc = Join-Path $Workspace 'docs\handoff.md'
$handoffOut = Join-Path $target 'handoff.md'
if (Test-Path $handoffSrc) {
    $auto = New-HandoffStatus
    $doc = [System.IO.File]::ReadAllText($handoffSrc)
    if ($doc -match '(?s)<!-- AUTO:BEGIN -->.*?<!-- AUTO:END -->') {
        $doc = [regex]::Replace($doc, '(?s)<!-- AUTO:BEGIN -->.*?<!-- AUTO:END -->', [System.Text.RegularExpressions.MatchEvaluator] { param($m) $auto }, 1)
    } else {
        $doc = $auto + "`r`n`r`n" + $doc
    }
    Write-Utf8NoBom $handoffOut $doc
    [void]$copied.Add([pscustomobject]@{ Name = 'handoff.md'; Length = (Get-Item $handoffOut).Length })
    Write-Host ('  刷新 handoff.md 状态块（{0} 轮）' -f $stat.turns)
} else {
    # 兜底：主文档不存在时沿用上一次备份里的那份
    $prevHandoff = Get-ChildItem $Destination -Directory -ErrorAction SilentlyContinue |
        Sort-Object Name -Descending |
        ForEach-Object {
            $dayDir = $_.FullName
            Get-ChildItem $dayDir -Directory -ErrorAction SilentlyContinue |
                Sort-Object Name -Descending |
                ForEach-Object { Join-Path $_.FullName 'handoff.md' }
        } |
        Where-Object { Test-Path $_ } |
        Select-Object -First 1
    if ($prevHandoff) { Copy-Into $prevHandoff 'handoff.md' }
}

# 5) clean.md：优先用 tools/clean-session.js 从会话实时重生成，失败则回退到历史最新那份
$cleanOut = Join-Path $target 'clean.md'
$cleanGen = Join-Path $PSScriptRoot 'clean-session.js'
$cleanOk = $false
if (Test-Path $cleanGen) {
    try {
        $genOut = & node $cleanGen --file $sessionFile --out $cleanOut --workspace $Workspace 2>&1
        if ($LASTEXITCODE -eq 0 -and (Test-Path $cleanOut) -and ((Get-Item $cleanOut).Length -gt 0)) {
            $cleanOk = $true
            [void]$copied.Add([pscustomobject]@{ Name = 'clean.md'; Length = (Get-Item $cleanOut).Length })
            Write-Host ("  重新生成 clean.md  {0:N0} B" -f (Get-Item $cleanOut).Length)
        } else {
            Write-Warning ("clean.md 生成失败：" + ($genOut -join ' '))
        }
    } catch {
        Write-Warning ("clean.md 生成异常：" + $_.Exception.Message)
    }
}
if (-not $cleanOk) {
    $cand = @()
    $wsCopy = Join-Path $Workspace 'clean.md'
    if (Test-Path $wsCopy) { $cand += (Get-Item $wsCopy) }
    $cand += @(Get-ChildItem $Destination -Recurse -File -Filter 'clean.md' -ErrorAction SilentlyContinue)
    if ($cand.Count -gt 0) {
        $best = $cand | Sort-Object LastWriteTime -Descending | Select-Object -First 1
        Copy-Into $best.FullName 'clean.md'
        Write-Host ("  复制 clean.md（{0:N0} B，来自 {1}）" -f $best.Length, $best.DirectoryName)
    }
}

# ---------- 校验值 ----------
$hashLines = ($copied | Where-Object { $_.Name -like '*.zstd' } | ForEach-Object {
    $full = Join-Path $target $_.Name
    "  sha256({0}) = {1}" -f $_.Name, (Get-FileHash $full -Algorithm SHA256).Hash
}) -join "`r`n"

$totalBytes = ($copied | Measure-Object Length -Sum).Sum
$listLines = ($copied | ForEach-Object { '  {0,-34} {1,12} B' -f $_.Name, $_.Length }) -join "`r`n"

$restoreStep = @"
恢复方法
  1. 关闭 DSH。
  2. 把 session.v4.jsonl.zstd 放回
     $sessionDir\
  3. 把 storages\ 下的 json 放回 $storageDir\
     （session-*.json 若存在，放回会话缓存目录）
  4. 把 memory\*.md 放回 $memDir\
  5. 重开 DSH 即可看到这次会话。
"@

$note = @"
VANTA 会话备份 · $($stamp.ToString('yyyy-MM-dd HH:mm'))

会话 ID : $SessionId
工作区  : $Workspace
规模    : $($stat.turns) 轮对话 / $($stat.lines) 条事件 / 解压后 $(Format-Size $stat.bytes)
本次为第 $(@($copied).Count) 个文件，合计 $(Format-Size $totalBytes)
上次备份轮数：$lastTurns（本次新增 $gap 轮）

目录内容
$listLines

校验
$hashLines

$restoreStep

解压校验（想自己确认内容）
  node -e "const z=require('zlib'),f=require('fs');console.log(z.zstdDecompressSync(f.readFileSync('session.v4.jsonl.zstd')).toString().split('\n').length)"
"@

Write-Utf8NoBom (Join-Path $target '说明.txt') $note

# ---------- 更新状态 ----------
$state[$SessionId] = $stat.turns
$state['lastBackupAt'] = $stamp.ToString('o')
$state['workspace'] = $Workspace
Write-Utf8NoBom $stateFile ($state | ConvertTo-Json -Depth 4)

Write-Output ("已备份：{0}" -f $target)
Write-Output ("会话 {0} 轮 / {1} 个文件 / {2}" -f $stat.turns, @($copied).Count, (Format-Size $totalBytes))
