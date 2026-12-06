/* VANTA 桌面端前端 v0.11.0 — macOS 实色窗口版
 * 完整对接 Rust Tauri 后端命令：
 *  - 窗口控制：最小化 / 最大化 / 关闭 + data-tauri-drag-region
 *  - 账号系统：api_status / api_login / api_register / api_logout
 *  - 设备管理：api_devices / device_ping / api_lookup / api_rename / api_delete
 *  - 远程工作区：Canvas 实时帧渲染 + 鼠标触控 & 键盘回传 + 隐私黑屏 + 高清截屏
 *  - 文件传输：local_list / file_list / file_push / file_pull / transfer_status
 */

const invoke = window.__TAURI__.core.invoke;
const listen = window.__TAURI__.event.listen;
const $ = (id) => document.getElementById(id);
const win = window.__TAURI__.window.getCurrentWindow();

const state = {
  page: 'dashboard',
  filter: 'all',
  acct: null,
  devices: [],
  pings: {},
  settings: null,
  connected: false,
  privacy: false,
  quality: true,
  fps: 0,
  kbps: 0,
  wsName: '',
  wsId: '',
  remoteW: 1600,
  remoteH: 900,
  lastSeq: -1,
  localPath: '',
  remotePath: '/sdcard',
  locals: [],
  remotes: [],
  host: null,
  frames: 0,
  bytes: 0,
  totalUp: 0,
  totalDown: 0,
  drawImage: null,
  sessions: [], // 多标签会话列表 [{ id, name, verify, relayCode }]
};

const pageMeta = {
  dashboard: { title: '首页仪表盘', subtitle: '端到端 ChaCha20-Poly1305 加密通道' },
  devices:   { title: '我的设备', subtitle: '统一管理账号下的在线节点' },
  assist:    { title: '远程协助', subtitle: '一次性动态验证码与屏幕共享' },
  workspace: { title: '远程控制工作区', subtitle: '实时桌面流 · 硬件解码' },
  files:     { title: '文件传输', subtitle: '分片校验的点对点文件通道' },
  settings:  { title: '设置', subtitle: '编解码器、网络与安全策略' },
};

/* ==================== 工具函数 ==================== */
function fmtBytes(n) {
  n = Number(n) || 0;
  if (n >= 1024 * 1024 * 1024) return (n / 1024 / 1024 / 1024).toFixed(1) + ' GB';
  if (n >= 1024 * 1024) return (n / 1024 / 1024).toFixed(1) + ' MB';
  if (n >= 1024) return (n / 1024).toFixed(0) + ' KB';
  return n + ' B';
}

function fmtSpeed(n) {
  const v = Number(n) || 0;
  if (v >= 1024 * 1024) return (v / 1024 / 1024).toFixed(1) + ' MB/s';
  if (v >= 1024) return (v / 1024).toFixed(0) + ' KB/s';
  return v.toFixed(0) + ' B/s';
}

let toastTimer = null;
function showToast(message) {
  const banner = $('toastBanner');
  if (!banner) return;
  $('toastMessage').textContent = message;
  banner.classList.remove('opacity-0', 'translate-y-3');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => banner.classList.add('opacity-0', 'translate-y-3'), 2600);
}

function copyText(text, msg) {
  if (!text || text === '—' || text === '未登录') {
    showToast('暂无可复制内容，请先登录账号');
    return;
  }
  const t = document.createElement('textarea');
  t.value = text;
  document.body.appendChild(t);
  t.select();
  try { document.execCommand('copy'); } catch (e) {}
  document.body.removeChild(t);
  showToast(msg || '已复制到剪贴板');
}

function getLocalDeviceId() {
  return (state.acct && state.acct.deviceId) || (state.host && state.host.deviceId) || '';
}

function copyLocalCode(msg) {
  copyText(getLocalDeviceId(), msg);
}

function copyAssistInvite() {
  const id = getLocalDeviceId();
  const h = state.host || {};
  const pin = h.verifyCode || h.pin || '';
  if (!id) {
    showToast('请先登录账号获取本机识别码');
    return;
  }
  const text = pin ? `VANTA 远程协助邀请\n设备识别码：${id}\n验证码：${pin}` : `VANTA 设备识别码：${id}`;
  copyText(text, '已复制识别码与验证码，可直接粘贴发送');
}

function escapeHtml(s) {
  return String(s == null ? '' : s).replace(/[&<>"']/g, (c) => (
    { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]
  ));
}

/* ==================== 窗口控制 ==================== */
async function syncMaxClass() {
  try {
    const max = await win.isMaximized();
    document.documentElement.classList.toggle('window-max', !!max);
  } catch (e) {}
}

if ($('btnMin')) $('btnMin').onclick = () => win.minimize();
if ($('btnMax')) $('btnMax').onclick = async () => {
  try {
    if (await win.isMaximized()) await win.unmaximize();
    else await win.maximize();
    setTimeout(syncMaxClass, 120);
    setTimeout(resizeRemoteCanvas, 260);
  } catch (e) { showToast('窗口操作失败: ' + e); }
};
if ($('btnClose')) $('btnClose').onclick = () => win.close();
window.addEventListener('resize', () => { syncMaxClass(); resizeRemoteCanvas(); });

/* ==================== 主题切换 ==================== */
function applyTheme(light) {
  document.documentElement.classList.toggle('light-theme', !!light);
  const sun = $('iconSun'), moon = $('iconMoon');
  if (sun) sun.classList.toggle('hidden', !!light);
  if (moon) moon.classList.toggle('hidden', !light);
}

function toggleTheme() {
  const isLight = !document.documentElement.classList.contains('light-theme');
  applyTheme(isLight);
  localStorage.setItem('vanta.theme', isLight ? 'light' : 'dark');
  showToast(isLight ? '已切换至柔和冷白外观' : '已切换至高级石墨黑外观');
}

function setTheme(mode) {
  const isLight = mode === 'light';
  applyTheme(isLight);
  localStorage.setItem('vanta.theme', isLight ? 'light' : 'dark');
  showToast(isLight ? '已切换至柔和冷白外观' : '已切换至高级石墨黑外观');
}

/* ==================== 页面导航 ==================== */
function switchPage(pageKey) {
  if (!pageMeta[pageKey]) pageKey = 'dashboard';
  state.page = pageKey;
  document.querySelectorAll('#sidebarNav .nav-item, aside .nav-item').forEach((item) => {
    item.classList.toggle('active', item.dataset.page === pageKey);
  });
  const meta = pageMeta[pageKey];
  $('headerTitle').textContent = meta.title;
  $('headerSubtitle').textContent = meta.subtitle;
  document.querySelectorAll('.page-view').forEach((sec) => sec.classList.remove('active'));
  const target = $('page-' + pageKey);
  if (target) {
    void target.offsetWidth;
    target.classList.add('active');
  }
  if (pageKey === 'workspace') resizeRemoteCanvas();
  if (pageKey === 'devices') renderDevices();
  if (pageKey === 'dashboard') renderDashboard();
  if (pageKey === 'files') { refreshLocalList(); refreshRemoteList(); }
  if (pageKey === 'settings') { loadSettings(); }
  closeAccountMenu();
}

document.querySelectorAll('.nav-item[data-page]').forEach((el) => {
  el.addEventListener('click', () => switchPage(el.dataset.page));
});

/* ==================== 账号管理 ==================== */
function initials(name) {
  const s = (name || '').trim();
  return s ? s.slice(0, 2).toUpperCase() : 'VA';
}

async function refreshAccount() {
  try {
    state.acct = await invoke('api_status');
  } catch (e) {
    state.acct = { loggedIn: false };
  }
  renderAccount();
  if (state.acct && state.acct.loggedIn) {
    await refreshDevices();
    pingAllDevices();
  }
  return state.acct;
}

function renderAccount() {
  const a = state.acct || {};
  const logged = !!a.loggedIn;
  const name = logged ? (a.username || '已登录') : '未登录';
  const init = logged ? initials(a.username) : 'VA';

  ['sideAcctName', 'topAcctName', 'popAcctName'].forEach((id) => { if ($(id)) $(id).textContent = name; });
  ['sideAcctInitial', 'topAcctInitial'].forEach((id) => { if ($(id)) $(id).textContent = init; });

  if ($('sideAcctMail')) $('sideAcctMail').textContent = logged ? 'UID ' + (a.uid || '—') : '点击登录同步设备';
  if ($('sideAcctTag')) $('sideAcctTag').textContent = logged ? 'ONLINE' : 'GUEST';
  if ($('topAcctDot')) $('topAcctDot').classList.toggle('online', logged);
  if ($('popAcctMail')) $('popAcctMail').textContent = logged ? '节点 · ' + (a.apiBase || '默认服务器') : '登录后同步设备列表';
  if ($('popSyncText')) $('popSyncText').textContent = logged ? `设备云同步已开启（${state.devices.length} 台）` : '设备云同步未开启';
  if ($('popAcctPlan')) $('popAcctPlan').textContent = logged ? '已登录' : '未登录';
}

function handleTopAccountClick(e) {
  if (e) e.stopPropagation();
  if (!(state.acct && state.acct.loggedIn)) {
    openAccountModal();
    return;
  }
  toggleAccountMenu(e);
}

function toggleAccountMenu(e) {
  if (e) e.stopPropagation();
  const pop = $('accountPopover');
  if (pop) pop.classList.toggle('hidden');
}

function closeAccountMenu() {
  const pop = $('accountPopover');
  if (pop) pop.classList.add('hidden');
}

document.addEventListener('click', (e) => {
  const pop = $('accountPopover');
  if (pop && !pop.classList.contains('hidden') && !pop.contains(e.target)) {
    pop.classList.add('hidden');
  }
});

function ensureAccountModal() {
  if ($('acctModal')) return $('acctModal');
  const wrap = document.createElement('div');
  wrap.id = 'acctModal';
  wrap.className = 'fixed inset-0 z-50 hidden items-center justify-center p-4 modal-backdrop';
  wrap.innerHTML = `
    <div class="modal-panel w-full max-w-sm rounded-2xl p-6 space-y-4">
      <div class="flex items-center justify-between">
        <div>
          <h3 class="text-[16px] font-semibold">VANTA 账号</h3>
          <p class="text-[12px] mt-0.5" style="color: var(--text-secondary);">登录后设备列表与验证码自动同步</p>
        </div>
        <button id="acctClose" class="btn-native close-circle-btn">✕</button>
      </div>
      <div class="flex gap-1.5 p-1 rounded-xl" style="background: var(--surface-2);">
        <div class="acct-tab active" data-mode="login">登录</div>
        <div class="acct-tab" data-mode="register">注册</div>
      </div>
      <div class="space-y-3">
        <div>
          <label class="field-label">用户名</label>
          <input id="acctUser" class="acct-input" autocomplete="username" placeholder="输入用户名" />
        </div>
        <div>
          <label class="field-label">密码</label>
          <input id="acctPass" type="password" class="acct-input" autocomplete="current-password" placeholder="至少 6 位" />
        </div>
      </div>
      <div id="acctErr" class="text-[12px] text-rose-400 min-h-[16px]"></div>
      <button id="acctSubmit" class="btn-native btn-primary w-full h-10 rounded-xl text-[13.5px] font-medium">登录</button>
      <div id="acctFoot" class="text-[11.5px] text-center" style="color: var(--text-muted);"></div>
    </div>`;
  document.body.appendChild(wrap);

  let mode = 'login';
  wrap.querySelectorAll('.acct-tab').forEach((tab) => {
    tab.onclick = () => {
      mode = tab.dataset.mode;
      wrap.querySelectorAll('.acct-tab').forEach((t) => t.classList.toggle('active', t === tab));
      $('acctSubmit').textContent = mode === 'login' ? '登录' : '注册并登录';
      $('acctErr').textContent = '';
    };
  });
  $('acctClose').onclick = closeAccountModal;
  $('acctSubmit').onclick = async () => {
    const username = $('acctUser').value.trim();
    const password = $('acctPass').value;
    if (!username || password.length < 6) {
      $('acctErr').textContent = '用户名不能为空，密码至少 6 位';
      return;
    }
    $('acctSubmit').disabled = true;
    $('acctSubmit').textContent = '请稍候…';
    try {
      const fn = mode === 'login' ? 'api_login' : 'api_register';
      await invoke(fn, { username, password });
      showToast(mode === 'login' ? '登录成功' : '注册成功，已自动登录');
      closeAccountModal();
      await refreshAccount();
      renderDevices();
      renderDashboard();
    } catch (e) {
      $('acctErr').textContent = String(e);
    } finally {
      $('acctSubmit').disabled = false;
      $('acctSubmit').textContent = mode === 'login' ? '登录' : '注册并登录';
    }
  };
  return wrap;
}

function openAccountModal() {
  const m = ensureAccountModal();
  m.classList.remove('hidden');
  m.classList.add('flex');
  const a = state.acct || {};
  $('acctFoot').textContent = a.loggedIn ? `当前已登录 ${a.username}（UID ${a.uid || '—'}）` : '账号服务：' + (a.apiBase || '内置节点');
  $('acctUser').focus();
}

function closeAccountModal() {
  const m = $('acctModal');
  if (!m) return;
  m.classList.add('hidden');
  m.classList.remove('flex');
}

async function logoutAccount() {
  try {
    await invoke('api_logout');
    state.devices = [];
    state.pings = {};
    renderDevices();
    renderDashboard();
    await refreshAccount();
    showToast('已退出账号');
  } catch (e) { showToast('退出失败: ' + e); }
}

/* ==================== 发起连接弹窗 ==================== */
function openConnectModal() {
  const m = $('connectModal');
  if (!m) return;
  m.classList.remove('hidden');
  m.classList.add('flex');
  $('modalDeviceId').focus();
}

function closeConnectModal() {
  const m = $('connectModal');
  if (!m) return;
  m.classList.add('hidden');
  m.classList.remove('flex');
}

function submitConnectModal() {
  const rawId = ($('modalDeviceId').value || '').trim().replace(/\s/g, '');
  const name = ($('modalDeviceName').value || '').trim() || ('远程节点 ' + rawId.slice(0, 6));
  const pin = ($('modalDevicePin').value || '').trim();
  if (!rawId) {
    showToast('请输入目标设备识别码');
    return;
  }
  closeConnectModal();
  connectToDevice(name, rawId, pin);
}

/* ==================== 设备列表 ==================== */
async function refreshDevices() {
  if (!(state.acct && state.acct.loggedIn)) {
    state.devices = [];
    renderDevices();
    return [];
  }
  try {
    const r = await invoke('api_devices');
    state.devices = (r.devices || []).map((d) => ({
      id: d.device_id,
      name: d.name || d.device_id,
      os: d.os || '',
      online: !!d.online,
      verify: d.verify_code || '',
      lanIps: d.lan_ips || '',
      lanPort: Number(d.lan_port) || 0,
    }));
  } catch (e) {
    state.devices = [];
    showToast('设备列表拉取失败: ' + e);
  }
  renderAccount();
  renderDevices();
  renderDashboard();
  return state.devices;
}

function deviceCard(d) {
  const online = d.online;
  const ping = state.pings[d.id];
  const pingText = online ? (ping == null ? '测速中…' : ping + 'ms') : '--';
  const statusDot = online
    ? '<span class="w-2 h-2 rounded-full bg-emerald-400"></span><span class="text-emerald-400 font-medium">在线</span>'
    : '<span class="w-2 h-2 rounded-full bg-zinc-500"></span><span style="color: var(--text-muted);">离线</span>';
  const sub = d.os ? escapeHtml(d.os) : '节点 ' + String(d.id).slice(0, 8);
  const code = d.verify ? ` · 验证码 ${d.verify}` : '';

  return `
    <div class="vanta-card vanta-device-card p-4 flex flex-col justify-between gap-3.5" data-dev="${escapeHtml(d.id)}">
      <div class="flex items-start justify-between gap-2">
        <div class="flex items-center gap-3 min-w-0">
          <div class="w-10 h-10 rounded-xl flex items-center justify-center shrink-0" style="background: var(--surface-2); color: var(--accent-blue);">
            <svg width="19" height="19" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.85">
              <rect x="2" y="3" width="20" height="14" rx="2.5"></rect>
              <path d="M8 21h8M12 17v4"></path>
            </svg>
          </div>
          <div class="min-w-0">
            <div class="text-[13.5px] font-semibold leading-snug truncate">${escapeHtml(d.name)}</div>
            <div class="text-[11.5px] mt-0.5 truncate" style="color: var(--text-secondary);">${sub}${code}</div>
          </div>
        </div>
      </div>
      <div class="flex items-center justify-between text-[11.5px] px-3 py-2 rounded-lg" style="background: var(--surface-2);">
        <span class="font-mono-code font-medium truncate" title="${escapeHtml(d.id)}">${escapeHtml(String(d.id).slice(0, 14))}…</span>
        <span class="flex items-center gap-1.5 shrink-0">${statusDot} · <span class="font-mono-code">${pingText}</span></span>
      </div>
      <div class="flex items-center gap-1.5">
        <button data-act="connect" ${online ? '' : 'disabled'}
          class="btn-native flex-1 h-8 rounded-lg text-[12.5px] font-medium ${online ? 'btn-primary' : 'opacity-40 cursor-not-allowed btn-secondary'}">
          ${online ? '连接桌面' : '设备离线'}
        </button>
        <button data-act="rename" class="mini-btn" title="重命名">改名</button>
        <button data-act="files" class="mini-btn" title="文件传输">文件</button>
        <button data-act="delete" class="mini-btn danger" title="从账号删除">删除</button>
      </div>
    </div>`;
}

function bindDeviceCard(root) {
  const id = root.dataset.dev;
  const d = state.devices.find((x) => x.id === id);
  if (!d) return;
  const q = (sel) => root.querySelector(sel);
  if (q('[data-act="connect"]')) q('[data-act="connect"]').onclick = () => connectToDevice(d.name, d.id, d.verify);
  if (q('[data-act="rename"]')) q('[data-act="rename"]').onclick = async () => {
    const v = window.prompt('输入新的设备名称', d.name);
    if (!v || !v.trim()) return;
    try {
      await invoke('api_rename', { deviceId: d.id, name: v.trim() });
      showToast('已重命名为：' + v.trim());
      await refreshDevices();
    } catch (e) { showToast('改名失败: ' + e); }
  };
  if (q('[data-act="delete"]')) q('[data-act="delete"]').onclick = async () => {
    if (!window.confirm(`确认从账号中移除「${d.name}」？`)) return;
    try {
      await invoke('api_delete', { deviceId: d.id });
      showToast('已删除设备');
      await refreshDevices();
    } catch (e) { showToast('删除失败: ' + e); }
  };
  if (q('[data-act="files"]')) q('[data-act="files"]').onclick = () => switchPage('files');
}

function filteredDevices() {
  const f = state.filter;
  return state.devices.filter((d) => {
    if (f === 'online') return d.online;
    if (f === 'macos') return /mac|darwin|ios/i.test(d.os);
    if (f === 'linux') return /linux|windows|win|android/i.test(d.os);
    return true;
  });
}

function notLoggedHint() {
  const logged = !!(state.acct && state.acct.loggedIn);
  return `<div class="vanta-card p-6 text-[13px] text-center" style="color: var(--text-secondary); grid-column: 1 / -1;">
    <div>${logged ? '账号下暂无上报设备：在被控端打开 VANTA 并开启「允许控制本机」即可自动出现' : '登录 VANTA 账号后，名下所有在线设备将自动同步至此'}</div>
    <div class="mt-3">
      <button onclick="${logged ? 'refreshDevices()' : 'openAccountModal()'}" class="btn-native btn-primary px-4 py-1.5 rounded-lg text-[12.5px] font-medium">
        ${logged ? '刷新列表' : '立即登录账号'}
      </button>
    </div>
  </div>`;
}

function renderDevices() {
  const recent = $('dashboardRecentGrid');
  if (recent) {
    recent.innerHTML = state.devices.slice(0, 3).map(deviceCard).join('') || notLoggedHint();
    recent.querySelectorAll('[data-dev]').forEach(bindDeviceCard);
  }
  const grid = $('allDevicesGrid');
  if (grid) {
    const rows = filteredDevices();
    grid.innerHTML = rows.map(deviceCard).join('') || notLoggedHint();
    grid.querySelectorAll('[data-dev]').forEach(bindDeviceCard);
  }
  const onlineCount = state.devices.filter((d) => d.online).length;
  if ($('onlineBadge')) $('onlineBadge').textContent = String(onlineCount);
  if ($('filterAllCount')) $('filterAllCount').textContent = `全部 (${state.devices.length})`;
  if ($('filterOnlineCount')) $('filterOnlineCount').textContent = String(onlineCount);
  if ($('metricOnline')) $('metricOnline').textContent = String(onlineCount);
  if ($('metricTotal')) $('metricTotal').textContent = String(state.devices.length);
}

function filterDevices(filterKey) {
  state.filter = filterKey;
  document.querySelectorAll('.filter-pill').forEach((btn) => {
    const active = btn.dataset.filter === filterKey;
    btn.classList.toggle('btn-primary', active);
    btn.classList.toggle('btn-secondary', !active);
  });
  renderDevices();
}

/* ==================== 真实延迟探测 ==================== */
let pingTimer = null;
async function pingAllDevices() {
  if (!(state.acct && state.acct.loggedIn)) return;
  for (const d of state.devices) {
    try {
      const r = await invoke('device_ping', { deviceId: d.id, code: '' });
      state.pings[d.id] = r && r.ok ? r.ms : null;
    } catch (e) {
      state.pings[d.id] = null;
    }
  }
  renderDevices();
  const online = state.devices.filter((d) => d.online && state.pings[d.id] != null);
  if (online.length && $('metricRtt')) {
    const avg = Math.round(online.reduce((s, d) => s + state.pings[d.id], 0) / online.length);
    $('metricRtt').textContent = String(avg);
  } else if ($('metricRtt')) {
    $('metricRtt').textContent = '--';
  }
}

function startPingLoop() {
  if (pingTimer) clearInterval(pingTimer);
  pingAllDevices();
  pingTimer = setInterval(() => {
    if (!document.hidden) pingAllDevices();
  }, 15000);
  setInterval(() => { if (!document.hidden) refreshDevicesIfIdle(); }, 20000);
}

async function refreshDevicesIfIdle() {
  if (!(state.acct && state.acct.loggedIn)) return;
  try {
    const r = await invoke('api_devices');
    const list = (r.devices || []).map((d) => ({
      id: d.device_id,
      name: d.name || d.device_id,
      os: d.os || '',
      online: !!d.online,
      verify: d.verify_code || '',
      lanIps: d.lan_ips || '',
      lanPort: Number(d.lan_port) || 0,
    }));
    if (JSON.stringify(list) !== JSON.stringify(state.devices)) {
      state.devices = list;
      renderDevices();
    }
  } catch (e) {}
}

/* ==================== 连接会话 ==================== */
function parseCode(raw) {
  return String(raw || '').replace(/\D/g, '');
}

async function connectToDevice(name, deviceId, verify, relayCode) {
  const s = state.settings || {};
  if (!state.acct || !state.acct.loggedIn) {
    openAccountModal();
    return;
  }
  let code = parseCode(verify);
  let look = null;
  try {
    look = await invoke('api_lookup', { deviceId, code });
  } catch (e) {
    const input = window.prompt(`校验「${name}」（${e}）\n请输入对方屏幕上显示的 6 位验证码：`, code);
    if (input === null) return;
    code = parseCode(input).slice(0, 6);
    if (code.length !== 6) { showToast('验证码必须是 6 位数字'); return; }
    try {
      look = await invoke('api_lookup', { deviceId, code });
    } catch (e2) {
      showToast('校验失败: ' + e2);
      return;
    }
  }

  // 局域网优先：被控端上报了候选 IP 就逐个 TCP 探活（800ms/个），
  // 第一个连得上的走直连，全部失败再走中继。判据只看 TCP，不看 Wi-Fi 还是流量。
  // 地址优先用 lookup 刚拿到的实时上报值，列表可能是 20 秒前的快照。
  const dev = (state.devices || []).find((d) => d.id === deviceId) || {};
  const lanIps = String((look && look.lan_ips) || dev.lanIps || '').trim();
  const lanPort = Number((look && look.lan_port) || dev.lanPort) || 8899;
  const pin = code || verify || '';
  let lanIp = null;
  if (lanIps) {
    try {
      lanIp = await invoke('probe_lan', { candidates: lanIps, port: lanPort });
    } catch (e) {
      lanIp = null;
    }
  }

  state.wsName = name;
  state.wsId = deviceId;
  upsertSessionTab({ id: deviceId, name, verify: pin, relayCode: relayCode || deviceId, lanIp, lanPort });
  $('workspaceDeviceName').textContent = name;
  $('workspaceDeviceId').textContent = deviceId;
  switchPage('workspace');

  try {
    if (lanIp) {
      showToast(`局域网 ${lanIp}:${lanPort} 可达，走直连`);
      await invoke('connect', {
        host: lanIp,
        port: lanPort,
        pin,
        relay: false,
        deviceCode: '',
        tls: false,
      });
      state.linkLabel = `直连 ${lanIp}:${lanPort}`;
      setLinkBadge('lan', `直连 ${lanIp}`);
    } else {
      const relayHost = (s.relayHost || '').trim();
      if (!relayHost) {
        switchPage('settings');
        showToast(lanIps ? '局域网不可达，且没有配置中继服务器' : '请先在「设置 → 网络与中继」填写中继服务器地址');
        return;
      }
      showToast(lanIps ? `局域网全部不可达，切中继 ${relayHost}` : `未上报局域网地址，走中继 ${relayHost}`);
      await invoke('connect', {
        host: relayHost,
        port: Number(s.relayPort) || 9000,
        pin,
        relay: true,
        deviceCode: relayCode || deviceId,
        tls: s.relayTls !== false,
      });
      state.linkLabel = `中继 ${relayHost}`;
      setLinkBadge('relay', `中继 ${relayHost}`);
    }
    state.connected = true;
    updateWorkspaceLiveUI(true);
    startFrameLoop();
    showToast(`已建立与「${name}」的远程会话（${state.linkLabel}）`);
  } catch (e) {
    // 直连建连失败但还有中继时，自动退到中继（例如刚被 AP 隔离、端口被防火墙拦）
    if (lanIp) {
      const relayHost = (s.relayHost || '').trim();
      if (relayHost) {
        showToast(`直连失败（${e}），改走中继…`);
        try {
          await invoke('connect', {
            host: relayHost,
            port: Number(s.relayPort) || 9000,
            pin,
            relay: true,
            deviceCode: relayCode || deviceId,
            tls: s.relayTls !== false,
          });
          state.linkLabel = `中继 ${relayHost}`;
          setLinkBadge('relay', `中继 ${relayHost}`);
          state.connected = true;
          updateWorkspaceLiveUI(true);
          startFrameLoop();
          showToast(`已建立与「${name}」的远程会话（${state.linkLabel}）`);
          return;
        } catch (e2) {
          showToast('中继连接也失败: ' + e2);
          return;
        }
      }
    }
    showToast('连接失败: ' + e);
  }
}

function disconnectSession() {
  invoke('disconnect', { reason: '控制端主动断开' }).catch(() => {});
  if (state.wsId) {
    state.sessions = state.sessions.filter((s) => s.id !== state.wsId);
    renderSessionTabs();
  }
  state.connected = false;
  stopFrameLoop();
  updateWorkspaceLiveUI(false);
  if (state.sessions.length > 0) {
    const next = state.sessions[0];
    connectToDevice(next.name, next.id, next.verify, next.relayCode);
    return;
  }
  switchPage('dashboard');
  showToast('已安全断开远程桌面会话');
}

function upsertSessionTab(sess) {
  const idx = state.sessions.findIndex((s) => s.id === sess.id);
  if (idx >= 0) state.sessions[idx] = sess;
  else state.sessions.push(sess);
  renderSessionTabs();
}

function renderSessionTabs() {
  const box = $('wsSessionTabs');
  if (!box) return;
  if (!state.sessions.length) {
    box.innerHTML = '';
    return;
  }
  box.innerHTML = state.sessions.map((s) => {
    const active = s.id === state.wsId;
    return `<div class="ws-tab-pill ${active ? 'active' : ''}" data-sid="${escapeHtml(s.id)}">
      <span class="status-dot-sm online"></span>
      <span>${escapeHtml(s.name)}</span>
      <span class="ws-tab-close" data-close="${escapeHtml(s.id)}" title="关闭标签">✕</span>
    </div>`;
  }).join('') + `<button onclick="openConnectModal()" class="mini-btn" title="新建远程标签">+ 新会话</button>`;

  box.querySelectorAll('.ws-tab-pill').forEach((el) => {
    el.onclick = (e) => {
      if (e.target && e.target.dataset && e.target.dataset.close) return;
      const target = state.sessions.find((x) => x.id === el.dataset.sid);
      if (target && target.id !== state.wsId) {
        connectToDevice(target.name, target.id, target.verify, target.relayCode);
      }
    };
  });
  box.querySelectorAll('[data-close]').forEach((btn) => {
    btn.onclick = (e) => {
      e.stopPropagation();
      const cid = btn.dataset.close;
      state.sessions = state.sessions.filter((x) => x.id !== cid);
      renderSessionTabs();
      if (cid === state.wsId) disconnectSession();
    };
  });
}

async function sendComboShortcut(type) {
  if (!state.connected) { showToast('请先建立远程连接'); return; }
  try {
    if (type === 'cad') {
      await invoke('send_key', { code: 4672 }); // Ctrl+Alt+Del 组合键码
      showToast('已向远程主机发送 Ctrl+Alt+Del');
    }
  } catch (e) {
    showToast('组合键发送失败: ' + e);
  }
}

async function syncClipboardToRemote() {
  if (!state.connected) { showToast('请先建立远程连接'); return; }
  try {
    const text = await navigator.clipboard.readText();
    if (!text) { showToast('本地剪贴板为空'); return; }
    await invoke('clip_set', { text });
    showToast('已将本机剪贴板推送至远程端');
  } catch (e) {
    showToast('剪贴板推送失败: ' + e);
  }
}

/* ==================== 仪表盘 & 被控服务 ==================== */
async function renderDashboard() {
  const localId = getLocalDeviceId();
  if ($('hostMachine')) {
    $('hostMachine').textContent = localId ? '节点 ID · ' + localId.slice(0, 10) + '…' : '登录后自动分配识别码';
  }
  if ($('sideLocalCode')) $('sideLocalCode').textContent = localId || '未登录';
  if ($('dashLocalCode')) $('dashLocalCode').textContent = localId || '未登录';

  const h = state.host || {};
  const running = !!h.running;
  const pin = h.verifyCode || h.pin || '';
  if ($('dashPinText')) $('dashPinText').textContent = running ? (pin || '已生成') : '未启动';

  const codec = (state.acct && state.acct.codec) || '';
  if ($('metricCodec')) $('metricCodec').textContent = codec ? codec.toUpperCase() : 'JPEG';
  if ($('metricCodecSub')) $('metricCodecSub').textContent = state.connected ? '硬件解码中' : '就绪';
  if ($('metricBytes')) $('metricBytes').textContent = ((state.totalUp + state.totalDown) / (1024 * 1024)).toFixed(1);
  renderDevices();
}

async function refreshHostStatus() {
  try {
    state.host = await invoke('host_status');
  } catch (e) {
    state.host = null;
  }
  const h = state.host || {};
  const running = !!h.running;
  const code = h.verifyCode || h.pin || '------';

  if ($('assistCodeDisplay')) {
    $('assistCodeDisplay').textContent = String(code).replace(/(\d{3})(?=\d)/g, '$1 ').trim();
  }
  if ($('assistHostStateText')) {
    $('assistHostStateText').textContent = running ? '被控服务运行中 · 等待连接' : '服务未启动 · 点击右侧启动';
  }
  if ($('hostToggleBtn')) {
    $('hostToggleBtn').className = 'btn-native host-toggle-pill ' + (running ? 'badge-online' : 'badge-offline');
    const dot = $('hostToggleBtn').querySelector('.status-dot-sm');
    if (dot) dot.classList.toggle('online', running);
  }
  if ($('hostPillText')) $('hostPillText').textContent = running ? '运行中 (点击停止)' : '未启动 (点击开启)';

  if ($('sideHostStatus')) {
    $('sideHostStatus').innerHTML = running
      ? '<span class="status-dot-sm online"></span><span class="text-emerald-400">可被控</span>'
      : '<span class="status-dot-sm"></span><span>待机</span>';
  }
  if ($('dashPinText')) $('dashPinText').textContent = running ? code : '未启动';
  return h;
}

async function regenerateAssistCode() {
  try {
    const h = state.host || (await invoke('host_status'));
    if (h && h.running) {
      await invoke('host_toggle', { on: false });
      await new Promise((r) => setTimeout(r, 500));
    }
    await invoke('host_toggle', { on: true });
    await new Promise((r) => setTimeout(r, 1000));
    await refreshHostStatus();
    renderDashboard();
    showToast('已刷新本机动态验证码');
  } catch (e) { showToast('操作失败: ' + e); }
}

async function toggleHostService() {
  try {
    const h = state.host || (await invoke('host_status'));
    const on = !(h && h.running);
    await invoke('host_toggle', { on });
    await new Promise((r) => setTimeout(r, 700));
    await refreshHostStatus();
    renderDashboard();
    showToast(on ? '已开启本机被控服务' : '已停止本机被控服务');
  } catch (e) { showToast('切换失败: ' + e); }
}

function assistConnect(readonly) {
  const raw = ($('assistPartnerInput').value || '').trim().replace(/\s/g, '');
  const pin = ($('assistPartnerPin') ? $('assistPartnerPin').value : '').trim();
  if (!raw) {
    showToast('请先输入伙伴的设备识别码');
    return;
  }
  connectToDevice(readonly ? '远程伙伴（只读观察）' : '远程伙伴', raw, pin);
}

/* ==================== 工作区 Canvas 画面与键鼠回传 ==================== */
const canvas = $('remoteDesktopCanvas');
const ctx = canvas.getContext('2d');

function setLinkBadge(kind, text) {
  const el = $('wsLinkBadge');
  if (!el) return;
  el.textContent = text;
  el.className = 'ws-link-badge ' + (kind === 'lan' ? 'ws-link-lan' : kind === 'relay' ? 'ws-link-relay' : 'ws-link-off');
}

function updateWorkspaceLiveUI(isLive) {
  if ($('workspaceEmpty')) $('workspaceEmpty').classList.toggle('hidden', isLive);
  if ($('wsControlHint')) $('wsControlHint').classList.toggle('hidden', !isLive);
  if ($('wsNavDot')) $('wsNavDot').classList.toggle('live', isLive);
  if ($('wsLiveDot')) $('wsLiveDot').classList.toggle('live', isLive);
  if (!isLive) {
    if ($('workspaceDeviceName')) $('workspaceDeviceName').textContent = '未连接远程会话';
    if ($('workspaceDeviceId')) $('workspaceDeviceId').textContent = '等待连接';
    if ($('wsFps')) $('wsFps').textContent = '0 fps';
    if ($('wsKbps')) $('wsKbps').textContent = '0.0 Mbps';
    setLinkBadge('off', '未连接');
  }
}

function resizeRemoteCanvas() {
  const container = $('canvasContainer');
  if (!container) return;
  const rect = container.getBoundingClientRect();
  if (rect.width < 10 || rect.height < 10) return;
  const dpr = Math.min(window.devicePixelRatio || 1, 2);
  canvas.width = Math.round(rect.width * dpr);
  canvas.height = Math.round(rect.height * dpr);
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  if (state.drawImage) drawFrame(state.drawImage);
}

function drawFrame(bmp) {
  const cw = canvas.clientWidth;
  const ch = canvas.clientHeight;
  ctx.fillStyle = '#0c0e14';
  ctx.fillRect(0, 0, cw, ch);
  const scale = Math.min(cw / bmp.width, ch / bmp.height);
  const w = bmp.width * scale;
  const h = bmp.height * scale;
  const x = (cw - w) / 2;
  const y = (ch - h) / 2;
  ctx.drawImage(bmp, x, y, w, h);
  state.drawImage = bmp;
  state.remoteW = bmp.width;
  state.remoteH = bmp.height;
}

let frameLoopRunning = false;
async function startFrameLoop() {
  if (frameLoopRunning) return;
  frameLoopRunning = true;
  const tick = async () => {
    if (!frameLoopRunning) return;
    try {
      const seq = await invoke('frame_seq');
      if (seq !== state.lastSeq) {
        state.lastSeq = seq;
        const buf = await invoke('frame_data');
        const len = buf ? (buf.byteLength != null ? buf.byteLength : buf.length) : 0;
        if (len > 0) {
          const blob = new Blob([new Uint8Array(buf)], { type: 'image/jpeg' });
          const bmp = await createImageBitmap(blob);
          const prev = state.drawImage;
          drawFrame(bmp);
          if (prev && prev.close) prev.close();
          state.frames += 1;
          state.bytes += len;
        }
      }
    } catch (e) {
      frameLoopRunning = false;
      return;
    }
    requestAnimationFrame(tick);
  };
  requestAnimationFrame(tick);
}

function stopFrameLoop() {
  frameLoopRunning = false;
  state.drawImage = null;
  ctx.fillStyle = '#0c0e14';
  ctx.fillRect(0, 0, canvas.width, canvas.height);
}

function toRemote(e) {
  const rect = canvas.getBoundingClientRect();
  const cw = rect.width, ch = rect.height;
  const scale = Math.min(cw / state.remoteW, ch / state.remoteH);
  const dw = state.remoteW * scale;
  const dh = state.remoteH * scale;
  const ox = (cw - dw) / 2;
  const oy = (ch - dh) / 2;
  const x = (e.clientX - rect.left - ox) / scale;
  const y = (e.clientY - rect.top - oy) / scale;
  return {
    x: Math.round(Math.max(0, Math.min(state.remoteW, x))),
    y: Math.round(Math.max(0, Math.min(state.remoteH, y))),
  };
}

let touching = false;
let lastMoveAt = 0;

canvas.addEventListener('mousedown', (e) => {
  if (!state.connected) return;
  touching = true;
  const p = toRemote(e);
  invoke('send_touch', { x: p.x, y: p.y, action: 1 }).catch(() => {});
  e.preventDefault();
});

canvas.addEventListener('mousemove', (e) => {
  if (!state.connected || !touching) return;
  const now = performance.now();
  if (now - lastMoveAt < 33) return;
  lastMoveAt = now;
  const p = toRemote(e);
  invoke('send_touch', { x: p.x, y: p.y, action: 1 }).catch(() => {});
});

canvas.addEventListener('mouseup', (e) => {
  if (!state.connected) return;
  touching = false;
  const p = toRemote(e);
  invoke('send_touch', { x: p.x, y: p.y, action: 0 }).catch(() => {});
});

canvas.addEventListener('mouseleave', () => {
  if (touching && state.connected) {
    touching = false;
    invoke('send_touch', { x: 0, y: 0, action: 0 }).catch(() => {});
  }
});

canvas.addEventListener('contextmenu', (e) => e.preventDefault());

const SPECIAL_KEYS = {
  Enter: 66, Backspace: 67, Escape: 4, Tab: 61, Delete: 112, ' ': 62,
  ArrowUp: 19, ArrowDown: 20, ArrowLeft: 21, ArrowRight: 22,
  Home: 122, End: 123, PageUp: 92, PageDown: 93, Insert: 124,
  F1: 131, F2: 132, F3: 133, F4: 134, F5: 135, F6: 136, F7: 137, F8: 138,
  F9: 139, F10: 140, F11: 141, F12: 142,
};

window.addEventListener('keydown', (e) => {
  if (!state.connected || state.page !== 'workspace') return;
  if (e.target && /INPUT|TEXTAREA|SELECT/.test(e.target.tagName)) return;
  const map = SPECIAL_KEYS[e.key];
  if (map) {
    e.preventDefault();
    invoke('send_key', { code: map }).catch(() => {});
    return;
  }
  if (e.key && e.key.length === 1 && !e.ctrlKey && !e.altKey && !e.metaKey) {
    e.preventDefault();
    invoke('send_text', { text: e.key }).catch(() => {});
  }
});

function toggleCanvasQuality() {
  state.quality = !state.quality;
  $('qualityLabel').textContent = state.quality ? '画质: 高清 60fps' : '画质: 流畅优先';
  showToast(state.quality ? '已切换至高清画质' : '已切换至低带宽流畅优先');
  if (state.connected) {
    invoke('set_quality', state.quality ? { bitrate: 24_000_000, drop: 1 } : { bitrate: 8_000_000, drop: 2 })
      .catch(() => {});
  }
}

async function togglePrivacyCurtain() {
  if (!state.connected) { showToast('请先建立远程连接再开启隐私黑屏'); return; }
  const next = !state.privacy;
  try {
    await invoke('privacy_set', { on: next });
    state.privacy = next;
    const btn = $('curtainBtn');
    btn.classList.toggle('btn-primary', next);
    btn.classList.toggle('btn-secondary', !next);
    setPrivacyHint(next);
    showToast(next ? '已开启被控端物理屏幕隐私黑屏' : '已恢复被控端屏幕显示');
  } catch (e) {
    showToast('下发失败（被控端可能不支持）: ' + e);
  }
}

function setPrivacyHint(on) {
  const hint = $('privacyHint');
  if (hint) hint.classList.toggle('show', !!on);
}

async function triggerRemoteScreenshot() {
  if (!state.drawImage) { showToast('当前画面为空，无法截屏'); return; }
  try {
    const dataUrl = canvas.toDataURL('image/png');
    const path = await invoke('save_screenshot', { dataUrl });
    showToast('已保存高清截图: ' + path);
  } catch (e) {
    showToast('截图保存失败: ' + e);
  }
}

/* ==================== 文件传输 ==================== */
function fileRow(f, dir) {
  const act = dir === 'up' ? '发送 →' : '← 下载';
  return `<div class="file-row" data-name="${escapeHtml(f.name)}" data-dir="${dir}">
    <div class="flex items-center gap-2.5 min-w-0">
      <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="#0a84ff" stroke-width="1.9" class="shrink-0">
        <path d="M13 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V9z"></path>
        <polyline points="13 2 13 9 20 9"></polyline>
      </svg>
      <div class="min-w-0">
        <div class="file-name">${escapeHtml(f.name)}</div>
        <div class="file-sub">${f.dir ? '文件夹' : fmtBytes(f.size || 0)}</div>
      </div>
    </div>
    <button class="mini-btn shrink-0 ml-2">${f.dir ? '打开' : act}</button>
  </div>`;
}

async function refreshLocalList(dir) {
  const target = dir == null ? (state.localPath || '') : dir;
  try {
    const r = await invoke('local_list', { dir: target });
    state.localPath = r.path;
    state.locals = r.rows || [];
    const box = $('localFileList');
    if (box) {
      box.innerHTML = state.locals.map((f) => fileRow(f, 'up')).join('') ||
        '<div class="text-[12px] p-4 text-center" style="color: var(--text-muted);">当前目录为空</div>';
      box.querySelectorAll('.file-row').forEach((row) => {
        const f = state.locals.find((x) => x.name === row.dataset.name);
        if (!f) return;
        row.querySelector('button').onclick = () => {
          if (f.dir) refreshLocalList(f.path);
          else pushFile(f.path);
        };
        if (f.dir) row.ondblclick = () => refreshLocalList(f.path);
      });
    }
    if ($('localPaneTitle')) $('localPaneTitle').textContent = '本地磁盘';
    if ($('localPanePath')) $('localPanePath').textContent = state.localPath;
  } catch (e) {
    showToast('读取本地目录失败: ' + e);
  }
}

function goLocalParent() {
  if (!state.localPath) return;
  const p = state.localPath.replace(/[\\/]+$/, '');
  const idx = Math.max(p.lastIndexOf('\\'), p.lastIndexOf('/'));
  if (idx > 0) {
    const parent = idx === 2 && p[1] === ':' ? p.slice(0, 3) : p.slice(0, idx);
    refreshLocalList(parent);
  }
}

function goRemoteParent() {
  if (!state.connected || !state.remotePath || state.remotePath === '/') return;
  const p = state.remotePath.replace(/\/+$/, '');
  const idx = p.lastIndexOf('/');
  refreshRemoteList(idx <= 0 ? '/' : p.slice(0, idx));
}

async function refreshRemoteList(dir) {
  if (!state.connected) {
    const box = $('remoteFileList');
    if (box) box.innerHTML = '<div class="text-[12px] p-6 text-center" style="color: var(--text-muted);">建立远程桌面连接后，可在此浏览并互传远程设备文件</div>';
    return;
  }
  try {
    await invoke('file_list', { path: dir == null ? state.remotePath : dir });
  } catch (e) {
    showToast('请求远程目录失败: ' + e);
  }
}

async function pushFile(path) {
  if (!state.connected) { showToast('请先连接远程设备'); return; }
  try {
    $('transferStatusText').textContent = '正在发送: ' + path.split(/[\\/]/).pop();
    await invoke('file_push', { path });
    pollTransfer(true);
  } catch (e) {
    showToast('发送失败: ' + e);
  }
}

function pullFile(name) {
  if (!state.connected) { showToast('请先连接远程设备'); return; }
  const p = state.remotePath.endsWith('/') ? state.remotePath + name : state.remotePath + '/' + name;
  invoke('file_pull', { path: p }).catch((e) => showToast('下载失败: ' + e));
}

let lastTransfer = { up: 0, down: 0, at: Date.now() };
async function pollTransfer(burst) {
  if (!state.connected) return;
  try {
    const t = await invoke('transfer_status');
    const up = t.up || {}, down = t.down || {};
    const total = (up.total || 0) + (down.total || 0);
    const done = Math.max(up.done || 0, 0) + Math.max(down.done || 0, 0);
    const bar = $('transferProgressBar');
    const status = $('transferStatusText');
    const speedText = $('transferSpeedText');
    const now = Date.now();
    const dt = Math.max(1, now - lastTransfer.at) / 1000;
    const deltaBytes = ((up.done || 0) - lastTransfer.up) + ((down.done || 0) - lastTransfer.down);
    const speed = deltaBytes / dt;
    lastTransfer = { up: up.done || 0, down: down.done || 0, at: now };

    if (bar) bar.style.width = total > 0 ? Math.min(100, Math.round((done / total) * 100)) + '%' : '0%';
    if (status) {
      if (up.name && (up.done || 0) < (up.total || 0)) status.textContent = `正在上传: ${up.name}（${fmtBytes(up.done)} / ${fmtBytes(up.total)}）`;
      else if (down.name && (down.done || 0) < (down.total || 0)) status.textContent = `正在下载: ${down.name}（${fmtBytes(down.done)} / ${fmtBytes(down.total)}）`;
      else if (up.name || down.name) status.textContent = `传输完成: ${up.name || down.name}`;
      else status.textContent = '传输队列空闲 · 点击文件右侧按钮开始点对点直传';
    }
    if (speedText) {
      speedText.textContent = speed > 0 ? '当前 ' + fmtSpeed(speed) : '当前 —';
    }
    state.totalUp = Math.max(state.totalUp, up.done || 0);
    state.totalDown = Math.max(state.totalDown, down.done || 0);
  } catch (e) {}
  if (burst) setTimeout(() => pollTransfer(false), 300);
}

/* ==================== 设置 ==================== */
function injectSettingsCards() {
  const page = $('page-settings');
  if (!page || $('netSettingsCard')) return;
  const card = document.createElement('div');
  card.id = 'netSettingsCard';
  card.className = 'vanta-card p-5 space-y-4';
  card.innerHTML = `
    <h3 class="settings-card-title">网络、中继与账号</h3>
    <div class="settings-row">
      <div>
        <div class="settings-row-title">中继服务器</div>
        <div class="settings-row-sub">跨网控制时走此中继节点（TLS 证书指纹首次连接自动信任）</div>
      </div>
      <div class="flex items-center gap-2">
        <input id="setRelayHost" class="acct-input font-mono-code" style="width:155px;height:34px;" placeholder="中继 IP 或域名" />
        <input id="setRelayPort" class="acct-input font-mono-code" style="width:76px;height:34px;" placeholder="9000" />
        <label class="flex items-center gap-1.5 text-[12px]" style="color: var(--text-secondary);">
          <input id="setRelayTls" type="checkbox" class="w-4 h-4" /> TLS
        </label>
      </div>
    </div>
    <div class="settings-row">
      <div>
        <div class="settings-row-title">本机直连监听端口</div>
        <div class="settings-row-sub">局域网直连本机时使用的 TCP 端口</div>
      </div>
      <input id="setHostPort" class="acct-input font-mono-code" style="width:92px;height:34px;" placeholder="8899" />
    </div>
    <div class="settings-row">
      <div>
        <div class="settings-row-title">开机自启与防休眠</div>
        <div class="settings-row-sub">无人值守挂机被控时建议开启</div>
      </div>
      <div class="flex items-center gap-4 text-[12.5px]" style="color: var(--text-secondary);">
        <label class="flex items-center gap-1.5 cursor-pointer"><input id="setAutoStart" type="checkbox" class="w-4 h-4" /> 开机自启</label>
        <label class="flex items-center gap-1.5 cursor-pointer"><input id="setPreventSleep" type="checkbox" class="w-4 h-4" /> 阻止系统休眠</label>
      </div>
    </div>
    <div class="settings-row">
      <div>
        <div class="settings-row-title">本机被控服务</div>
        <div class="settings-row-sub">允许其他授权设备通过识别码控制本机</div>
      </div>
      <button id="setHostToggle" class="mini-btn">开启 / 停止</button>
    </div>
    <div class="settings-row">
      <div>
        <div class="settings-row-title">当前 VANTA 账号</div>
        <div id="setAcctText" class="settings-row-sub">未登录</div>
      </div>
      <div class="flex gap-2">
        <button id="setAcctBtn" class="mini-btn">登录 / 切换</button>
        <button id="setLogoutBtn" class="mini-btn danger">退出登录</button>
      </div>
    </div>`;
  page.prepend(card);

  $('setHostToggle').onclick = () => toggleHostService();
  if ($('codecSelect')) {
    $('codecSelect').onchange = async () => {
      const id = Number($('codecSelect').value);
      try {
        await invoke('set_codec', { codec: id });
        showToast(id === 1 ? '已请求 H.265 编码' : '已切换至 H.264 编码');
      } catch (e) { showToast('切换编码失败: ' + e); }
    };
  }
  $('setAcctBtn').onclick = () => openAccountModal();
  $('setLogoutBtn').onclick = () => logoutAccount();
  ['setRelayHost', 'setRelayPort', 'setRelayTls', 'setHostPort', 'setAutoStart', 'setPreventSleep'].forEach((id) => {
    const el = $(id);
    if (el) el.onchange = saveSettingsFromUI;
  });
}

async function loadSettings() {
  try {
    state.settings = await invoke('settings_get');
  } catch (e) {
    state.settings = {};
  }
  const s = state.settings || {};
  if ($('setRelayHost')) $('setRelayHost').value = s.relayHost || '';
  if ($('setRelayPort')) $('setRelayPort').value = s.relayPort || 9000;
  if ($('setRelayTls')) $('setRelayTls').checked = s.relayTls !== false;
  if ($('setHostPort')) $('setHostPort').value = s.hostPort || 8899;
  if ($('setAutoStart')) $('setAutoStart').checked = !!s.autoStart;
  if ($('setPreventSleep')) $('setPreventSleep').checked = !!s.preventSleep;
  if ($('setAcctText')) {
    $('setAcctText').textContent = state.acct && state.acct.loggedIn
      ? `${state.acct.username} · UID ${state.acct.uid || '—'} · ${state.acct.apiBase || ''}`
      : '未登录（登录后可同步设备列表）';
  }
  return s;
}

async function saveSettingsFromUI() {
  const s = Object.assign({}, state.settings || {});
  s.relayHost = ($('setRelayHost') || {}).value || '';
  s.relayPort = Number(($('setRelayPort') || {}).value) || 9000;
  s.relayTls = !!($('setRelayTls') || {}).checked;
  s.hostPort = Number(($('setHostPort') || {}).value) || 8899;
  s.autoStart = !!($('setAutoStart') || {}).checked;
  s.preventSleep = !!($('setPreventSleep') || {}).checked;
  try {
    state.settings = await invoke('settings_save', { settings: s });
    showToast('设置已保存');
  } catch (e) {
    showToast('保存失败: ' + e);
  }
}

/* ==================== 事件监听 ==================== */
function bindEvents() {
  listen('vanta:connected', (e) => {
    state.connected = true;
    const p = e.payload || {};
    if (p.device) { state.wsName = p.device; $('workspaceDeviceName').textContent = p.device; }
    const realId = (state.wsId || getLocalDeviceId());
    if (realId && $('workspaceDeviceId')) $('workspaceDeviceId').textContent = realId;
    updateWorkspaceLiveUI(true);
    if ($('remotePaneTitle')) $('remotePaneTitle').textContent = '远程 · ' + (state.wsName || '设备');
    if ($('remotePaneBadge')) {
      $('remotePaneBadge').textContent = '已连接';
      $('remotePaneBadge').className = 'text-[11px] px-2 py-0.5 rounded-md badge-online';
    }
    startFrameLoop();
    refreshRemoteList(state.remotePath);
  });

  listen('vanta:closed', () => {
    state.connected = false;
    stopFrameLoop();
    updateWorkspaceLiveUI(false);
    if ($('remotePaneBadge')) {
      $('remotePaneBadge').textContent = '未连接';
      $('remotePaneBadge').className = 'text-[11px] px-2 py-0.5 rounded-md badge-offline';
    }
    state.privacy = false;
    setPrivacyHint(false);
    const btn = $('curtainBtn');
    if (btn) { btn.classList.remove('btn-primary'); btn.classList.add('btn-secondary'); }
    showToast('远程会话已断开');
  });

  listen('vanta:stats', (e) => {
    const p = e.payload || {};
    state.fps = p.fps || 0;
    state.kbps = p.kbps || 0;
    if ($('wsKbps')) $('wsKbps').textContent = ((state.kbps || 0) / 1000).toFixed(1) + ' Mbps';
    if ($('wsFps')) $('wsFps').textContent = (state.fps || 0) + ' fps';
  });

  listen('vanta:files', (e) => {
    const p = e.payload || {};
    state.remotePath = p.path || state.remotePath;
    state.remotes = p.rows || [];
    const box = $('remoteFileList');
    if (box) {
      box.innerHTML = state.remotes.map((f) => fileRow(f, 'down')).join('') ||
        '<div class="text-[12px] p-4 text-center" style="color: var(--text-muted);">远程目录为空</div>';
      box.querySelectorAll('.file-row').forEach((row) => {
        const f = state.remotes.find((x) => x.name === row.dataset.name);
        if (!f) return;
        row.querySelector('button').onclick = () => {
          if (f.dir) {
            const p2 = state.remotePath.endsWith('/') ? state.remotePath + f.name : state.remotePath + '/' + f.name;
            refreshRemoteList(p2);
          } else pullFile(f.name);
        };
      });
    }
    if ($('remotePaneTitle')) $('remotePaneTitle').textContent = state.wsName ? '远程 · ' + state.wsName : '远程设备';
    if ($('remotePanePath')) $('remotePanePath').textContent = state.remotePath;
    if ($('remotePaneBadge')) {
      $('remotePaneBadge').textContent = state.connected ? '已连接' : '未连接';
      $('remotePaneBadge').className = 'text-[11px] px-2 py-0.5 rounded-md ' + (state.connected ? 'badge-online' : 'badge-offline');
    }
  });

  listen('vanta:pull', (e) => {
    const p = e.payload || {};
    if (p.state === 'begin') showToast('开始接收 ' + p.name);
    if (p.state === 'done') { showToast('文件已保存至 Downloads\\VANTA'); refreshLocalList(); }
    if (p.state === 'error') showToast('下载失败: ' + (p.msg || ''));
  });

  listen('vanta:host', () => { refreshHostStatus(); renderDashboard(); });

  listen('vanta:clip', (e) => {
    const t = (e.payload || {}).text || '';
    if (t) showToast('对端剪贴板已同步: ' + String(t).slice(0, 36));
  });
}

/* ==================== 启动入口 ==================== */
async function boot() {
  const theme = localStorage.getItem('vanta.theme');
  if (theme === 'light') applyTheme(true);
  bindEvents();
  await refreshAccount();
  await loadSettings();
  injectSettingsCards();
  await loadSettings();
  await refreshHostStatus();
  startPingLoop();
  renderDashboard();
  pollTransfer(false);
  setInterval(() => pollTransfer(false), 2000);
  setInterval(() => { if (state.connected) refreshHostStatus(); }, 8000);

  // 账号下拉菜单按钮绑定
  if ($('popSwitchBtn')) $('popSwitchBtn').onclick = () => { closeAccountMenu(); openAccountModal(); };
  if ($('popSyncBtn')) $('popSyncBtn').onclick = () => { closeAccountMenu(); refreshAccount().then(() => showToast('已同步最新设备列表')); };
  if ($('popLogoutBtn')) $('popLogoutBtn').onclick = () => { closeAccountMenu(); logoutAccount(); };

  // 侧边栏账号卡片点击
  if ($('sideAccountCard')) {
    $('sideAccountCard').onclick = (e) => {
      e.stopPropagation();
      openAccountModal();
    };
  }

  syncMaxClass();
}

window.addEventListener('DOMContentLoaded', boot);