// 新版 UI 自检：重载页面后收集所有控制台报错，逐页截图并核对关键元素
const PORT = process.argv[2] || '9250';
const OUT = process.argv[3] || 'D:\\deepseek\\Feiyu\\out\\ui-v080';
const fs = require('fs');

async function main() {
  const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
  const page = list.find((t) => t.type === 'page');
  if (!page) throw new Error('没有可调试的页面，WebView2 是否带 --remote-debugging-port 启动？');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((res, rej) => { ws.onopen = res; ws.onerror = () => rej(new Error('ws 连接失败')); });

  let id = 0;
  const pend = new Map();
  const errors = [];
  const logs = [];
  ws.onmessage = (e) => {
    const m = JSON.parse(e.data);
    if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); return; }
    if (m.method === 'Runtime.exceptionThrown') {
      const d = m.params.exceptionDetails;
      errors.push('EXCEPTION ' + (d.exception && d.exception.description ? d.exception.description : d.text).split('\n').slice(0, 3).join(' | '));
    }
    if (m.method === 'Runtime.consoleAPICalled' && m.params.type === 'error') {
      errors.push('CONSOLE ' + m.params.args.map((a) => a.value || a.description || a.type).join(' ').slice(0, 300));
    }
    if (m.method === 'Log.entryAdded' && m.params.entry.level === 'error') {
      logs.push('LOG ' + m.params.entry.text.slice(0, 300));
    }
  };
  const send = (method, params = {}) => new Promise((r) => { const i = ++id; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
  await send('Runtime.enable');
  await send('Page.enable');
  await send('Log.enable');

  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const ev = async (expr) => {
    const r = await send('Runtime.evaluate', { expression: `(async () => { ${expr} })()`, awaitPromise: true, returnByValue: true });
    if (r.result && r.result.exceptionDetails) {
      const d = r.result.exceptionDetails;
      return 'JSERR ' + (d.exception && d.exception.description ? d.exception.description.split('\n')[0] : d.text);
    }
    return r.result && r.result.result ? r.result.result.value : null;
  };
  const shot = async (name) => {
    const r = await send('Page.captureScreenshot', { format: 'png' });
    if (r.result && r.result.data) {
      const p = `${OUT}-${name}.png`;
      fs.writeFileSync(p, Buffer.from(r.result.data, 'base64'));
      return p;
    }
    return 'fail';
  };

  // 重载，抓初始化阶段的报错
  await send('Page.reload', { ignoreCache: true });
  await sleep(2200);

  const out = { errors, logs, shots: {}, checks: {} };
  out.checks.tauriInjected = await ev(`return !!(window.__TAURI__ && window.__TAURI__.core)`);
  out.checks.title = await ev(`return document.title`);
  out.checks.brand = await ev(`return (document.querySelector('.brand-sub')||{}).textContent || ''`);

  out.shots.dashboard = await shot('01-dashboard');
  out.checks.dash = await ev(`return {
    page: typeof state !== 'undefined' ? state.page : 'no-state',
    localCode: (document.getElementById('sideLocalCode')||{}).textContent,
    acctName: (document.getElementById('sideAcctName')||{}).textContent,
    navItems: document.querySelectorAll('.nav-item').length
  }`);

  for (const p of ['devices', 'assist', 'workspace', 'files', 'settings']) {
    const r = await ev(`switchPage('${p}'); await new Promise(r=>setTimeout(r,600)); return state.page`);
    await sleep(700);
    out.shots[p] = await shot('02-' + p);
    out.checks[p] = r;
  }

  out.checks.files = await ev(`return {
    localRows: (document.getElementById('localFileList')||{}).children.length,
    localPath: state.localPath,
    remoteText: ((document.getElementById('remoteFileList')||{}).textContent||'').trim().slice(0,40)
  }`);
  out.checks.settings = await ev(`return {
    relayHost: (document.getElementById('setRelayHost')||{}).value,
    relayPort: (document.getElementById('setRelayPort')||{}).value,
    codec: !!document.getElementById('codecSelect'),
    autoStart: !!document.getElementById('setAutoStart')
  }`);

  // 账号弹窗
  await ev(`openAccountModal()`);
  await sleep(500);
  out.shots.account = await shot('03-account');
  out.checks.account = await ev(`return {
    visible: !!document.querySelector('.acct-modal, #acctModal'),
    tabs: document.querySelectorAll('.acct-tab').length,
    userInput: !!document.getElementById('acctUser')
  }`);
  await ev(`closeAccountModal()`);
  await sleep(300);

  // 设置回显往返（不改变中继地址，只验证读写一致）
  out.checks.settingsRoundTrip = await ev(`
    const before = await window.__TAURI__.core.invoke('settings_get');
    const after = await window.__TAURI__.core.invoke('settings_save', { settings: before });
    return { sameHost: before.relayHost === after.relayHost, samePort: before.relayPort === after.relayPort, host: after.relayHost };`);

  // 各页面截图后回到首页
  await ev(`switchPage('dashboard')`);
  await sleep(400);

  out.errorsCount = errors.length + logs.length;
  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
