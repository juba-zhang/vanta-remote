/* VANTA 桌面端（Tauri）前端逻辑 */

const invoke = window.__TAURI__.core.invoke;
const listen = window.__TAURI__.event.listen;

const $ = (id) => document.getElementById(id);
const state = {
  page: 'assist',
  connected: false,
  remoteW: 1600,
  remoteH: 900,
  down: false,
};

/* ---------------- 窗口控制 ---------------- */
const win = window.__TAURI__.window.getCurrentWindow();

$('btnMin').onclick = () => win.minimize();
$('btnMax').onclick = async () => {
  const maxed = await win.isMaximized();
  maxed ? win.unmaximize() : win.maximize();
};
$('btnClose').onclick = () => win.close();

/* ---------------- 页面切换 ---------------- */
const pages = { devices: 'page-devices', assist: 'page-assist', fav: 'page-fav', files: 'page-files', settings: 'page-settings', session: 'page-session' };

function showPage(name) {
  state.page = name;
  for (const key in pages) {
    $(pages[key]).classList.toggle('active', key === name);
  }
  document.querySelectorAll('.sidebar .item').forEach((el) => {
    el.classList.toggle('active', el.dataset.page === name);
  });
  if (name === 'devices') renderDevices();
  if (name === 'fav') renderFav();
  if (name === 'files') refreshFiles();
}

document.querySelectorAll('.sidebar .item').forEach((el) => {
  el.onclick = () => showPage(el.dataset.page);
});

/* ---------------- 文件传输 ---------------- */
let currentPath = '';

function parentOf(p) {
  if (!p || p === '/') return '';
  const i = p.lastIndexOf('/');
  return i <= 0 ? '' : p.slice(0, i);
}

function joinPath(dir, name) {
  if (name && name.startsWith('/')) return name;   // 根目录返回的是绝对路径
  return dir ? dir + '/' + name : '/' + name;
}

function refreshFiles() {
  if (!state.connected) {
    $('fileEmpty').classList.add('show');
    $('fileEmpty').textContent = '未连接，先连上被控端再看文件';
    $('fileList').innerHTML = '';
    return;
  }
  invoke('file_list', { path: currentPath }).catch((e) => log('列目录失败: ' + e));
}

function human(size) {
  if (size < 1024) return size + ' B';
  if (size < 1024 * 1024) return (size / 1024).toFixed(0) + ' KB';
  return (size / 1048576).toFixed(1) + ' MB';
}

function renderFiles(path, rows) {
  currentPath = path || '';
  $('filePath').textContent = currentPath || '/';
  const box = $('fileList');
  box.innerHTML = '';
  $('fileEmpty').classList.toggle('show', rows.length === 0);
  if (!rows.length) $('fileEmpty').textContent = '（目录为空或没有权限）';
  rows.forEach((row) => {
    const div = document.createElement('div');
    div.className = 'row';
    div.innerHTML = `
      <div class="avatar" style="background:${row.dir ? '#4A9CFF' : '#8B95A5'}">${row.dir ? '📁' : '📄'}</div>
      <div class="meta">
        <div class="name">${escapeHtml(row.name)}</div>
        <div class="sub">${row.dir ? '目录' : human(row.size)}</div>
      </div>
      <div class="ops">
        <button class="btn text" data-act="${row.dir ? 'open' : 'pull'}">${row.dir ? '打开' : '下载'}</button>
      </div>`;
    div.querySelector('button').onclick = () => {
      const full = joinPath(currentPath, row.name);
      if (row.dir) {
        currentPath = full;
        refreshFiles();
      } else {
        invoke('file_pull', { path: full }).then(() => {
          $('pullStatus').textContent = '开始下载 ' + row.name;
          log('开始下载 ' + full);
        }).catch((e) => log('下载失败: ' + e));
      }
    };
    box.appendChild(div);
  });
}

$('fileUp').onclick = () => { currentPath = parentOf(currentPath); refreshFiles(); };
$('fileRefresh').onclick = () => refreshFiles();
$('fileSend').onclick = () => {
  if (!state.connected) { log('未连接，无法发送文件'); return; }
  invoke('pick_file').then((path) => {
    if (!path) return;
    $('fileSendStatus').textContent = '发送中…';
    invoke('file_push', { path }).then(() => {
      $('fileSendStatus').textContent = '已发送 ' + path.split(/[\\/]/).pop();
    }).catch((e) => { $('fileSendStatus').textContent = '失败: ' + e; });
  });
};

/* ---------------- 日志 ---------------- */
function log(msg) {
  const stamp = new Date().toLocaleTimeString('zh-CN', { hour12: false });
  for (const id of ['logArea', 'logArea2', 'logArea3']) {
    const el = $(id);
    if (!el) continue;
    el.textContent += `[${stamp}] ${msg}\n`;
    el.scrollTop = el.scrollHeight;
  }
}

/* ---------------- 最近连接 / 收藏 ---------------- */
const LS_RECENT = 'vanta.recent';
const LS_FAV = 'vanta.fav';

function loadList(key) {
  try { return JSON.parse(localStorage.getItem(key) || '[]'); } catch { return []; }
}
function saveList(key, v) {
  localStorage.setItem(key, JSON.stringify(v.slice(0, 8)));
}
function remember(entry) {
  const list = loadList(LS_RECENT).filter((e) => !(e.relay === entry.relay && e.host === entry.host));
  list.unshift(entry);
  saveList(LS_RECENT, list);
}

function ago(at) {
  const d = Date.now() - at;
  if (d < 60000) return '刚刚';
  if (d < 3600000) return Math.floor(d / 60000) + ' 分钟前';
  if (d < 86400000) return Math.floor(d / 3600000) + ' 小时前';
  return Math.floor(d / 86400000) + ' 天前';
}

function renderDevices() {
  const list = loadList(LS_RECENT);
  const box = $('deviceList');
  box.innerHTML = '';
  $('deviceEmpty').classList.toggle('show', list.length === 0);
  list.forEach((e, i) => {
    const name = e.relay ? `设备码 ${e.deviceCode || '••••'}` : e.host;
    const row = document.createElement('div');
    row.className = 'row';
    row.innerHTML = `
      <div class="avatar">${(name || '?').slice(0, 1)}</div>
      <div class="meta">
        <div class="name">${escapeHtml(name)}</div>
        <div class="sub">${e.relay ? '公网中继' : '局域网'} · ${ago(e.at)}</div>
      </div>
      <div class="ops">
        <button class="btn text" data-act="connect" data-i="${i}">连接</button>
        <button class="btn text" data-act="del" data-i="${i}">删除</button>
      </div>`;
    box.appendChild(row);
  });
  box.querySelectorAll('button[data-act]').forEach((b) => {
    b.onclick = () => {
      const e = loadList(LS_RECENT)[+b.dataset.i];
      if (b.dataset.act === 'del') {
        const l = loadList(LS_RECENT);
        l.splice(+b.dataset.i, 1);
        saveList(LS_RECENT, l);
        renderDevices();
        return;
      }
      $('hostInput').value = e.host || '';
      $('portInput').value = e.port || 8899;
      $('pinInput').value = e.pin || '';
      setMode(e.relay ? 'relay' : 'lan');
      if (e.relay) $('deviceInput').value = e.deviceCode || '';
      doConnect();
    };
  });
}

function renderFav() {
  const list = loadList(LS_FAV);
  const box = $('favList');
  box.innerHTML = '';
  $('favEmpty').classList.toggle('show', list.length === 0);
  list.forEach((e, i) => {
    const row = document.createElement('div');
    row.className = 'row';
    row.innerHTML = `
      <div class="avatar">${(e.host || '?').slice(0, 1)}</div>
      <div class="meta"><div class="name">${escapeHtml(e.host)}:${e.port}</div><div class="sub">已收藏</div></div>
      <div class="ops">
        <button class="btn text" data-act="connect" data-i="${i}">连接</button>
        <button class="btn text" data-act="del" data-i="${i}">移除</button>
      </div>`;
    box.appendChild(row);
  });
  box.querySelectorAll('button[data-act]').forEach((b) => {
    b.onclick = () => {
      const l = loadList(LS_FAV);
      const e = l[+b.dataset.i];
      if (b.dataset.act === 'del') {
        l.splice(+b.dataset.i, 1);
        saveList(LS_FAV, l);
        renderFav();
        return;
      }
      $('hostInput').value = e.host;
      $('portInput').value = e.port;
      $('pinInput').value = e.pin || '';
      setMode('lan');
      showPage('assist');
      doConnect();
    };
  });
}

function renderChips() {
  const list = loadList(LS_RECENT);
  const box = $('recentChips');
  box.innerHTML = '';
  if (!list.length) {
    box.innerHTML = '<span class="hint">还没有记录</span>';
    return;
  }
  list.forEach((e) => {
    const b = document.createElement('button');
    b.className = 'chip';
    b.textContent = e.relay ? `中继 ${e.deviceCode}` : `${e.host}:${e.port}`;
    b.onclick = () => {
      $('hostInput').value = e.host || '';
      $('portInput').value = e.port || 8899;
      $('pinInput').value = e.pin || '';
      setMode(e.relay ? 'relay' : 'lan');
      if (e.relay) $('deviceInput').value = e.deviceCode || '';
    };
    box.appendChild(b);
  });
}

function escapeHtml(s) {
  return String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
}

/* ---------------- 模式分段 ---------------- */
function setMode(mode) {
  document.querySelectorAll('#modeSeg .seg-item').forEach((b) => {
    b.classList.toggle('active', b.dataset.mode === mode);
  });
  $('deviceInput').disabled = mode !== 'relay';
}
document.querySelectorAll('#modeSeg .seg-item').forEach((b) => {
  b.onclick = () => setMode(b.dataset.mode);
});

/* ---------------- 连接 ---------------- */
async function doConnect() {
  const host = $('hostInput').value.trim();
  const port = parseInt($('portInput').value.trim() || '0', 10);
  const pin = $('pinInput').value.trim();
  if (!host) { setStatus('请先填被控端地址', 'var(--danger)'); return; }
  if (!port || port <= 0 || port >= 65536) { setStatus('端口不合法', 'var(--danger)'); return; }
  const relay = document.querySelector('#modeSeg .seg-item.active').dataset.mode === 'relay';
  const deviceCode = $('deviceInput').value.trim();
  const tls = $('tlsCheck').checked;
  setStatus('连接中…', 'var(--text-sub)');
  try {
    await invoke('connect', { host, port, pin, relay, deviceCode, tls });
    remember({ host, port, pin, relay, deviceCode, at: Date.now() });
    renderDevices(); renderChips();
  } catch (e) {
    setStatus('连接失败: ' + e, 'var(--danger)');
    log('连接失败: ' + e);
  }
}

function setStatus(text, color) {
  const el = $('connStatus');
  el.textContent = text;
  el.style.color = color || 'var(--text-sub)';
}

$('connectBtn').onclick = doConnect;
$('btnDisconnect').onclick = () => { invoke('disconnect', { reason: '手动断开' }); };
$('btnBack').onclick = () => { invoke('disconnect', { reason: '返回' }); showPage('assist'); };
$('clearRecent').onclick = () => { localStorage.removeItem(LS_RECENT); renderDevices(); renderChips(); };
$('clearRecent2').onclick = () => { localStorage.removeItem(LS_RECENT); renderDevices(); renderChips(); };
$('addFav').onclick = () => {
  const host = $('hostInput').value.trim();
  const port = parseInt($('portInput').value.trim() || '8899', 10);
  if (!host) { setStatus('先在「开始协助」里填好地址再收藏', 'var(--warn)'); return; }
  const l = loadList(LS_FAV).filter((e) => e.host !== host || e.port !== port);
  l.unshift({ host, port, pin: $('pinInput').value.trim() });
  saveList(LS_FAV, l);
  renderFav();
};
$('copyShare').onclick = async () => {
  const pin = $('selfPin').textContent.trim();
  try { await navigator.clipboard.writeText(`VANTA 识别码 ${pin}`); log('已复制识别码'); }
  catch { log('复制失败'); }
};

/* ---------------- 会话页交互 ---------------- */
document.querySelectorAll('#qualityGrid .q').forEach((b) => {
  b.onclick = () => {
    invoke('set_quality', { bitrate: +b.dataset.br, drop: +b.dataset.div })
      .then(() => log(`画质: ${(+b.dataset.br / 1000000)} Mbps`))
      .catch(() => {});
  };
});
document.querySelectorAll('#codecSeg .seg-item').forEach((b) => {
  b.onclick = () => {
    document.querySelectorAll('#codecSeg .seg-item').forEach((x) => x.classList.remove('active'));
    b.classList.add('active');
    invoke('set_codec', { codec: +b.dataset.codec }).catch(() => {});
  };
});
$('audioCheck').onchange = () => { invoke('set_audio', { on: $('audioCheck').checked }).catch(() => {}); };

$('clipWrite').onclick = () => {
  const text = $('clipInput').value;
  if (!text) { log('剪贴板内容为空'); return; }
  invoke('clip_set', { text }).then(() => {
    log('已写入被控端剪贴板（' + text.length + ' 字）');
    return invoke('send_text', { text });
  }).catch((e) => log('写剪贴板失败: ' + e));
};
$('clipRead').onclick = () => {
  invoke('clip_get').then(() => log('已请求读取被控端剪贴板')).catch((e) => log('读取失败: ' + e));
};
document.querySelectorAll('.toolbar .btn').forEach((b) => {
  b.onclick = () => invoke('send_key', { code: +b.dataset.key }).catch(() => {});
});

/* 画面：canvas 绘制 + 触摸映射 */
const canvas = $('canvas');
const ctx = canvas.getContext('2d', { alpha: false });

const screenEl = $('screen');
function toRemote(ev) {
  const rect = canvas.getBoundingClientRect();
  const rx = ((ev.clientX - rect.left) / rect.width) * state.remoteW;
  const ry = ((ev.clientY - rect.top) / rect.height) * state.remoteH;
  return [Math.round(Math.max(0, Math.min(state.remoteW - 1, rx))),
          Math.round(Math.max(0, Math.min(state.remoteH - 1, ry)))];
}
function canvasReady() {
  return state.connected && canvas.style.display !== 'none';
}
screenEl.addEventListener('mousedown', (ev) => {
  if (!canvasReady() || ev.button !== 0) return;
  const [x, y] = toRemote(ev);
  invoke('send_touch', { x, y, action: 1 }).catch(() => {});
});
screenEl.addEventListener('mousemove', (ev) => {
  if (!canvasReady() || ev.buttons !== 1) return;
  const [x, y] = toRemote(ev);
  invoke('send_touch', { x, y, action: 1 }).catch(() => {});
});
window.addEventListener('mouseup', () => {
  if (!canvasReady()) return;
  invoke('send_touch', { x: 0, y: 0, action: 0 }).catch(() => {});
});
screenEl.addEventListener('contextmenu', (ev) => {
  ev.preventDefault();
  if (canvasReady()) invoke('send_key', { code: 4 }).catch(() => {});
});
window.addEventListener('keydown', (ev) => {
  if (!state.connected) return;
  if (ev.key === 'Escape') { invoke('send_key', { code: 4 }).catch(() => {}); return; }
  if (ev.key.length === 1 && ev.key >= ' ' && ev.key <= '~') {
    invoke('send_text', { text: ev.key }).catch(() => {});
  }
});

/* 客户端自算帧率（JPEG 模式被控端不上报统计） */
let frameCount = 0;
let lastSeq = 0;
let frameBytes = 0;
let hostStatsAt = 0;
setInterval(() => {
  if (!state.connected) { frameCount = 0; frameBytes = 0; return; }
  const fps = frameCount;
  const kbps = Math.round((frameBytes * 8) / 1000);
  frameCount = 0;
  frameBytes = 0;
  if (Date.now() - hostStatsAt > 2000) {
    $('sessionStats').textContent = fps > 0 ? `● ${fps} fps · ${kbps} kbps` : '● 等待画面…';
  }
}, 1000);

/* ---------------- 事件 ---------------- */
async function boot() {
  try { $('appVer').textContent = await invoke('vanta_version'); } catch { }

  await listen('vanta:log', (e) => log(e.payload.msg));
  await listen('vanta:stats', (e) => {
    // 被控端在 JPEG 模式下不发统计，这里只在它给了有效值时才覆盖
    if (e.payload.fps > 0) {
      hostStatsAt = Date.now();
      $('sessionStats').textContent = `● ${e.payload.fps} fps · ${e.payload.kbps} kbps`;
    }
  });
  let framesReceived = 0;
  // 画面通过二进制 IPC 拉取（大 JSON 事件会丢帧）
  setInterval(async () => {
    if (!state.connected) return;
    try {
      const seq = await invoke('frame_seq');
      if (seq === lastSeq) return;
      lastSeq = seq;
      const buf = await invoke('frame_data');
      if (!buf || !buf.byteLength) return;
      const dims = await invoke('frame_dims');
      if (dims && dims[0] > 0) { state.remoteW = dims[0]; state.remoteH = dims[1]; }
      const blob = new Blob([new Uint8Array(buf)], { type: 'image/jpeg' });
      const bmp = await createImageBitmap(blob);
      if (canvas.width !== bmp.width || canvas.height !== bmp.height) {
        canvas.width = bmp.width;
        canvas.height = bmp.height;
        state.remoteW = bmp.width;
        state.remoteH = bmp.height;
      }
      ctx.drawImage(bmp, 0, 0);
      frameCount++;
      frameBytes += buf.byteLength;
      canvas.style.display = 'block';
      $('screenHint').style.display = 'none';
      bmp.close();
    } catch { }
  }, 33);
  await listen('vanta:connected', (e) => {
    state.connected = true;
    state.remoteW = e.payload.width || 1600;
    state.remoteH = e.payload.height || 900;
    $('sessionDev').textContent = e.payload.device || '已连接';
    $('screenHint').style.display = '';
    $('screenHint').textContent = '正在被控制';
    $('btnDisconnect').disabled = false;
    setStatus('已连接 ' + (e.payload.device || ''), 'var(--ok)');
    showPage('session');
    currentPath = '';
    setTimeout(() => invoke('file_list', { path: '' }).catch(() => {}), 600);
  });
  await listen('vanta:clip', (e) => {
    $('clipInput').value = e.payload.text || '';
    log('已读取被控端剪贴板（' + ((e.payload.text || '').length) + ' 字）');
  });
  await listen('vanta:files', (e) => renderFiles(e.payload.path, e.payload.rows || []));
  await listen('vanta:pull', (e) => {
    const p = e.payload;
    if (p.state === 'begin') $('pullStatus').textContent = '正在接收 ' + p.name;
    if (p.state === 'done') $('pullStatus').textContent = '已保存到 Downloads\\VANTA';
    if (p.state === 'error') $('pullStatus').textContent = '下载失败：' + p.msg;
  });
  await listen('vanta:closed', (e) => {
    state.connected = false;
    canvas.style.display = 'none';
    $('screenHint').style.display = '';
    $('screenHint').textContent = '已断开，回到「开始协助」重新连接';
    setStatus('已断开：' + (e.payload.reason || ''), 'var(--warn)');
  });

  renderDevices();
  renderChips();
  renderFav();

  // 设置页：显示 ffmpeg 检测结果
  try {
    const info = await invoke('decode_info');
    $('decodeMode').textContent = info.ffmpeg
      ? '已找到 ffmpeg：' + info.ffmpeg
      : '未找到 ffmpeg，将使用 JPEG 直传（放到程序目录或 PATH 即可）';
    $('aboutInfo').textContent = 'VANTA 桌面端 · Tauri 版 ' + (await invoke('vanta_version'));
  } catch { }

  log('VANTA 桌面端已启动（Tauri 版）');
}

boot();
