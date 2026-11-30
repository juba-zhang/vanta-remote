// 验证：设置里的端口/中继信息是否真的传到账号服务（心跳）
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
  const acct = 'set' + Date.now().toString().slice(-6);

  out.setup = await ev(`
    var cur = await window.__TAURI__.core.invoke('settings_get');
    var payload = { autoStart: false, autoHost: false, preventSleep: true,
      fixedPin: true, customPin: '246810', allowClipboard: true, allowInput: true,
      hotkeys: true, textWhole: false, hostPort: 9211,
      relayHost: 'relay.test', relayPort: 9555, relayTls: false, quality: 'std' };
    await window.__TAURI__.core.invoke('settings_save', { settings: payload });
    var pin = await window.__TAURI__.core.invoke('host_toggle', { on: true });
    await window.__TAURI__.core.invoke('acct_logout').catch(function(){});
    var r = await window.__TAURI__.core.invoke('acct_register', { server: 'http://127.0.0.1:9100', account: '${acct}', password: 'pw123456', nickname: '设置联调' });
    var b = await window.__TAURI__.core.invoke('acct_bind_device', { name: 'settings-host' });
    await window.__TAURI__.core.invoke('acct_heartbeat_now');
    var devs = await window.__TAURI__.core.invoke('acct_devices');
    return { pin: pin, deviceId: b.deviceId, devices: devs.devices };`);

  // 从 Node 侧直连 9211，确认真的监听在这个端口
  let reachable = 'unreachable';
  try {
    const net = await import('node:net');
    await new Promise((resolve, reject) => {
      const s = net.connect(9211, '127.0.0.1');
      s.setTimeout(2000);
      s.on('connect', () => { reachable = 'listening'; s.destroy(); resolve(); });
      s.on('error', (e) => { reachable = 'error ' + e.code; resolve(); });
      s.on('timeout', () => { reachable = 'timeout'; s.destroy(); resolve(); });
    });
  } catch (e) { reachable = 'err ' + e.message; }
  out.port9211 = reachable;

  out.cleanup = await ev(`
    await window.__TAURI__.core.invoke('host_toggle', { on: false });
    await window.__TAURI__.core.invoke('acct_unbind', { deviceId: '${out.setup.deviceId}' }).catch(function(){});
    await window.__TAURI__.core.invoke('acct_logout').catch(function(){});
    var cur = await window.__TAURI__.core.invoke('settings_get');
    await window.__TAURI__.core.invoke('settings_save', { settings: { autoStart: false, autoHost: false,
      preventSleep: true, fixedPin: false, customPin: '', allowClipboard: true, allowInput: true,
      hotkeys: true, textWhole: false, hostPort: 9200, relayHost: '', relayPort: 9000,
      relayTls: true, quality: 'std' } });
    return 'ok';`);

  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
