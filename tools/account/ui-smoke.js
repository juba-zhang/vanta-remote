// UI 冒烟测试：检查新界面是否渲染、绑定是否生效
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
  await send('Log.enable');
  const ev = async (expr) => {
    const r = await send('Runtime.evaluate', { expression: `(async () => { ${expr} })()`, awaitPromise: true, returnByValue: true });
    if (r.result && r.result.exceptionDetails) return 'JSERR ' + JSON.stringify(r.result.exceptionDetails).slice(0, 300);
    return r.result && r.result.result ? r.result.result.value : null;
  };
  const out = {};
  out.url = page.url;
  out.title = await ev(`return document.title`);
  out.navItems = await ev(`return document.querySelectorAll('.nav-item').length`);
  out.pages = await ev(`return [...document.querySelectorAll('.page-view')].map(s=>s.id).join(',')`);
  out.radius = await ev(`return getComputedStyle(document.querySelector('.macos-window')).borderRadius`);
  out.acct = await ev(`return await window.__TAURI__.core.invoke('api_status')`);
  out.devices = await ev(`try { const r = await window.__TAURI__.core.invoke('api_devices'); return { n: r.devices.length, ids: r.devices.map(d=>d.device_id) }; } catch (e) { return 'ERR ' + e; }`);
  out.deviceCards = await ev(`return document.getElementById('allDevicesGrid').children.length`);
  out.dashOnline = await ev(`return document.getElementById('metricOnline') ? document.getElementById('metricOnline').textContent : 'missing'`);
  out.hostCode = await ev(`return document.getElementById('assistCodeDisplay').textContent`);
  out.errors = await ev(`return window.__errs || 'none'`);
  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
