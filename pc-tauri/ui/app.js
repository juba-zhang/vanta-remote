/* VANTA 桌面端前端逻辑（Tauri 版，界面严格对照网易 UU 远程） */

const invoke = window.__TAURI__.core.invoke;
const listen = window.__TAURI__.event.listen;
const $ = (id) => document.getElementById(id);

const state = {
  page: 'devices',
  connected: false,
  relay: false,
  remoteW: 1600,
  remoteH: 900,
  acct: null,
  acctMode: 'login',
  acctDevices: [],
};

/* ---------------- 窗口控制 ---------------- */
const win = window.__TAURI__.window.getCurrentWindow();
$('btnMin').onclick = () => win.minimize();
$('btnMax').onclick = async () => ((await win.isMaximized()) ? win.unmaximize() : win.maximize());
$('btnClose').onclick = () => win.close();

/* ---------------- 页面切换 ---------------- */
const pages = {
  devices: 'page-devices',
  assist: 'page-assist',
  fav: 'page-fav',
  files: 'page-files',
  settings: 'page-settings',
  account: 'page-account',
  session: 'page-session',
};

function showPage(name) {
  state.page = name;
  $('controlledPage').hidden = true;
  $('mainBody').style.display = 'flex';
  for (const key in pages) $(pages[key]).classList.toggle('active', key === name);
  document.querySelectorAll('.sidebar .item').forEach((el) => {
    el.classList.toggle('active', el.dataset.page === name);
  });
  $('sideAccount').classList.toggle('active', name === 'account');
  if (name === 'devices') renderDevices();
  if (name === 'fav') renderFav();
  if (name === 'files') refreshFiles();
  if (name === 'settings') refreshAcctServer();
  if (name === 'account') renderAccount();
}

document.querySelectorAll('.sidebar .item').forEach((el) => {
  el.onclick = () => showPage(el.dataset.page);
});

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

/* ---------------- 最近连接 / 收藏（本地持久化） ---------------- */
const LS_RECENT = 'vanta.recent';
const LS_FAV = 'vanta.fav';
const loadList = (k) => { try { return JSON.parse(localStorage.getItem(k) || '[]'); } catch { return []; } };
const saveList = (k, v) => localStorage.setItem(k, JSON.stringify(v.slice(0, 8)));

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

const escapeHtml = (s) =>
  String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

/* ---------------- 全部设备 ---------------- */
async function refreshAcctDevices() {
  if (!state.acct || !state.acct.loggedIn) { state.acctDevices = []; return []; }
  try {
    const r = await invoke('acct_devices');
    state.acctDevices = (r && r.devices) || [];
  } catch (e) {
    state.acctDevices = [];
    log('拉取账号设备失败: ' + e);
  }
  return state.acctDevices;
}

function acctDeviceRow(d, opts = {}) {
  const name = d.name || '未命名设备';
  const id = d.id || d.deviceId || '';
  const online = !!d.online;
  const relay = d.relayCode || '';
  const lanIp = d.lanIp || '';
  const lanPort = d.lanPort || 0;
  const row = document.createElement('div');
  row.className = 'row';
  const lanText = lanIp ? ` · 局域网 ${lanIp}${lanPort ? ':' + lanPort : ''}` : '';
  row.innerHTML = `
    <div class="avatar" style="background:${online ? 'var(--accent)' : '#b7c0cc'}">${escapeHtml(name.slice(0, 1))}</div>
    <div class="meta">
      <div class="name">${escapeHtml(name)}${d.self ? ' <span class="badge">本机</span>' : ''}</div>
      <div class="sub"><span class="badge ${online ? 'on' : ''}">${online ? '在线' : '离线'}</span>
        设备码 ${escapeHtml(id)}${relay ? ' · 中继 ' + escapeHtml(relay) : ''}${lanText}</div>
    </div>
    <div class="ops">
      <button class="btn text" data-act="lan"${lanIp ? '' : ' disabled'}>直连</button>
      <button class="btn text" data-act="relay"${relay ? '' : ' disabled'}>中继</button>
      <button class="btn text" data-act="unbind">解绑</button>
    </div>`;

  // 局域网直连：填 IP + 端口
  row.querySelector('[data-act="lan"]').onclick = () => {
    setMode('lan');
    $('peerId').value = lanIp;
    $('peerPort').value = lanPort || 8899;
    showPage('assist');
    $('peerPin').focus();
    log(`已填入 ${name} 的局域网地址 ${lanIp}:${lanPort || 8899}，补上识别码后连接`);
  };

  // 公网中继：填中继服务器 + 端口 + 设备码
  row.querySelector('[data-act="relay"]').onclick = () => {
    setMode('relay');
    $('peerDevice').value = relay;
    if (d.relayHost) {
      $('peerId').value = d.relayHost;
      $('peerPort').value = d.relayPort || 9443;
      log(`已填入 ${name} 的中继参数（${d.relayHost}:${d.relayPort || 9443} · 设备码 ${relay}），补上识别码后连接`);
    } else {
      log(`已填入 ${name} 的中继设备码 ${relay}，中继服务器地址请手填`);
    }
    showPage('assist');
    $('peerPin').focus();
  };

  row.querySelector('[data-act="unbind"]').onclick = async () => {
    try {
      await invoke('acct_unbind', { deviceId: id });
      log('已解绑设备 ' + id);
      await loadAcct();
      renderAccount();
      renderDevices();
    } catch (e) { log('解绑失败: ' + e); }
  };
  if (opts.noUnbind) row.querySelector('[data-act="unbind"]').remove();
  if (opts.selfOnly) {
    row.querySelector('[data-act="lan"]').remove();
    row.querySelector('[data-act="relay"]').remove();
  }
  return row;
}

async function renderDevices() {
  const local = loadList(LS_RECENT);
  const box = $('deviceList');
  box.innerHTML = '';
  const acct = state.acct && state.acct.loggedIn ? await refreshAcctDevices() : [];
  const loggedIn = !!(state.acct && state.acct.loggedIn);

  if (loggedIn) {
    const head = document.createElement('div');
    head.className = 'section-title';
    head.style.cssText = 'font-size:12px;color:var(--text-sub);padding:4px 4px 6px';
    head.textContent = '账号设备';
    box.appendChild(head);
    if (!acct.length) {
      const hint = document.createElement('div');
      hint.className = 'empty show';
      hint.textContent = '这个账号还没有设备 · 在被控机器上绑定后自动出现';
      box.appendChild(hint);
    } else {
      acct.forEach((d) => box.appendChild(acctDeviceRow(d, { selfOnly: d.self })));
    }
  }

  if (local.length) {
    const head = document.createElement('div');
    head.className = 'section-title';
    head.style.cssText = 'font-size:12px;color:var(--text-sub);padding:12px 4px 6px';
    head.textContent = '本机连接记录';
    box.appendChild(head);
  }

  local.forEach((e, i) => {
    const name = e.relay ? `设备码 ${e.deviceCode || '••••'}` : e.host;
    const row = document.createElement('div');
    row.className = 'row local';
    row.innerHTML = `
      <div class="avatar">${escapeHtml((name || '?').slice(0, 1))}</div>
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
  // 只给本机记录行绑事件，不要覆盖账号设备行的按钮
  box.querySelectorAll('.row.local button[data-act]').forEach((b) => {
    b.onclick = () => {
      const l = loadList(LS_RECENT);
      const e = l[+b.dataset.i];
      if (!e) return;
      if (b.dataset.act === 'del') {
        l.splice(+b.dataset.i, 1);
        saveList(LS_RECENT, l);
        renderDevices();
        return;
      }
      fillPeer(e);
      showPage('assist');
      doConnect();
    };
  });

  $('deviceEmpty').classList.toggle('show', !local.length && !acct.length);
  $('deviceEmpty').textContent = loggedIn
    ? '账号里没有设备，本机也没有连接记录'
    : '暂无设备 · 登录账号后这里会列出你的设备';
}

function fillPeer(e) {
  $('peerId').value = e.host || '';
  $('peerPort').value = e.port || 8899;
  $('peerPin').value = e.pin || '';
  setMode(e.relay ? 'relay' : 'lan');
  if (e.relay) $('peerDevice').value = e.deviceCode || '';
}

/* ---------------- 收藏 ---------------- */
function renderFav() {
  const list = loadList(LS_FAV);
  const box = $('favList');
  box.innerHTML = '';
  $('favEmpty').classList.toggle('show', list.length === 0);
  list.forEach((e, i) => {
    const row = document.createElement('div');
    row.className = 'row';
    row.innerHTML = `
      <div class="avatar">${escapeHtml((e.host || '?').slice(0, 1))}</div>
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
      if (!e) return;
      if (b.dataset.act === 'del') {
        l.splice(+b.dataset.i, 1);
        saveList(LS_FAV, l);
        renderFav();
        return;
      }
      fillPeer({ host: e.host, port: e.port, pin: e.pin, relay: false });
      showPage('assist');
      doConnect();
    };
  });
}

$('addFav').onclick = () => {
  const host = $('peerId').value.trim();
  const port = parseInt($('peerPort').value.trim() || '8899', 10);
  if (!host) { setStatus('先在「开始协助」里填好设备 ID', 'var(--warn)'); showPage('assist'); return; }
  const l = loadList(LS_FAV).filter((e) => e.host !== host || e.port !== port);
  l.unshift({ host, port, pin: $('peerPin').value.trim() });
  saveList(LS_FAV, l);
  renderFav();
};

/* ---------------- 最近记录 chips ---------------- */
function renderChips() {
  const list = loadList(LS_RECENT);
  const box = $('recentChips');
  box.innerHTML = '';
  if (!list.length) { box.innerHTML = '<span class="hint">还没有记录</span>'; return; }
  list.forEach((e) => {
    const b = document.createElement('button');
    b.className = 'chip';
    b.textContent = e.relay ? `中继 ${e.deviceCode}` : `${e.host}:${e.port}`;
    b.onclick = () => fillPeer(e);
    box.appendChild(b);
  });
}

$('clearRecent').onclick = () => {
  localStorage.removeItem(LS_RECENT);
  renderDevices();
  renderChips();
};

/* ---------------- 模式与连接 ---------------- */
function setMode(mode) {
  state.relay = mode === 'relay';
  document.querySelectorAll('#modeSeg .seg-item').forEach((b) => b.classList.toggle('active', b.dataset.mode === mode));
  $('peerDevice').disabled = !state.relay;
}
document.querySelectorAll('#modeSeg .seg-item').forEach((b) => { b.onclick = () => setMode(b.dataset.mode); });

function setStatus(text, color) {
  const el = $('connStatus');
  el.textContent = text;
  el.style.color = color || 'var(--text-sub)';
}

async function doConnect() {
  const host = $('peerId').value.trim();
  const port = parseInt($('peerPort').value.trim() || '0', 10);
  const pin = $('peerPin').value.trim();
  if (!host) { setStatus('请先填设备 ID', 'var(--danger)'); return; }
  if (!port || port <= 0 || port >= 65536) { setStatus('端口不合法', 'var(--danger)'); return; }
  const relay = document.querySelector('#modeSeg .seg-item.active').dataset.mode === 'relay';
  const deviceCode = $('peerDevice').value.trim();
  const tls = $('tlsCheck').checked;
  setStatus('连接中…', 'var(--text-sub)');
  try {
    await invoke('connect', { host, port, pin, relay, deviceCode, tls });
    remember({ host, port, pin, relay, deviceCode, at: Date.now() });
    renderDevices();
    renderChips();
  } catch (e) {
    setStatus('连接失败: ' + e, 'var(--danger)');
    log('连接失败: ' + e);
  }
}
$('connectBtn').onclick = doConnect;

/* ---------------- 本机识别码 / 允许被控 ---------------- */
$('allowCtrl').onchange = () => {
  const on = $('allowCtrl').checked;
  invoke('host_toggle', { on })
    .then(() => log(on ? '已开启被控服务，等待控制端接入' : '已关闭被控服务'))
    .catch((e) => { log('被控服务失败: ' + e); $('allowCtrl').checked = false; });
};
$('btnDisconnectAll').onclick = () => {
  invoke('host_disconnect_all')
    .then(() => log('已断开所有远控'))
    .catch((e) => log('断开失败: ' + e));
};

$('copyShare').onclick = async () => {
  const pin = $('selfPin').textContent.trim();
  if (!pin || pin === '------') { log('被控服务还没启动，没有可复制的识别码'); return; }
  try {
    await navigator.clipboard.writeText(`VANTA 识别码 ${pin}`);
    log('已复制识别码 ' + pin);
  } catch { log('复制失败'); }
};

/* ---------------- 账号 ---------------- */
async function loadAcct() {
  try { state.acct = await invoke('acct_status'); } catch { state.acct = null; }
  return state.acct;
}

function renderAccount() {
  const a = state.acct;
  const logged = !!(a && a.loggedIn);
  $('sideAvatar').textContent = logged ? (a.nickname || a.account || '?').slice(0, 1) : '登';
  $('sideName').textContent = logged ? (a.nickname || a.account) : '未登录';
  $('sideSub').textContent = logged
    ? (a.hasDevice ? '本机已绑定账号设备' : '本机未绑定账号设备')
    : '登录后同步设备列表';
  $('sideAcctBtn').textContent = logged ? '管理' : '登录';

  $('acctLoginPane').hidden = logged;
  $('acctHome').hidden = !logged;
  if (!logged) {
    if (!$('acctServer').value) $('acctServer').value = (a && a.server) || 'http://127.0.0.1:9100';
    return;
  }
  $('acctHomeName').textContent = a.nickname || a.account;
  $('acctHomeId').textContent = a.account;
  $('acctHomeServer').textContent = a.server || '—';
  $('acctHomeDevice').textContent = a.deviceId || '未绑定';
  $('acctBind').disabled = !!a.hasDevice;
  $('acctBind').textContent = a.hasDevice ? '本机已绑定' : '绑定本机为账号设备';
  refreshAcctSelf();
  renderAcctDeviceList();
}

async function refreshAcctSelf() {
  const a = state.acct;
  if (!a || !a.loggedIn || !a.hasDevice) { $('acctHomeRelay').textContent = '—'; return; }
  try {
    const d = await invoke('acct_find', { deviceId: a.deviceId });
    $('acctHomeRelay').textContent = d.relayCode
      ? `${d.relayCode}（${d.online ? '在线' : '离线'}）`
      : (d.online ? '未上报（被控服务没开）' : '—');
    $('acctHomeHint').textContent = d.online
      ? `最近上报 ${new Date(d.lastSeen).toLocaleTimeString('zh-CN', { hour12: false })}`
      : '账号服务还没收到心跳，启动被控服务后每 20 秒上报一次';
  } catch (e) {
    $('acctHomeRelay').textContent = '—';
    $('acctHomeHint').textContent = '查询失败: ' + e;
  }
}

async function renderAcctDeviceList() {
  const box = $('acctDeviceList');
  box.innerHTML = '';
  if (!state.acct || !state.acct.loggedIn) { $('acctDeviceEmpty').classList.add('show'); return; }
  const list = await refreshAcctDevices();
  $('acctDeviceEmpty').classList.toggle('show', list.length === 0);
  list.forEach((d) => box.appendChild(acctDeviceRow(d, { selfOnly: d.self })));
  setTimeout(refreshAcctSelf, 300);
}

/* 登录 / 注册切换 */
document.querySelectorAll('#acctSeg .seg-item').forEach((b) => {
  b.onclick = () => {
    state.acctMode = b.dataset.mode;
    document.querySelectorAll('#acctSeg .seg-item').forEach((x) => x.classList.toggle('active', x === b));
    const reg = state.acctMode === 'register';
    $('acctNickField').hidden = !reg;
    $('acctSubmit').textContent = reg ? '注册' : '登录';
  };
});

$('acctSubmit').onclick = async () => {
  const server = $('acctServer').value.trim();
  const account = $('acctAccount').value.trim();
  const password = $('acctPassword').value;
  const nickname = $('acctNickname').value.trim();
  const setSt = (t, c) => { $('acctStatus').textContent = t; $('acctStatus').style.color = c || 'var(--text-sub)'; };
  if (!account) { setSt('请填账号', 'var(--danger)'); return; }
  if (password.length < 6) { setSt('密码至少 6 位', 'var(--danger)'); return; }
  setSt(state.acctMode === 'register' ? '注册中…' : '登录中…');
  $('acctSubmit').disabled = true;
  try {
    const r = state.acctMode === 'register'
      ? await invoke('acct_register', { server, account, password, nickname })
      : await invoke('acct_login', { server, account, password });
    state.acct = r;
    setSt('');
    $('acctPassword').value = '';
    log((state.acctMode === 'register' ? '注册并登录成功：' : '登录成功：') + (r.nickname || r.account));
    renderAccount();
    renderDevices();
  } catch (e) {
    setSt(String(e), 'var(--danger)');
  } finally {
    $('acctSubmit').disabled = false;
  }
};

$('acctBind').onclick = async () => {
  $('acctBind').disabled = true;
  try {
    const name = await invoke('host_name');
    state.acct = await invoke('acct_bind_device', { name });
    log('已绑定本机为账号设备 ' + state.acct.deviceId);
    await invoke('acct_heartbeat_now').catch(() => {});
    renderAccount();
    renderDevices();
  } catch (e) {
    log('绑定失败: ' + e);
    $('acctBind').disabled = false;
  }
};

$('acctHeartbeat').onclick = async () => {
  try {
    await invoke('acct_heartbeat_now');
    log('已上报在线状态');
    refreshAcctSelf();
  } catch (e) { log('上报失败: ' + e); }
};

$('acctLogout').onclick = async () => {
  try {
    await invoke('acct_logout');
    await loadAcct();
    state.acctDevices = [];
    log('已退出账号');
    renderAccount();
    renderDevices();
  } catch (e) { log('退出失败: ' + e); }
};

$('sideAccount').onclick = (ev) => {
  if (ev.target.id === 'sideAcctBtn') ev.stopPropagation();
  showPage('account');
};
$('sideAcctBtn').onclick = (ev) => { ev.stopPropagation(); showPage('account'); };


document.querySelectorAll('#qualityGrid .q').forEach((b) => {
  b.onclick = () => {
    invoke('set_quality', { bitrate: +b.dataset.br, drop: +b.dataset.div })
      .then(() => { $('statQuality').textContent = b.textContent; log(`画质: ${b.textContent}`); })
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
document.querySelectorAll('.toolbar .btn').forEach((b) => {
  b.onclick = () => invoke('send_key', { code: +b.dataset.key }).catch(() => {});
});
$('clipWrite').onclick = () => {
  const text = $('clipInput').value;
  if (!text) { log('剪贴板内容为空'); return; }
  invoke('clip_set', { text })
    .then(() => {
      log('已写入被控端剪贴板（' + text.length + ' 字）');
      return sendRemoteText(text);
    })
    .catch((e) => log('写剪贴板失败: ' + e));
};

/** 按「文字整段发送」设置决定一次发整段还是逐字符发 */
async function sendRemoteText(text) {
  const whole = !state.settings || state.settings.textWhole !== false;
  if (whole) {
    await invoke('send_text', { text });
    return;
  }
  for (const ch of text) {
    await invoke('send_text', { text: ch }).catch(() => {});
    await new Promise((r) => setTimeout(r, 25));
  }
}
$('clipRead').onclick = () => {
  invoke('clip_get').then(() => log('已请求读取被控端剪贴板')).catch((e) => log('读取失败: ' + e));
};

/* 画面：canvas + 触摸映射 */
const canvas = $('canvas');
const ctx = canvas.getContext('2d', { alpha: false });
const screenEl = $('screen');
const canvasReady = () => state.connected && canvas.style.display !== 'none';

function toRemote(ev) {
  const rect = canvas.getBoundingClientRect();
  const rx = ((ev.clientX - rect.left) / rect.width) * state.remoteW;
  const ry = ((ev.clientY - rect.top) / rect.height) * state.remoteH;
  return [
    Math.round(Math.max(0, Math.min(state.remoteW - 1, rx))),
    Math.round(Math.max(0, Math.min(state.remoteH - 1, ry))),
  ];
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
  if (canvasReady()) invoke('send_touch', { x: 0, y: 0, action: 0 }).catch(() => {});
});
screenEl.addEventListener('contextmenu', (ev) => {
  ev.preventDefault();
  if (canvasReady()) invoke('send_key', { code: 4 }).catch(() => {});
});
/* 会话快捷键：Ctrl+Alt+1~6 切画质、Ctrl+Alt+D 断开、Ctrl+Alt+V 粘贴 */
const HOTKEY_QUALITY = {
  '1': [2000000, 3, '极省流'],
  '2': [3000000, 2, '省流'],
  '3': [4000000, 1, '标准'],
  '4': [6000000, 1, '流畅'],
  '5': [8000000, 1, '高清'],
  '6': [16000000, 1, '极高'],
};

window.addEventListener('keydown', (ev) => {
  if (!state.connected) return;
  const hot = !state.settings || state.settings.hotkeys !== false;
  if (hot && ev.ctrlKey && ev.altKey) {
    const key = ev.key.toLowerCase();
    if (HOTKEY_QUALITY[key]) {
      ev.preventDefault();
      const [br, div, label] = HOTKEY_QUALITY[key];
      invoke('set_quality', { bitrate: br, drop: div })
        .then(() => { $('statQuality').textContent = label; log('快捷键切画质：' + label); })
        .catch(() => {});
      return;
    }
    if (key === 'd') {
      ev.preventDefault();
      invoke('disconnect', { reason: '快捷键断开' }).catch(() => {});
      return;
    }
    if (key === 'v') {
      ev.preventDefault();
      invoke('clip_get').catch(() => {});
      return;
    }
  }
  if (ev.key === 'Escape') { invoke('send_key', { code: 4 }).catch(() => {}); return; }
  if (ev.key.length === 1 && ev.key >= ' ' && ev.key <= '~') {
    invoke('send_text', { text: ev.key }).catch(() => {});
  }
});

/* ---------------- 设置页（标签页 + 图标行 + 开关，对照 UU） ---------------- */
const SETTING_ROWS = {
  general: [
    { key: 'autoStart', icon: '⚡', title: '开机自动启动', sub: '登录 Windows 时自动启动 VANTA（写注册表 Run 键）' },
    { key: 'autoHost', icon: '▶', title: '启动时自动开启被控服务', sub: '打开 VANTA 就把本机设为可被控，识别码随即生成' },
    { key: 'preventSleep', icon: '☾', title: '防止电脑休眠', sub: '被控服务运行期间阻止系统自动休眠' },
    { type: 'update', icon: '↑', title: '检查更新', sub: '' },
    { type: 'quality', icon: '◲', title: '默认画质', sub: '连上后自动套用的画质档位' },
  ],
  security: [
    { key: 'fixedPin', icon: '▣', title: '使用固定识别码', sub: '关闭时每次启动随机生成 6 位识别码', pin: true },
    { key: 'allowClipboard', icon: '▤', title: '允许控制端同步剪贴板', sub: '关闭后控制端的复制/粘贴会被直接拒绝' },
    { key: 'allowInput', icon: '⌨', title: '允许控制端发送按键与文字', sub: '关闭后只保留触摸操作' },
    { type: 'kick', icon: '✕', title: '断开所有远控', sub: '立即踢掉当前正在控制本机的设备' },
  ],
  keyboard: [
    { key: 'hotkeys', icon: '⌘', title: '会话快捷键', sub: 'Ctrl+Alt+1~6 切画质 · Ctrl+Alt+D 断开 · Ctrl+Alt+V 粘贴' },
    { key: 'textWhole', icon: '↵', title: '文字整段发送', sub: '关闭后逐字符发送，兼容个别输入框' },
    { type: 'info', icon: 'i', title: '快捷键只在会话页生效', sub: '鼠标左键=点击、右键=返回、Esc=返回、滚轮暂不转发' },
  ],
  network: [
    { type: 'hostPort', icon: '⌗', title: '被控端监听端口', sub: '控制端局域网直连时用的端口' },
    { type: 'relay', icon: '⇄', title: '默认中继服务器', sub: '留空则每次手填；填了会随心跳上报给账号服务' },
    { type: 'acctServer', icon: '☁', title: '内置账号服务', sub: '' },
    { type: 'acctAddr', icon: '◈', title: '账号服务地址', sub: '' },
    { type: 'dataDir', icon: '▤', title: '数据目录', sub: '' },
  ],
};

const QUALITY_PRESETS = {
  low: { label: '省流', br: 3000000, div: 2 },
  std: { label: '标准', br: 6000000, div: 1 },
  high: { label: '高清', br: 12000000, div: 1 },
};

let settingsTab = 'general';

async function loadSettings() {
  try {
    state.settings = await invoke('settings_get');
  } catch (e) {
    log('读取设置失败: ' + e);
    return;
  }
  renderSettings();
}

async function saveSettings(patch) {
  const merged = { ...(state.settings || {}), ...patch };
  const payload = {};
  for (const k of ['autoStart', 'autoHost', 'preventSleep', 'fixedPin', 'customPin',
                   'allowClipboard', 'allowInput', 'hotkeys', 'textWhole',
                   'hostPort', 'relayHost', 'relayPort', 'relayTls', 'quality']) {
    if (merged[k] !== undefined) payload[k] = merged[k];
  }
  try {
    state.settings = await invoke('settings_save', { settings: payload });
    log('设置已保存');
    renderSettings();
  } catch (e) {
    log('保存设置失败: ' + e);
  }
}

function switchEl(checked, onChange) {
  const label = document.createElement('label');
  label.className = 'switch';
  const input = document.createElement('input');
  input.type = 'checkbox';
  input.checked = !!checked;
  input.onchange = () => onChange(input.checked);
  const track = document.createElement('span');
  track.className = 'track';
  label.appendChild(input);
  label.appendChild(track);
  return label;
}

function textInput(value, opts, onCommit) {
  const o = opts || {};
  const input = document.createElement('input');
  input.type = o.password ? 'password' : 'text';
  input.value = value == null ? '' : String(value);
  if (o.wide) input.className = 'wide';
  if (o.narrow) input.className = 'narrow';
  if (o.placeholder) input.placeholder = o.placeholder;
  input.onchange = () => onCommit(input.value.trim());
  return input;
}

function makeRow(icon, title, sub, ctrlEl, subClass) {
  const row = document.createElement('div');
  row.className = 'srow';
  const ic = document.createElement('div');
  ic.className = 'sicon';
  ic.textContent = icon || '•';
  row.appendChild(ic);
  const text = document.createElement('div');
  text.className = 'stext';
  const t = document.createElement('div');
  t.className = 'stitle';
  t.textContent = title;
  text.appendChild(t);
  if (sub) {
    const s = document.createElement('div');
    s.className = 'ssub' + (subClass ? ' ' + subClass : '');
    s.textContent = sub;
    text.appendChild(s);
  }
  row.appendChild(text);
  const ctrl = document.createElement('div');
  ctrl.className = 'sctrl';
  if (ctrlEl) {
    if (Array.isArray(ctrlEl)) ctrlEl.forEach((c) => ctrl.appendChild(c));
    else ctrl.appendChild(ctrlEl);
  }
  row.appendChild(ctrl);
  return row;
}

function buttonEl(text, onClick, cls) {
  const b = document.createElement('button');
  b.className = 'btn ' + (cls || 'text');
  b.textContent = text;
  b.onclick = onClick;
  return b;
}

function segEl(options, current, onPick) {
  const seg = document.createElement('div');
  seg.className = 'seg';
  options.forEach((pair) => {
    const b = document.createElement('button');
    b.className = 'seg-item' + (pair[0] === current ? ' active' : '');
    b.textContent = pair[1];
    b.onclick = () => onPick(pair[0]);
    seg.appendChild(b);
  });
  return seg;
}

function askPin(current) {
  const v = window.prompt('设置 6 位数字识别码', current || '');
  if (v === null) return null;
  const pin = v.replace(/\D/g, '').slice(0, 6);
  if (pin.length !== 6) { log('识别码要 6 位数字'); return null; }
  return pin;
}

async function renderSettings() {
  const s = state.settings;
  if (!s) return;
  $('settingsPath').textContent = s.settingsPath ? '设置保存在 ' + s.settingsPath : '';

  let acctSrv = null, acct = null;
  try { acctSrv = await invoke('acct_server_status'); } catch { }
  try { acct = await invoke('acct_status'); } catch { }

  for (const tab of ['general', 'security', 'keyboard', 'network']) {
    const box = $('set' + tab[0].toUpperCase() + tab.slice(1));
    if (!box) continue;
    box.innerHTML = '';
    box.hidden = tab !== settingsTab;
    for (const def of SETTING_ROWS[tab]) box.appendChild(buildRow(def, s, acctSrv, acct));
  }
  document.querySelectorAll('#setTabs .tab').forEach((b) => {
    b.classList.toggle('active', b.dataset.tab === settingsTab);
  });
}

function buildRow(def, s, acctSrv, acct) {
  switch (def.type) {
    case 'update':
      return makeRow(def.icon, def.title,
        `当前版本 ${s.version || '?'} · 有新版本时到 GitHub 下载安装包`,
        buttonEl('检查更新', () => invoke('open_url', {
          url: 'https://github.com/juba-zhang/vanta-remote/releases/latest',
        }).then(() => log('已在浏览器打开 Releases 页面')).catch((e) => log('打开失败: ' + e))));

    case 'quality': {
      const cur = QUALITY_PRESETS[s.quality] ? s.quality : 'std';
      return makeRow(def.icon, def.title, `${def.sub} · 当前：${QUALITY_PRESETS[cur].label}`,
        segEl([['low', '省流'], ['std', '标准'], ['high', '高清']], cur, (v) => {
          saveSettings({ quality: v });
          log('默认画质：' + QUALITY_PRESETS[v].label);
        }));
    }

    case 'kick':
      return makeRow(def.icon, def.title, def.sub,
        buttonEl('断开', () => invoke('host_disconnect_all')
          .then(() => log('已断开所有远控'))
          .catch((e) => log('断开失败: ' + e)), 'ghost'));

    case 'info':
      return makeRow(def.icon, def.title, def.sub);

    case 'hostPort':
      return makeRow(def.icon, def.title, def.sub,
        textInput(s.hostPort, { narrow: true }, (v) => {
          const p = parseInt(v, 10);
          if (!p || p < 1024 || p > 65535) { log('端口要 1024-65535'); return; }
          saveSettings({ hostPort: p });
          log('被控端端口改为 ' + p + '（下次开启被控服务生效）');
        }));

    case 'relay': {
      const hostEl = textInput(s.relayHost, { wide: true, placeholder: 'relay.example.com' }, (v) => {
        saveSettings({ relayHost: v });
        log(v ? '默认中继服务器：' + v : '已清空默认中继服务器');
      });
      const portEl = textInput(s.relayPort, { narrow: true }, (v) => {
        const p = parseInt(v, 10);
        if (!p || p > 65535) { log('端口不合法'); return; }
        saveSettings({ relayPort: p });
      });
      const tlsSw = switchEl(s.relayTls, (on) => { saveSettings({ relayTls: on }); log(on ? '中继默认走 TLS' : '中继默认明文'); });
      return makeRow(def.icon, def.title, def.sub, [hostEl, portEl, tlsSw]);
    }

    case 'acctServer': {
      const running = !!(acctSrv && acctSrv.running);
      const sub = running
        ? `运行中 · ${acctSrv.url}（PID ${acctSrv.pid}）`
        : '未运行 · 安装包自带的账号服务，点「启动」即可';
      const btn = running
        ? buttonEl('停止', async () => {
            try { await invoke('acct_server_stop'); log('账号服务已停止'); } catch (e) { log('停止失败: ' + e); }
            renderSettings();
          }, 'ghost')
        : buttonEl('启动', async () => {
            const port = (acctSrv && acctSrv.port) || 9100;
            try {
              await invoke('acct_server_start', { port });
              log(`账号服务已启动：http://127.0.0.1:${port}`);
            } catch (e) { log('启动失败: ' + e); }
            renderSettings();
          }, 'primary');
      return makeRow(def.icon, def.title, sub, btn, running ? 'ok' : '');
    }

    case 'acctAddr': {
      const addr = (acct && acct.server) || 'http://127.0.0.1:9100';
      const who = acct && acct.loggedIn ? `已登录 ${acct.nickname || acct.account}` : '未登录';
      return makeRow(def.icon, def.title, `${addr} · ${who}`, buttonEl('去账号页', () => showPage('account')));
    }

    case 'dataDir':
      return makeRow(def.icon, def.title,
        `设置：${s.settingsPath || '—'}　账号：${(acctSrv && acctSrv.dataDir) || '—'}`);

    default: {
      const sw = switchEl(s[def.key], (on) => {
        const patch = { [def.key]: on };
        if (def.key === 'fixedPin' && on && !s.customPin) {
          const pin = askPin(s.customPin);
          if (!pin) { log('没设置识别码，固定识别码保持关闭'); return; }
          patch.customPin = pin;
        }
        saveSettings(patch);
        if (def.key === 'autoStart') log(on ? '已加入开机自启（注册表 Run 键）' : '已取消开机自启');
      });
      const ctrls = [];
      if (def.pin) {
        ctrls.push(buttonEl(s.customPin || '设置识别码', () => {
          const pin = askPin(s.customPin);
          if (!pin) return;
          saveSettings({ fixedPin: true, customPin: pin });
          log('固定识别码已设为 ' + pin + '（下次开启被控服务生效）');
        }));
      }
      ctrls.push(sw);
      let sub = def.sub;
      if (def.key === 'autoStart') sub += s.autoStartReal ? '（注册表项已存在）' : '（注册表里暂无）';
      return makeRow(def.icon, def.title, sub, ctrls.length === 1 ? ctrls[0] : ctrls);
    }
  }
}

document.querySelectorAll('#setTabs .tab').forEach((b) => {
  b.onclick = () => {
    settingsTab = b.dataset.tab;
    renderSettings();
  };
});

// 兼容旧入口：设置页刷新
async function refreshAcctServer() {
  if (state.page === 'settings') await loadSettings();
}

/* ---------------- 文件页 ---------------- */
let currentPath = '';
const parentOf = (p) => { if (!p || p === '/') return ''; const i = p.lastIndexOf('/'); return i <= 0 ? '' : p.slice(0, i); };
const joinPath = (dir, name) => (name && name.startsWith('/') ? name : (dir ? dir + '/' + name : '/' + name));
const human = (n) => (n < 1024 ? n + ' B' : n < 1048576 ? (n / 1024).toFixed(0) + ' KB' : (n / 1048576).toFixed(1) + ' MB');

function refreshFiles() {
  if (!state.connected) {
    $('fileEmpty').classList.add('show');
    $('fileEmpty').textContent = '未连接，先连上被控端再看文件';
    $('fileList').innerHTML = '';
    return;
  }
  invoke('file_list', { path: currentPath }).catch((e) => log('列目录失败: ' + e));
}

function renderFiles(path, rows) {
  currentPath = path || '';
  $('filePath').textContent = currentPath || '/';
  const box = $('fileList');
  box.innerHTML = '';
  $('fileEmpty').classList.toggle('show', rows.length === 0);
  if (!rows.length) $('fileEmpty').textContent = '（目录为空或没有权限）';
  rows.forEach((r) => {
    const div = document.createElement('div');
    div.className = 'row';
    div.innerHTML = `
      <div class="avatar" style="background:${r.dir ? '#4A9CFF' : '#8B95A5'}">${r.dir ? '📁' : '📄'}</div>
      <div class="meta">
        <div class="name">${escapeHtml(r.name)}</div>
        <div class="sub">${r.dir ? '目录' : human(r.size)}</div>
      </div>
      <div class="ops"><button class="btn text">${r.dir ? '打开' : '下载'}</button></div>`;
    div.querySelector('button').onclick = () => {
      const full = joinPath(currentPath, r.name);
      if (r.dir) { currentPath = full; refreshFiles(); }
      else {
        invoke('file_pull', { path: full })
          .then(() => { $('pullStatus').textContent = '开始下载 ' + r.name; log('开始下载 ' + full); })
          .catch((e) => log('下载失败: ' + e));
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

/* ---------------- 帧率统计 ---------------- */
let frameCount = 0;
let frameBytes = 0;
let hostStatsAt = 0;
let lastSeq = 0;
setInterval(() => {
  if (!state.connected) { frameCount = 0; frameBytes = 0; return; }
  const fps = frameCount;
  const kbps = Math.round((frameBytes * 8) / 1000);
  frameCount = 0;
  frameBytes = 0;
  if (Date.now() - hostStatsAt > 2000) {
    $('sessionStats').textContent = fps > 0 ? `● ${fps} fps · ${kbps} kbps` : '● 等待画面…';
    $('statFps').textContent = fps > 0 ? fps : '--';
    $('statKbps').textContent = kbps > 0 ? kbps + ' kbps' : '--';
  }
}, 1000);

/* ---------------- 事件 ---------------- */
async function boot() {
  await listen('vanta:log', (e) => log(e.payload.msg));
  await listen('vanta:stats', (e) => {
    if (e.payload.fps > 0) {
      hostStatsAt = Date.now();
      $('sessionStats').textContent = `● ${e.payload.fps} fps · ${e.payload.kbps} kbps`;
      $('statFps').textContent = e.payload.fps;
      $('statKbps').textContent = e.payload.kbps + ' kbps';
    }
  });
  await listen('vanta:files', (e) => renderFiles(e.payload.path, e.payload.rows || []));
  await listen('vanta:pull', (e) => {
    const p = e.payload;
    if (p.state === 'begin') $('pullStatus').textContent = '正在接收 ' + p.name;
    if (p.state === 'done') $('pullStatus').textContent = '已保存到 Downloads\\VANTA';
    if (p.state === 'error') $('pullStatus').textContent = '下载失败：' + p.msg;
  });
  await listen('vanta:clip', (e) => {
    $('clipInput').value = e.payload.text || '';
    log('已读取被控端剪贴板（' + ((e.payload.text || '').length) + ' 字）');
  });
  await listen('vanta:host', (e) => {
    // 被控中状态：整窗切到蓝色主视觉（对照 UU）
    const p = e.payload;
    { const h = document.querySelector('#page-devices h1'); if (h) h.textContent = 'HOST-' + (p.state || '?'); }
    if (p.state === 'controlled') {
      $('mainBody').style.display = 'none';
      $('controlledPage').hidden = false;
      $('selfPin').textContent = p.pin || '------';
      $('ctrlSub').textContent = '当前有 1 台设备正在控制此电脑';
      const box = $('ctrlDevices');
      const name = p.device || '未知设备';
      box.innerHTML = `
        <div class="row">
          <div class="avatar">${escapeHtml((name || '?').slice(0, 1))}</div>
          <div class="meta">
            <div class="name">${escapeHtml(name)}</div>
            <div class="sub">远程控制 · 连接时长 <span id="ctrlElapsed">00:00:00</span></div>
          </div>
        </div>`;
      ctrlSeconds = p.seconds || 0;
      startCtrlTimer(ctrlSeconds);
    } else {
      $('controlledPage').hidden = true;
      $('mainBody').style.display = 'flex';
      stopCtrlTimer();
      $('selfPin').textContent = p.pin || '------';
      $('ctrlDevices').innerHTML = '';
    }
  });
  await listen('vanta:connected', (e) => {
    state.connected = true;
    state.remoteW = e.payload.width || 1600;
    state.remoteH = e.payload.height || 900;
    $('sessionDev').textContent = e.payload.device || '已连接';
    $('screenHint').style.display = '';
    $('screenHint').textContent = '正在被控制';
    setStatus('已连接 ' + (e.payload.device || ''), 'var(--ok)');
    showPage('session');
    currentPath = '';
    setTimeout(() => invoke('file_list', { path: '' }).catch(() => {}), 600);
    // 套用设置里的默认画质
    const q = QUALITY_PRESETS[(state.settings && state.settings.quality) || 'std'];
    if (q) {
      invoke('set_quality', { bitrate: q.br, drop: q.div })
        .then(() => { $('statQuality').textContent = q.label; log('已套用默认画质：' + q.label); })
        .catch(() => {});
    }
  });
  await listen('vanta:closed', (e) => {
    state.connected = false;
    canvas.style.display = 'none';
    $('screenHint').style.display = '';
    $('screenHint').textContent = '已断开，回到「开始协助」重新连接';
    setStatus('已断开：' + (e.payload.reason || ''), 'var(--warn)');
    $('statFps').textContent = '--';
    $('statKbps').textContent = '--';
  });

  // 画面通过二进制 IPC 拉取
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
      const bmp = await createImageBitmap(new Blob([new Uint8Array(buf)], { type: 'image/jpeg' }));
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

  // 解码信息（日志里打一句，设置页已改成开关列表）
  try {
    const info = await invoke('decode_info');
    log(info.ffmpeg ? '画面解码：ffmpeg ' + info.ffmpeg : '画面解码：未找到 ffmpeg，使用 JPEG 直传');
  } catch { }

  // 账号状态
  await loadAcct();
  renderAccount();
  // 设置
  await loadSettings();
  // 账号设备每 30 秒刷新一次在线状态
  setInterval(() => {
    if (state.acct && state.acct.loggedIn && state.page === 'devices') renderDevices();
    if (state.acct && state.acct.loggedIn && state.page === 'account') renderAcctDeviceList();
  }, 30000);

  renderDevices();
  renderChips();
  renderFav();
  showPage('devices');
  log('VANTA 桌面端已启动（Tauri 版）');
}

$('deviceRefresh').onclick = () => renderDevices();

/* 被控计时 */
let ctrlTimerId = null;
let ctrlSeconds = 0;
function fmtTime(s) {
  const hh = String(Math.floor(s / 3600)).padStart(2, '0');
  const mm = String(Math.floor((s % 3600) / 60)).padStart(2, '0');
  const ss = String(s % 60).padStart(2, '0');
  return `${hh}:${mm}:${ss}`;
}
function startCtrlTimer(seconds) {
  stopCtrlTimer();
  ctrlSeconds = seconds;
  $('ctrlTimer').textContent = fmtTime(ctrlSeconds);
  const el = $('ctrlElapsed');
  if (el) el.textContent = fmtTime(ctrlSeconds);
  ctrlTimerId = setInterval(() => {
    ctrlSeconds++;
    $('ctrlTimer').textContent = fmtTime(ctrlSeconds);
    const e2 = $('ctrlElapsed');
    if (e2) e2.textContent = fmtTime(ctrlSeconds);
  }, 1000);
}
function stopCtrlTimer() {
  if (ctrlTimerId) clearInterval(ctrlTimerId);
  ctrlTimerId = null;
}

boot();
