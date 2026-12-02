// 内容渲染检查：各页真实数据是否渲染出来
const PORT = process.argv[2] || '9250';
async function main() {
  const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
  const page = list.find((t) => t.type === 'page');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((res, rej) => { ws.onopen = res; ws.onerror = () => rej(new Error('ws')); });
  let id = 0; const pend = new Map();
  ws.onmessage = (e) => { const m = JSON.parse(e.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); } };
  const send = (method, params = {}) => new Promise((r) => { const i = ++id; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
  await send('Runtime.enable');
  const ev = async (expr) => {
    const r = await send('Runtime.evaluate', { expression: `(async () => { ${expr} })()`, awaitPromise: true, returnByValue: true });
    if (r.result && r.result.exceptionDetails) {
      const d = r.result.exceptionDetails;
      return 'JSERR ' + (d.exception && d.exception.description ? d.exception.description.split('\n')[0] : d.text);
    }
    return r.result && r.result.result ? r.result.result.value : null;
  };
  const out = {};

  // 账号与设备
  out.account = await ev(`return { loggedIn: !!(state.acct && state.acct.loggedIn), user: state.acct && state.acct.username, deviceId: (state.acct||{}).deviceId, apiBase: (state.acct||{}).apiBase }`);
  out.devicesRaw = await ev(`try { const r = await invoke('api_devices'); return (r.devices||[]).map(d=>({id:d.device_id,name:d.name,online:d.online})); } catch(e) { return 'ERR ' + e }`);

  // 工作区画布
  out.workspace = await ev(`
    switchPage('workspace');
    await new Promise(r => setTimeout(r, 800));
    const c = document.getElementById('remoteDesktopCanvas');
    const ct = document.getElementById('canvasContainer');
    const cr = c.getBoundingClientRect(); const tr = ct ? ct.getBoundingClientRect() : null;
    return {
      canvasAttr: [c.width, c.height],
      canvasBox: [Math.round(cr.width), Math.round(cr.height)],
      containerBox: tr ? [Math.round(tr.width), Math.round(tr.height)] : '无 canvasContainer',
      emptyHintVisible: !document.getElementById('workspaceEmpty')?.classList.contains('hidden'),
      qualityLabel: (document.getElementById('qualityLabel')||{}).textContent
    };`);

  // 设备页
  out.devicesPage = await ev(`
    switchPage('devices');
    await new Promise(r => setTimeout(r, 900));
    const cards = document.querySelectorAll('.device-card, .dev-card, .device-row');
    const txt = (document.querySelector('[data-page-body], .page-body, main')||document.body).innerText;
    return {
      cardCount: cards.length,
      firstCard: cards[0] ? cards[0].innerText.replace(/\\n/g,' | ').slice(0,120) : null,
      mentionsUser: txt.includes('juba'),
      sample: txt.split('\\n').filter(s=>s.trim()).slice(0, 14)
    };`);

  // 首页指标
  out.dashboard = await ev(`
    switchPage('dashboard');
    await new Promise(r => setTimeout(r, 700));
    const g = (id) => { const e = document.getElementById(id); return e ? e.textContent.trim() : '缺失'; };
    return {
      localCode: g('sideLocalCode'),
      hostStatus: (document.getElementById('sideHostStatus')||{}).innerText,
      pin: g('dashPinText') || g('sidePin'),
      badges: Array.from(document.querySelectorAll('.metric-value, .stat-value, .kpi-value')).map(e=>e.textContent.trim()).slice(0,6),
      heroTitle: (document.querySelector('.hero-title, .dash-hero')||{}).textContent?.trim().slice(0,60)
    };`);

  // 设置页行数
  out.settings = await ev(`
    switchPage('settings');
    await new Promise(r => setTimeout(r, 600));
    return {
      rows: document.querySelectorAll('.settings-row').length,
      sections: document.querySelectorAll('.settings-section, .settings-card').length,
      labels: Array.from(document.querySelectorAll('.settings-row-title')).map(e=>e.textContent.trim()).slice(0,20)
    };`);

  // 协助页
  out.assist = await ev(`
    switchPage('assist');
    await new Promise(r => setTimeout(r, 500));
    return {
      code: (document.getElementById('assistCodeDisplay')||{}).textContent,
      state: (document.getElementById('assistHostStateText')||{}).textContent,
      pill: (document.getElementById('hostPillText')||{}).textContent
    };`);

  // 快速连接非法输入
  out.quickConnectGuard = await ev(`
    switchPage('dashboard');
    await new Promise(r => setTimeout(r, 300));
    const inp = document.getElementById('quickConnectInput');
    inp.value = '@@##';
    handleQuickConnect();
    await new Promise(r => setTimeout(r, 300));
    const t = document.getElementById('toastMessage');
    return t ? t.textContent : '无 toast';
  `);

  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
