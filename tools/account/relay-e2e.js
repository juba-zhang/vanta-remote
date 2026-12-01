// 中继端到端：桌面控制端 → 192.168.1.1:9000 → 手机被控端
const PORT = process.argv[2] || '9243';
const HOST = process.argv[3] || '192.168.1.1';
const RPORT = Number(process.argv[4] || 9000);
const PIN = process.argv[5] || '513731';
const DEV = process.argv[6] || '368778';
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
    if (r.result?.exceptionDetails) return 'JSERR ' + JSON.stringify(r.result.exceptionDetails).slice(0, 300);
    return r.result?.result?.value;
  };
  await send('Runtime.enable');

  console.log('connect:', JSON.stringify(await ev(`
    try {
      await window.__TAURI__.core.invoke('connect', { host: '${HOST}', port: ${RPORT}, pin: '${PIN}', relay: true, deviceCode: '${DEV}', tls: true });
      return 'ok';
    } catch (e) { return 'ERR ' + String(e); }`)));

  let connected = false;
  for (let i = 0; i < 40; i++) {
    await sleep(1000);
    const c = await ev(`return await window.__TAURI__.core.invoke('is_connected')`);
    if (i % 5 === 0) {
      const seq = await ev(`return await window.__TAURI__.core.invoke('frame_seq')`);
      console.log(`t=${i}s connected=${c} seq=${seq}`);
    }
    if (c) { connected = true; break; }
  }

  const out = { connected };
  if (connected) {
    const s0 = await ev(`return await window.__TAURI__.core.invoke('frame_seq')`);
    await sleep(3500);
    const s1 = await ev(`return await window.__TAURI__.core.invoke('frame_seq')`);
    out.frames = s1 - s0;
    out.dims = await ev(`return await window.__TAURI__.core.invoke('frame_dims')`);
  }
  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
