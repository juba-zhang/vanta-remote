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
  if (name === 'settings') loadSettings();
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
let devicesRendering = false;
async function renderDevices() {
  // 并发调用（页面切换 + 定时刷新）会各清空一次再各追加一遍，导致条目重复
  if (devicesRendering) return;
  devicesRendering = true;
  try {
    await renderDevicesInner();
  } finally {
    devicesRendering = false;
  }
}

async function renderDevicesInner() {
  const local = loadList(LS_RECENT);
  const box = $('deviceList');
  box.innerHTML = '';
  const loggedIn = !!(state.acct && state.acct.loggedIn);
  const acct = loggedIn ? await refreshAcctDevices() : [];

  if (loggedIn) {
    const head = document.createElement('div');
    head.className = 'section-title';
    head.style.cssText = 'font-size:12px;color:var(--text-sub);padding:4px 4px 6px';
    head.textContent = '账号设备';
    box.appendChild(head);
    if (!acct.length) {
      const hint = document.createElement('div');
      hint.className = 'empty show';
      hint.textContent = '这个账号还没有设备 · 在被控电脑上打开 VANTA 点「设为被控」';
      box.appendChild(hint);
    } else {
      acct.forEach((d) => box.appendChild(acctDeviceRow(d, { self: d.device_id === state.selfDeviceId })));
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
    : '未登录 · 点左下角「登录」同步你的设备';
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

/* ---------------- 账号（登录 / 注册 / 设备列表） ---------------- */
let acctMode = 'login';

async function loadAcct() {
  try {
    state.acct = await invoke('api_status');
  } catch (e) {
    state.acct = { loggedIn: false, apiBase: '', deviceId: '' };
    log('读取登录状态失败: ' + e);
  }
  return state.acct;
}

function renderAccount() {
  const a = state.acct || { loggedIn: false };
  const logged = !!a.loggedIn;
  $('sideAvatar').textContent = logged ? (a.username || '?').slice(0, 1).toUpperCase() : '登';
  $('sideName').textContent = logged ? a.username : '未登录';
  $('sideSub').textContent = logged ? (a.report && a.report.verifyCode ? '验证码 ' + a.report.verifyCode : '已登录 · 未上报') : '登录后同步设备列表';
  $('sideAcctBtn').textContent = logged ? '管理' : '登录';
  $('apiBaseHint').textContent = a.apiBase ? '服务：' + a.apiBase : '';

  $('acctLoginPane').hidden = logged;
  $('acctHome').hidden = !logged;
  if (!logged) {
    return;
  }
  const r = a.report || {};
  $('acctHomeName').textContent = a.username;
  $('acctHomeUid').textContent = a.uid || '—';
  $('acctHomeRemain').textContent = remainText(a.remainSecs);
  $('acctHomeDevice').textContent = r.deviceId || a.deviceId || '—';
  $('acctHomeCode').textContent = r.verifyCode || '未上报';
  $('acctHomeHint').textContent = r.reporting
    ? `每 ${r.heartbeat || 25} 秒上报一次` + (r.lastError ? ' · 最近一次失败: ' + r.lastError : '')
    : '点「设为被控」开始上报（被控端才会出现在别人的设备列表里）';
  renderAcctDeviceList();
}

function remainText(secs) {
  if (!secs || secs <= 0) return '已过期';
  const d = Math.floor(secs / 86400);
  const h = Math.floor((secs % 86400) / 3600);
  if (d > 0) return `${d} 天 ${h} 小时`;
  return `${Math.max(1, h)} 小时`;
}

document.querySelectorAll('#acctSeg .seg-item').forEach((b) => {
  b.onclick = () => {
    acctMode = b.dataset.mode;
    document.querySelectorAll('#acctSeg .seg-item').forEach((x) => x.classList.toggle('active', x === b));
    $('acctSubmit').textContent = acctMode === 'register' ? '注册并登录' : '登录';
  };
});

$('acctSubmit').onclick = async () => {
  const username = $('acctUsername').value.trim();
  const password = $('acctPassword').value;
  const setSt = (t, c) => { $('acctStatus').textContent = t; $('acctStatus').style.color = c || 'var(--text-sub)'; };
  if (!username) { setSt('请填用户名', 'var(--danger)'); return; }
  if (password.length < 6) { setSt('密码至少 6 位', 'var(--danger)'); return; }
  setSt(acctMode === 'register' ? '注册中…' : '登录中…');
  $('acctSubmit').disabled = true;
  try {
    const r = acctMode === 'register'
      ? await invoke('api_register', { username, password })
      : await invoke('api_login', { username, password });
    setSt('');
    $('acctPassword').value = '';
    state.acct = await invoke('api_status');
    log((acctMode === 'register' ? '注册并登录成功：' : '登录成功：') + (r.username || username));
    renderAccount();
    showPage('devices');
  } catch (e) {
    setSt(String(e), 'var(--danger)');
  } finally {
    $('acctSubmit').disabled = false;
  }
};

$('acctLogout').onclick = async () => {
  try {
    await invoke('api_logout');
    state.acct = await invoke('api_status');
    state.acctDevices = [];
    log('已退出登录');
    renderAccount();
    showPage('account');
  } catch (e) { log('退出失败: ' + e); }
};

$('acctToggleHost').onclick = async () => {
  try {
    const st = await invoke('host_status');
    const on = !st.running;
    await invoke('host_toggle', { on });
    log(on ? '已设为被控，验证码 ' + ((await invoke('host_status')).verifyCode || '') : '已停止被控');
  } catch (e) { log('切换失败: ' + e); }
  state.acct = await invoke('api_status');
  renderAccount();
};

$('acctReportNow').onclick = async () => {
  try {
    const st = await invoke('host_status');
    if (!st.reporting) {
      // 没在跑心跳就开一次被控，顺带完成上报
      await invoke('host_toggle', { on: true });
    } else {
      await invoke('host_status');
    }
    state.acct = await invoke('api_status');
    renderAccount();
    log('已上报，验证码 ' + ((state.acct.report || {}).verifyCode || ''));
  } catch (e) { log('上报失败: ' + e); }
};

/* ---------------- 账号设备列表 ---------------- */
async function refreshAcctDevices() {
  if (!state.acct || !state.acct.loggedIn) { state.acctDevices = []; return []; }
  try {
    const r = await invoke('api_devices');
    state.acctDevices = (r && r.devices) || [];
    state.selfDeviceId = (r && r.deviceId) || '';
  } catch (e) {
    state.acctDevices = [];
    log('拉取设备列表失败: ' + e);
  }
  return state.acctDevices;
}

function acctDeviceRow(d, opts = {}) {
  const name = d.name || d.device_id || '未命名设备';
  const id = d.device_id || '';
  const online = !!d.online;
  const code = d.verify_code || '';
  const isSelf = opts.self || id === state.selfDeviceId;
  const row = document.createElement('div');
  row.className = 'row';
  row.innerHTML = `
    <div class="avatar" style="background:${online ? 'var(--accent)' : '#b7c0cc'}">${escapeHtml(name.slice(0, 1))}</div>
    <div class="meta">
      <div class="name">${escapeHtml(name)}${isSelf ? ' <span class="badge">本机</span>' : ''}</div>
      <div class="sub"><span class="badge ${online ? 'on' : ''}">${online ? '在线' : '离线'}</span>
        设备 ID <span class="mono">${escapeHtml(id)}</span>${code ? ' · 验证码 ' + escapeHtml(code) : ''}</div>
    </div>
    <div class="ops">
      <button class="btn text" data-act="connect"${isSelf ? ' disabled' : ''}>连接</button>
      <button class="btn text" data-act="rename">重命名</button>
      <button class="btn text" data-act="delete"${isSelf ? ' disabled' : ''}>删除</button>
    </div>`;

  row.querySelector('[data-act="connect"]').onclick = () => connectToDevice(d);
  row.querySelector('[data-act="rename"]').onclick = async () => {
    const v = window.prompt('新的设备名', name);
    if (!v || !v.trim()) return;
    try {
      await invoke('api_rename', { deviceId: id, name: v.trim() });
      log('已改名：' + v.trim());
      await refreshAcctDevices();
      renderAccount();
      renderDevices();
    } catch (e) { log('改名失败: ' + e); }
  };
  row.querySelector('[data-act="delete"]').onclick = async () => {
    if (!window.confirm(`确认从账号里删除「${name}」？`)) return;
    try {
      await invoke('api_delete', { deviceId: id });
      log('已删除设备 ' + id);
      await refreshAcctDevices();
      renderAccount();
      renderDevices();
    } catch (e) { log('删除失败: ' + e); }
  };
  return row;
}

/** 连接前用 lookup 校验；同账号免 code，否则让用户填 6 位验证码 */
async function connectToDevice(d) {
  const name = d.name || d.device_id;
  const deviceId = d.device_id;
  const s = state.settings || {};
  let code = '';
  try {
    await invoke('api_lookup', { deviceId, code: '' });
    log(`${name}：同账号免验证码，开始连接`);
  } catch (e) {
    const input = window.prompt(`校验 ${name} 失败（${e}）\n请输入对方显示的 6 位验证码：`, d.verify_code || '');
    if (input === null) return;
    code = (input || '').replace(/\D/g, '').slice(0, 6);
    if (code.length !== 6) { log('验证码要 6 位数字'); return; }
    try {
      await invoke('api_lookup', { deviceId, code });
      log(`${name}：校验通过`);
    } catch (e2) {
      log('校验失败: ' + e2);
      return;
    }
  }

  // 用现有中继/直连：device_id 当设备码，验证码当 PIN
  const relayHost = (s.relayHost || '').trim();
  if (!relayHost) {
    log('还没配中继服务器：设置 → 网络 → 默认中继服务器，或在「开始协助」里手填地址');
    showPage('assist');
    $('peerDevice').value = deviceId;
    if (code) $('peerPin').value = code;
    return;
  }
  setMode('relay');
  $('peerId').value = relayHost;
  $('peerPort').value = s.relayPort || 9000;
  $('peerDevice').value = deviceId;
  $('peerPin').value = code || (d.verify_code || '');
  $('tlsCheck').checked = s.relayTls !== false;
  showPage('assist');
  log(`已填入 ${name} 的中继参数（${relayHost}:${s.relayPort || 9000} · 设备码 ${deviceId}）`);
  doConnect();
}

async function renderAcctDeviceList() {
  const box = $('acctDeviceList');
  if (!box) return;
  box.innerHTML = '';
  if (!state.acct || !state.acct.loggedIn) { $('acctDeviceEmpty').classList.add('show'); return; }
  const list = await refreshAcctDevices();
  $('acctDeviceEmpty').classList.toggle('show', list.length === 0);
  list.forEach((d) => box.appendChild(acctDeviceRow(d)));
}

$('sideAccount').onclick = (ev) => {
  if (ev.target.id === 'sideAcctBtn') ev.stopPropagation();
  showPage('account');
};
$('sideAcctBtn').onclick = (ev) => { ev.stopPropagation(); showPage('account'); };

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
    { type: 'apiAddr', icon: '◈', title: '账号服务地址', sub: '' },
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

  const acct = state.acct || (await loadAcct());

  for (const tab of ['general', 'security', 'keyboard', 'network']) {
    const box = $('set' + tab[0].toUpperCase() + tab.slice(1));
    if (!box) continue;
    box.innerHTML = '';
    box.hidden = tab !== settingsTab;
    for (const def of SETTING_ROWS[tab]) box.appendChild(buildRow(def, s, null, acct));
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

    case 'apiAddr': {
      const addr = (acct && acct.apiBase) || '—';
      const who = acct && acct.loggedIn ? `已登录 ${acct.username}` : '未登录';
      return makeRow(def.icon, def.title, `${addr} · ${who}（常量里改，界面不提供）`);
    }

    case 'dataDir':
      return makeRow(def.icon, def.title,
        `设置：${s.settingsPath || '—'}　账号数据：%APPDATA%\VANTA`);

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

// 设置页刷新入口
async function refreshSettingsPage() {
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

  // 账号状态：没登录就直接进登录页
  await loadAcct();
  renderAccount();
  if (!(state.acct && state.acct.loggedIn)) {
    showPage('account');
    log('未登录：先登录或注册');
  }
  // 设置
  await loadSettings();
  await listen('vanta:report', (e) => {
    const p = e.payload || {};
    if (state.acct) {
      state.acct.report = {
        ...(state.acct.report || {}),
        verifyCode: p.verifyCode || (state.acct.report || {}).verifyCode || '',
        heartbeat: p.heartbeat || 25,
        reporting: true,
        lastError: p.ok ? '' : (p.error || ''),
      };
      renderAccount();
    }
  });
  // 账号设备每 30 秒刷新一次在线状态
  setInterval(() => {
    if (state.acct && state.acct.loggedIn && state.page === 'devices') renderDevices();
    if (state.acct && state.acct.loggedIn && state.page === 'account') renderAcctDeviceList();
  }, 30000);

  renderDevices();
  renderChips();
  renderFav();
  showPage('devices');
  log('VANTA 桌面端已启动 · ' + (await invoke('vanta_version')));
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
