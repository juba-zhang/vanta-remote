// 快速连接 + 立刻下发隐私黑屏，验证被控端亮度
const PORT = process.argv[2] || '9250';
const CODE = process.argv[3] || '';
const PIN = process.argv[4] || '';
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
    if (r.result && r.result.exceptionDetails) return 'JSERR ' + JSON.stringify(r.result.exceptionDetails).slice(0, 200);
    return r.result && r.result.result ? r.result.result.value : null;
  };
  const out = {};
  await ev(`
    window.__logs = [];
    await window.__TAURI__.event.listen('vanta:log', (e) => window.__logs.push('LOG ' + (e.payload && e.payload.msg)));
    await window.__TAURI__.event.listen('vanta:closed', (e) => window.__logs.push('CLOSED ' + JSON.stringify(e.payload)));
    return 1;`);
  if (process.argv[5] === 'off') {
    out.off = await ev(	ry { return await window.__TAURI__.core.invoke('privacy_set', { on: false }); } catch (e) { return 'ERR ' + e; });
    out.net2 = await ev(eturn await window.__TAURI__.core.invoke('net_stats'));
    const a = await ev(eturn await window.__TAURI__.core.invoke('frame_seq'));
    await sleep(3000);
    const b = await ev(eturn await window.__TAURI__.core.invoke('frame_seq'));
    out.frames = b - a;
    console.log(JSON.stringify(out, null, 2));
    ws.close();
    return;
  }
  out.connect = await ev(`try { await window.__TAURI__.core.invoke('connect', { host: '192.168.1.1', port: 9000, pin: '${PIN}', relay: true, deviceCode: '${CODE}', tls: true }); return 'ok'; } catch (e) { return 'ERR ' + e; }`);
  out.connected = await ev(`return await window.__TAURI__.core.invoke('is_connected')`);
  out.privacy = await ev(`try { return await window.__TAURI__.core.invoke('privacy_set', { on: true }); } catch (e) { return 'ERR ' + e; }`);
  await sleep(1500);
  out.net = await ev(`return await window.__TAURI__.core.invoke('net_stats')`);
  out.seq = await ev(`return await window.__TAURI__.core.invoke('frame_seq')`);
  out.logs = await ev(`return window.__logs`);
  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
