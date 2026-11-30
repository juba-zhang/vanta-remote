// 新账号接口联调：登录 → 上报拿 verify_code → 设备列表 → lookup → 退出
const PORT = process.argv[2] || '9235';
const USER = process.argv[3] || 'zhangtf';
const PASS = process.argv[4] || '123456';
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
    if (r.result?.exceptionDetails) throw new Error(JSON.stringify(r.result.exceptionDetails).slice(0, 500));
    return r.result?.result?.value;
  };
  const until = async (expr, ms = 20000) => {
    const t0 = Date.now(); let last;
    while (Date.now() - t0 < ms) { last = await ev(expr); if (last) return last; await sleep(300); }
    return last;
  };
  await send('Runtime.enable');
  const out = {};

  out.version = await ev(`return await window.__TAURI__.core.invoke('vanta_version')`);
  out.boot = await ev(`return await window.__TAURI__.core.invoke('api_status')`);

  // 登录（测试账号由用户提供）
  out.login = await ev(`
    try {
      const r = await window.__TAURI__.core.invoke('api_login', { username: '${USER}', password: '${PASS}' });
      return { ok: true, username: r.username, uid: r.uid, remainSecs: r.remainSecs, apiBase: r.apiBase };
    } catch (e) { return { ok: false, err: String(e) }; }`);

  if (!out.login.ok) {
    console.log(JSON.stringify(out, null, 2));
    ws.close();
    return;
  }

  out.statusAfterLogin = await ev(`return await window.__TAURI__.core.invoke('api_status')`);

  // 设为被控 → 上报拿 verify_code
  out.pin = await ev(`
    try { return await window.__TAURI__.core.invoke('host_toggle', { on: true }); }
    catch (e) { return 'ERR ' + String(e); }`);
  out.host = await until(`const h = await window.__TAURI__.core.invoke('host_status'); return (h.verifyCode && h.verifyCode.length === 6) ? h : '';`);

  out.devices = await ev(`
    try {
      const r = await window.__TAURI__.core.invoke('api_devices');
      return { count: r.devices.length, devices: r.devices, selfDeviceId: r.deviceId };
    } catch (e) { return 'ERR ' + String(e); }`);

  // 同账号 lookup（免 code）
  const selfId = (out.devices && out.devices.selfDeviceId) || '';
  out.lookupNoCode = selfId ? await ev(`
    try { await window.__TAURI__.core.invoke('api_lookup', { deviceId: '${selfId}', code: '' }); return 'ok(免验证码)'; }
    catch (e) { return '拒绝: ' + String(e); }`) : '跳过';

  // 错误验证码应该被拒
  out.lookupWrongCode = selfId ? await ev(`
    try { await window.__TAURI__.core.invoke('api_lookup', { deviceId: '${selfId}', code: '000000' }); return '意外通过'; }
    catch (e) { return '按预期拒绝: ' + String(e); }`) : '跳过';

  out.tokenFile = await ev(`
    return (await window.__TAURI__.core.invoke('api_status')).loggedIn ? '已持久化' : '没写进去';`);

  // 停掉被控 + 退出登录
  out.teardown = await ev(`
    await window.__TAURI__.core.invoke('host_toggle', { on: false }).catch(function(){});
    await window.__TAURI__.core.invoke('api_logout').catch(function(){});
    return await window.__TAURI__.core.invoke('api_status');`);

  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
