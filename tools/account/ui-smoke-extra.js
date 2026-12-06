// 0.12.0 附加检查：最大化圆角、toast、命令面板过滤、设置页滚动、连接失败提示
const PORT = process.argv[2] || '9251';
const fs = require('fs');
async function main() {
  const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
  const page = list.find((t) => t.type === 'page');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((r, j) => { ws.onopen = r; ws.onerror = () => j(new Error('ws')); });
  let id = 0; const pend = new Map(); const errs = [];
  ws.onmessage = (e) => { const m = JSON.parse(e.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); return; }
    if (m.method === 'Runtime.exceptionThrown') errs.push(m.params.exceptionDetails.exception?.description || m.params.exceptionDetails.text); };
  const send = (method, params = {}) => new Promise((r) => { const i = ++id; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
  await send('Runtime.enable');
  const ev = async (expr) => {
    const r = await send('Runtime.evaluate', { expression: `(async () => { ${expr} })()`, awaitPromise: true, returnByValue: true });
    if (r.result && r.result.exceptionDetails) return { __err: (r.result.exceptionDetails.exception?.description || '').slice(0, 300) };
    return r.result && r.result.result ? r.result.result.value : null;
  };
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const shot = async (n) => { const r = await send('Page.captureScreenshot', { format: 'png' }); const p = `D:\\deepseek\\Feiyu\\out\\ui012-${n}.png`; fs.writeFileSync(p, Buffer.from(r.result.data, 'base64')); return p; };
  const out = {};
  // 最大化
  out.max = await ev(`
    const w = window.__TAURI__.window.getCurrentWindow();
    await w.maximize(); await new Promise(r => setTimeout(r, 800));
    const frame = document.querySelector('.app-frame');
    return { isMax: await w.isMaximized(), cls: document.documentElement.classList.contains('window-max'),
      radius: frame ? getComputedStyle(frame).borderTopLeftRadius : null };`);
  out.maxShot = await shot('maximized');
  out.unmax = await ev(`
    const w = window.__TAURI__.window.getCurrentWindow();
    await w.unmaximize(); await new Promise(r => setTimeout(r, 800));
    const frame = document.querySelector('.app-frame');
    return { isMax: await w.isMaximized(), cls: document.documentElement.classList.contains('window-max'),
      radius: frame ? getComputedStyle(frame).borderTopLeftRadius : null };`);
  // toast
  await ev("window.__VANTA_STORE__.getState().toast('冒烟提示：toast 正常', 'ok'); return true;");
  await sleep(350);
  out.toastVisible = await ev('return !!document.querySelector("[data-testid=toast]")');
  out.toastShot = await shot('toast');
  // 命令面板过滤
  await ev("window.__VANTA_STORE__.getState().setPalette(true); return true;");
  await sleep(300);
  out.paletteAll = await ev('return document.querySelectorAll("[data-idx]").length');
  await ev(`const i = document.querySelector('[data-testid=palette-input]'); const s = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value').set; s.call(i,'设置'); i.dispatchEvent(new Event('input',{bubbles:true})); return true;`);
  await sleep(300);
  out.paletteFiltered = await ev('return document.querySelectorAll("[data-idx]").length');
  out.paletteFirst = await ev('const el = document.querySelector("[data-idx]"); return el ? el.innerText.replace(/\\s+/g," ").slice(0,60) : null');
  await ev("window.__VANTA_STORE__.getState().setPalette(false); return true;");
  // 设置页滚到底
  await ev("window.__VANTA_STORE__.getState().switchPage('settings'); return true;");
  await sleep(700);
  out.settingsScroll = await ev(`
    const m = document.querySelector('main'); if (!m) return null;
    m.scrollTop = m.scrollHeight;
    await new Promise(r => setTimeout(r, 400));
    return { h: m.scrollHeight, client: m.clientHeight, top: m.scrollTop, overflowX: document.documentElement.scrollWidth > innerWidth };`);
  out.settingsBottomShot = await shot('settings-bottom');
  // 连接失败路径（离线设备）
  out.connectErr = await ev(`
    const s = window.__VANTA_STORE__.getState();
    const d = s.devices[0];
    if (!d) return 'no device';
    await s.connectToDevice(d.name, d.id, '', d.id);
    await new Promise(r => setTimeout(r, 1500));
    return { page: window.__VANTA_STORE__.getState().page, toasts: window.__VANTA_STORE__.getState().toasts.map(t => t.text) };`);
  out.errors = errs.slice(0, 8);
  fs.writeFileSync('D:\\deepseek\\Feiyu\\out\\ui012-check.json', JSON.stringify(out, null, 2));
  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('FAILED', e); process.exit(1); });
