// 视觉与交互检查：截图 + 窗口控制 + 设置保存
const PORT = process.argv[2] || '9250';
const OUT = process.argv[3] || 'D:\\\\deepseek\\\\Feiyu\\\\out\\\\ui';
const fs = require('fs');

async function main() {
  const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
  const page = list.find((t) => t.type === 'page');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((res, rej) => { ws.onopen = res; ws.onerror = () => rej(new Error('ws')); });
  let id = 0; const pend = new Map();
  ws.onmessage = (e) => { const m = JSON.parse(e.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); } };
  const send = (method, params = {}) => new Promise((r) => { const i = ++id; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
  await send('Runtime.enable');
  await send('Page.enable');
  const ev = async (expr) => {
    const r = await send('Runtime.evaluate', { expression: `(async () => { ${expr} })()`, awaitPromise: true, returnByValue: true });
    if (r.result && r.result.exceptionDetails) return 'JSERR ' + JSON.stringify(r.result.exceptionDetails).slice(0, 300);
    return r.result && r.result.result ? r.result.result.value : null;
  };
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const shot = async (name) => {
    const r = await send('Page.captureScreenshot', { format: 'png' });
    if (r.result && r.result.data) {
      fs.writeFileSync(`${OUT}-${name}.png`, Buffer.from(r.result.data, 'base64'));
      return `${OUT}-${name}.png`;
    }
    return 'fail';
  };
  const out = {};

  // 保存中继设置
  out.settings = await ev(`
    const s = Object.assign({}, await window.__TAURI__.core.invoke('settings_get'));
    s.relayHost = '192.168.1.1'; s.relayPort = 9000; s.relayTls = true;
    const r = await window.__TAURI__.core.invoke('settings_save', { settings: s });
    return { relayHost: r.relayHost, relayPort: r.relayPort, tls: r.relayTls };`);

  await sleep(500);
  out.dashShot = await shot('dashboard');

  await ev(`switchPage('devices')`);
  await sleep(700);
  out.devicesShot = await shot('devices');

  await ev(`switchPage('workspace')`);
  await sleep(500);
  out.workspaceShot = await shot('workspace');

  await ev(`switchPage('files')`);
  await sleep(1200);
  out.filesShot = await shot('files');
  out.localRows = await ev(`return document.getElementById('localFileList').children.length`);
  out.localPath = await ev(`return state.localPath`);

  await ev(`switchPage('settings')`);
  await sleep(600);
  out.settingsShot = await shot('settings');
  out.relayInput = await ev(`return document.getElementById('setRelayHost').value`);

  await ev(`switchPage('assist')`);
  await sleep(400);
  out.assistShot = await shot('assist');

  // 账号弹窗
  await ev(`openAccountModal()`);
  await sleep(400);
  out.acctShot = await shot('account');
  out.acctModalVisible = await ev(`return !document.getElementById('acctModal').classList.contains('hidden')`);
  await ev(`closeAccountModal()`);

  // 窗口控制（最大化/还原）
  out.maxBefore = await ev(`return await window.__TAURI__.window.getCurrentWindow().isMaximized()`);
  out.maxAfter = await ev(`
    const w = window.__TAURI__.window.getCurrentWindow();
    await w.maximize();
    await new Promise(r => setTimeout(r, 600));
    return await w.isMaximized();`);
  out.maxClass = await ev(`return document.documentElement.classList.contains('window-max')`);
  await ev(`
    const w = window.__TAURI__.window.getCurrentWindow();
    await w.unmaximize();
    await new Promise(r => setTimeout(r, 500));
    return 1;`);

  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
