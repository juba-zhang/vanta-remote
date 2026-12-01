// 新服务端联调（Tauri）：api_status → 注册/登录 → 被控上报 → 设备列表 → lookup
const PORT = process.argv[2] || '9241';
const USER = process.argv[3] || ('t' + Date.now().toString().slice(-6));
const PASS = process.argv[4] || 'test123456';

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
    if (r.result?.exceptionDetails) throw new Error(JSON.stringify(r.result.exceptionDetails).slice(0, 400));
    return r.result?.result?.value;
  };
  const until = async (expr, ms = 20000) => {
    const t0 = Date.now(); let last;
    while (Date.now() - t0 < ms) { last = await ev(expr); if (last) return last; await sleep(300); }
    return last;
  };
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  await send('Runtime.enable');
  const out = {};
  const invoke = (m, a) => `await window.__TAURI__.core.invoke('${m}'${a ? ', ' + JSON.stringify(a) : ''})`;

  out.version = await ev(`return ${invoke('vanta_version')}`);
  out.status = await ev(`return ${invoke('api_status')}`);

  out.register = await ev(`
    try {
      const r = ${invoke('api_register', { username: USER, password: PASS })};
      return { ok: true, username: r.username, uid: r.uid, apiBase: r.apiBase };
    } catch (e) { return { ok: false, err: String(e) }; }`);

  out.dupRegister = await ev(`
    try { ${invoke('api_register', { username: USER, password: PASS })}; return '意外成功'; }
    catch (e) { return String(e); }`);

  out.login = await ev(`
    try {
      const r = ${invoke('api_login', { username: USER, password: PASS })};
      return { ok: true, uid: r.uid, remainSecs: r.remainSecs, apiBase: r.apiBase };
    } catch (e) { return { ok: false, err: String(e) }; }`);

  out.pin = await ev(`
    try { return ${invoke('host_toggle', { on: true })}; } catch (e) { return 'ERR ' + String(e); }`);
  out.host = await until(`const h = ${invoke('host_status')}; return (h.verifyCode && h.verifyCode.length === 6) ? h : '';`);
  const hb1 = out.host && out.host.verifyCode;
  await sleep(3000);
  out.hostAgain = await ev(`return ${invoke('host_status')}`);

  out.devices = await ev(`
    try { const r = ${invoke('api_devices')}; return { count: r.devices.length, self: r.deviceId, devices: r.devices };
    } catch (e) { return 'ERR ' + String(e); }`);

  out.lookupSelf = out.devices && out.devices.self ? await ev(`
    try { ${invoke('api_lookup', { deviceId: out.devices.self, code: '' })}; return 'ok'; }
    catch (e) { return 'ERR ' + String(e); }`) : 'skip';

  out.teardown = await ev(`
    await ${invoke('host_toggle', { on: false })}.catch(function(){});
    return 'ok';`);

  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
