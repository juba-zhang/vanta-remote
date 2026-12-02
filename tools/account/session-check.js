// 连接 → 采样帧率/RTT → 截图保存 → 断开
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
  out.connect = await ev(`try { await window.__TAURI__.core.invoke('connect', { host: '192.168.1.1', port: 9000, pin: '${PIN}', relay: true, deviceCode: '${CODE}', tls: true }); return 'ok'; } catch (e) { return 'ERR ' + e; }`);
  out.decode = await ev(`return await window.__TAURI__.core.invoke('decode_info')`);
  await sleep(2500);
  const a = await ev(`return await window.__TAURI__.core.invoke('frame_seq')`);
  await sleep(4000);
  const b = await ev(`return await window.__TAURI__.core.invoke('frame_seq')`);
  out.framesIn4s = b - a;
  out.dims = await ev(`return await window.__TAURI__.core.invoke('frame_dims')`);
  out.net = await ev(`return await window.__TAURI__.core.invoke('net_stats')`);
  out.canvas = await ev(`
    const c = document.getElementById('remoteDesktopCanvas');
    const ctx = c.getContext('2d');
    const d = ctx.getImageData(Math.floor(c.width/2), Math.floor(c.height/2), 1, 1).data;
    return { w: c.width, h: c.height, centerPixel: [d[0], d[1], d[2], d[3]] };`);
  out.shot = await ev(`try { const c = document.getElementById('remoteDesktopCanvas'); return await window.__TAURI__.core.invoke('save_screenshot', { dataUrl: c.toDataURL('image/png') }); } catch (e) { return 'ERR ' + e; }`);
  out.disconnect = await ev(`try { await window.__TAURI__.core.invoke('disconnect', { reason: '测试结束' }); return 'ok'; } catch (e) { return 'ERR ' + e; }`);
  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
