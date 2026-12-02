// 桌面端 → 手机 端到端：点设备卡连接、帧、RTT、隐私黑屏、文件列表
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
    if (r.result && r.result.exceptionDetails) return 'JSERR ' + JSON.stringify(r.result.exceptionDetails).slice(0, 260);
    return r.result && r.result.result ? r.result.result.value : null;
  };
  const out = {};

  out.acct = await ev(`return { user: state.acct && state.acct.username, n: state.devices.length, dev: state.devices[0] && { id: state.devices[0].id, name: state.devices[0].name, online: state.devices[0].online, verify: state.devices[0].verify } }`);
  out.beforePing = await ev(`return JSON.stringify(state.pings)`);

  // 走界面自己的连接逻辑
  out.click = await ev(`
    const d = state.devices[0];
    if (!d) return "没设备";
    connectToDevice(d.name, d.id, d.verify, "657474");
    return "clicked";`);
  await sleep(6000);
  out.connected = await ev(`return await window.__TAURI__.core.invoke('is_connected')`);
  out.pageNow = await ev(`return state.page`);

  const s0 = await ev(`return await window.__TAURI__.core.invoke('frame_seq')`);
  await sleep(3000);
  const s1 = await ev(`return await window.__TAURI__.core.invoke('frame_seq')`);
  out.framesPer3s = s1 - s0;
  out.dims = await ev(`return await window.__TAURI__.core.invoke('frame_dims')`);
  await sleep(4500);
  out.net = await ev(`return await window.__TAURI__.core.invoke('net_stats')`);
  out.canvasBytes = await ev(`return document.getElementById('remoteDesktopCanvas').toDataURL('image/png').length`);

  // 隐私黑屏
  out.privacyOn = await ev(`return await window.__TAURI__.core.invoke('privacy_set', { on: true })`);
  await sleep(1200);
  out.privacyState = await ev(`return (await window.__TAURI__.core.invoke('net_stats')).privacy`);

  // 文件：本地 + 远程
  out.local = await ev(`const r = await window.__TAURI__.core.invoke('local_list', { dir: '' }); return { path: r.path, n: r.rows.length };`);
  await ev(`switchPage('files')`);
  await sleep(2200);
  out.remoteRows = await ev(`return document.getElementById('remoteFileList').children.length`);
  out.remotePath = await ev(`return state.remotePath`);
  out.transfer = await ev(`return await window.__TAURI__.core.invoke('transfer_status')`);

  // 截屏保存
  out.shot = await ev(`try { const c = document.getElementById('remoteDesktopCanvas'); return await window.__TAURI__.core.invoke('save_screenshot', { dataUrl: c.toDataURL('image/png') }); } catch (e) { return 'ERR ' + e; }`);

  // 关隐私
  out.privacyOff = await ev(`return await window.__TAURI__.core.invoke('privacy_set', { on: false })`);

  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
