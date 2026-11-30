// 验证：固定识别码、监听端口、中继设置是否真的生效
const PORT = process.argv[2] || '9229';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function main() {
  const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
  const page = list.find((t) => t.type === 'page');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((res, rej) => { ws.onopen = res; ws.onerror = () => rej(new Error('ws')); });
  let id = 0; const pending = new Map();
  ws.onmessage = (e) => { const m = JSON.parse(e.data); if (m.id && pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); } };
  const send = (method, params = {}) => new Promise((r) => { const mid = ++id; pending.set(mid, r); ws.send(JSON.stringify({ id: mid, method, params })); });
  const ev = async (expr) => {
    const r = await send('Runtime.evaluate', { expression: `(async () => { ${expr} })()`, awaitPromise: true, returnByValue: true });
    if (r.result?.exceptionDetails) throw new Error(JSON.stringify(r.result.exceptionDetails).slice(0, 300));
    return r.result?.result?.value;
  };
  await send('Runtime.enable');
  const out = {};

  out.saved = await ev(`
    var cur = await window.__TAURI__.core.invoke('settings_get');
    var payload = { autoStart: cur.autoStart, autoHost: false, preventSleep: true,
      fixedPin: true, customPin: '135790', allowClipboard: true, allowInput: true,
      hotkeys: true, textWhole: false, hostPort: 9211,
      relayHost: 'relay.test', relayPort: 9555, relayTls: false, quality: 'high' };
    var r = await window.__TAURI__.core.invoke('settings_save', { settings: payload });
    return { fixedPin: r.fixedPin, customPin: r.customPin, hostPort: r.hostPort,
             relayHost: r.relayHost, relayPort: r.relayPort, relayTls: r.relayTls, quality: r.quality };`);

  // 用固定识别码 + 新端口开被控服务
  out.pin = await ev(`return await window.__TAURI__.core.invoke('host_toggle', { on: true })`);
  await sleep(1200);
  out.hostStatus = await ev(`return await window.__TAURI__.core.invoke('host_status')`);
  out.port9211 = await ev(`
    try {
      var r = await fetch('http://127.0.0.1:9211');
      return 'unexpected';
    } catch (e) { return 'no-http'; }`);

  // 停掉被控服务
  await ev(`await window.__TAURI__.core.invoke('host_toggle', { on: false }); return 1;`);

  // 恢复默认
  out.restored = await ev(`
    var cur = await window.__TAURI__.core.invoke('settings_get');
    var payload = { autoStart: false, autoHost: false, preventSleep: true,
      fixedPin: false, customPin: '', allowClipboard: true, allowInput: true,
      hotkeys: true, textWhole: false, hostPort: 9200,
      relayHost: '', relayPort: 9000, relayTls: true, quality: 'std' };
    var r = await window.__TAURI__.core.invoke('settings_save', { settings: payload });
    return { fixedPin: r.fixedPin, hostPort: r.hostPort, relayHost: r.relayHost, quality: r.quality };`);

  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
