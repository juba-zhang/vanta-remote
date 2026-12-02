// 诊断画布为什么没画：检查 frame_data 返回类型、createImageBitmap、绘制调用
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
    if (r.result && r.result.exceptionDetails) return 'JSERR ' + JSON.stringify(r.result.exceptionDetails).slice(0, 400);
    return r.result && r.result.result ? r.result.result.value : null;
  };
  const out = {};
  out.connect = await ev(`try { await window.__TAURI__.core.invoke('connect', { host: '192.168.1.1', port: 9000, pin: '${PIN}', relay: true, deviceCode: '${CODE}', tls: true }); return 'ok'; } catch (e) { return 'ERR ' + e; }`);
  await ev(`switchPage('workspace')`);
  await sleep(3000);
  out.probe = await ev(`
    const seq = await window.__TAURI__.core.invoke('frame_seq');
    const buf = await window.__TAURI__.core.invoke('frame_data');
    const info = {
      seq,
      ctor: buf && buf.constructor ? buf.constructor.name : typeof buf,
      isArray: Array.isArray(buf),
      len: buf && buf.byteLength !== undefined ? buf.byteLength : (buf && buf.length),
      head: null,
    };
    const u8 = new Uint8Array(buf);
    info.head = [u8[0], u8[1], u8[2], u8[3]];
    try {
      const bmp = await createImageBitmap(new Blob([u8], { type: 'image/jpeg' }));
      info.bmp = [bmp.width, bmp.height];
      info.bmpOk = true;
    } catch (e) {
      info.bmpOk = false;
      info.bmpErr = String(e);
    }
    return info;`);
  out.loopState = await ev(`return { running: frameLoopRunning, lastSeq: state.lastSeq, frames: state.frames, drawImage: !!state.drawImage }`);
  out.canvas = await ev(`
    const c = document.getElementById('remoteDesktopCanvas');
    return { w: c.width, h: c.height, cw: c.clientWidth, ch: c.clientHeight };`);
  out.manualDraw = await ev(`
    try {
      const buf = await window.__TAURI__.core.invoke('frame_data');
      const bmp = await createImageBitmap(new Blob([new Uint8Array(buf)], { type: 'image/jpeg' }));
      drawFrame(bmp);
      const d = document.getElementById('remoteDesktopCanvas').getContext('2d')
        .getImageData(20, 20, 1, 1).data;
      return { ok: true, px: [d[0], d[1], d[2], d[3]], size: [bmp.width, bmp.height] };
    } catch (e) { return 'ERR ' + e; }`);
  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
