// 直接连接并抓日志，定位为什么 is_connected=false
const PORT = process.argv[2] || '9250';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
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
    if (r.result && r.result.exceptionDetails) return 'JSERR ' + JSON.stringify(r.result.exceptionDetails).slice(0, 300);
    return r.result && r.result.result ? r.result.result.value : null;
  };
  await ev(`
    window.__logs = [];
    await window.__TAURI__.event.listen('vanta:log', (e) => window.__logs.push('LOG ' + (e.payload && e.payload.msg)));
    await window.__TAURI__.event.listen('vanta:closed', (e) => window.__logs.push('CLOSED ' + JSON.stringify(e.payload)));
    await window.__TAURI__.event.listen('vanta:connected', (e) => window.__logs.push('CONNECTED ' + JSON.stringify(e.payload)));
    return 1;`);
  const d = await ev(`return state.devices[0] ? { id: state.devices[0].id, verify: state.devices[0].verify } : null`);
  const s = await ev(`return await window.__TAURI__.core.invoke('settings_get')`);
  const out = { device: d, relay: { host: s.relayHost, port: s.relayPort, tls: s.relayTls } };
  out.connect = await ev(`
    try {
      await window.__TAURI__.core.invoke('connect', { host: '${s.relayHost}', port: ${s.relayPort}, pin: '${d.verify}', relay: true, deviceCode: '${d.id}', tls: true });
      return 'ok';
    } catch (e) { return 'ERR ' + e; }`);
  await sleep(5000);
  out.connected = await ev(`return await window.__TAURI__.core.invoke('is_connected')`);
  out.seq = await ev(`return await window.__TAURI__.core.invoke('frame_seq')`);
  out.logs = await ev(`return window.__logs`);
  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
