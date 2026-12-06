// VANTA 0.12.0 UI 冒烟：CDP 连到运行中的 vanta-desktop，逐页截图 + 布局/样式断言 + 控制台错误
// 用法：node tools/account/ui-smoke.js [port] [outPrefix]
const PORT = process.argv[2] || '9251';
const OUT = process.argv[3] || 'D:\\deepseek\\Feiyu\\out\\ui012';
const fs = require('fs');

async function main() {
  const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
  const page = list.find((t) => t.type === 'page');
  if (!page) throw new Error('no page target');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((res, rej) => {
    ws.onopen = res;
    ws.onerror = () => rej(new Error('ws error'));
  });
  let id = 0;
  const pend = new Map();
  const errors = [];
  ws.onmessage = (e) => {
    const m = JSON.parse(e.data);
    if (m.id && pend.has(m.id)) {
      pend.get(m.id)(m);
      pend.delete(m.id);
      return;
    }
    if (m.method === 'Log.entryAdded' && m.params.entry.level === 'error') errors.push(m.params.entry.text);
    if (m.method === 'Runtime.exceptionThrown')
      errors.push(m.params.exceptionDetails.exception?.description || m.params.exceptionDetails.text);
  };
  const send = (method, params = {}) =>
    new Promise((r) => {
      const i = ++id;
      pend.set(i, r);
      ws.send(JSON.stringify({ id: i, method, params }));
    });
  await send('Runtime.enable');
  await send('Log.enable');
  await send('Page.enable');

  const ev = async (expr) => {
    const r = await send('Runtime.evaluate', {
      expression: `(async () => { ${expr} })()`,
      awaitPromise: true,
      returnByValue: true,
    });
    if (r.result && r.result.exceptionDetails)
      return { __err: (r.result.exceptionDetails.exception?.description || '').slice(0, 400) };
    return r.result && r.result.result ? r.result.result.value : null;
  };
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const shot = async (name) => {
    const r = await send('Page.captureScreenshot', { format: 'png' });
    if (r.result && r.result.data) {
      const p = `${OUT}-${name}.png`;
      fs.writeFileSync(p, Buffer.from(r.result.data, 'base64'));
      return p;
    }
    return 'fail';
  };
  const store = (expr) =>
    ev(`const s = window.__VANTA_STORE__.getState(); return ${expr};`);
  const out = {};

  await sleep(1200);
  out.title = await ev('return document.title');
  out.viewport = await ev('return { w: innerWidth, h: innerHeight, dpr: devicePixelRatio }');
  out.style = await ev(`
    const cs = getComputedStyle(document.body);
    const frame = document.querySelector('.app-frame');
    const fc = frame ? getComputedStyle(frame) : null;
    const side = document.querySelector('aside');
    return {
      bodyBg: cs.backgroundColor,
      appFrameRadius: fc ? fc.borderTopLeftRadius : null,
      sidebarWidth: side ? side.getBoundingClientRect().width : null,
      overflowX: document.documentElement.scrollWidth > innerWidth,
      font: cs.fontFamily.slice(0, 80),
    };`);
  out.runtime = await store(
    '{ page: s.page, loggedIn: !!(s.acct && s.acct.loggedIn), user: s.acct && s.acct.username, uid: s.acct && s.acct.uid, hostRunning: !!(s.host && s.host.running), devices: s.devices.length, theme: s.theme }',
  );
  out.dashShot = await shot('dashboard');

  const pages = ['devices', 'assist', 'workspace', 'files', 'settings'];
  for (const p of pages) {
    await ev(`window.__VANTA_STORE__.getState().switchPage('${p}'); return true;`);
    await sleep(p === 'files' ? 1500 : 800);
    out[p + 'Shot'] = await shot(p);
    out[p + 'Page'] = await store('s.page');
    out[p + 'Text'] = await ev(
      'const m = document.querySelector("main"); return (m ? m.innerText : "").replace(/\\s+/g, " ").slice(0, 160);',
    );
    out[p + 'OverflowX'] = await ev('return document.documentElement.scrollWidth > innerWidth');
    out[p + 'Cards'] = await ev('return document.querySelectorAll("main .card, main [class*=rounded-xl2]").length');
  }

  out.settings = await store(
    's.settings ? { count: Object.keys(s.settings).length, relayHost: s.settings.relayHost, relayPort: s.settings.relayPort, hostPort: s.settings.hostPort, tls: s.settings.relayTls } : null',
  );
  out.local = await store('{ path: s.localPath, rows: s.locals.length }');
  out.remote = await store('{ path: s.remotePath, rows: s.remotes.length }');
  out.transfer = await store('s.transfer');

  // 命令面板
  await ev("window.__VANTA_STORE__.getState().setPalette(true); return true;");
  await sleep(450);
  out.paletteShot = await shot('palette');
  out.paletteItems = await ev('return document.querySelectorAll("[data-idx]").length');
  await ev("window.__VANTA_STORE__.getState().setPalette(false); return true;");

  // 连接弹窗
  await ev('window.__VANTA_STORE__.getState().setConnectModal(true); return true;');
  await sleep(450);
  out.connectShot = await shot('connect-modal');
  out.connectModal = await ev('return !!document.querySelector("[data-testid=connect-modal]")');
  await ev('window.__VANTA_STORE__.getState().setConnectModal(false); return true;');

  // 账号弹窗
  await ev('window.__VANTA_STORE__.getState().setAcctModal(true); return true;');
  await sleep(450);
  out.acctShot = await shot('acct-modal');
  out.acctModalVisible = await ev('return !!document.querySelector("[data-testid=acct-modal]")');
  await ev('window.__VANTA_STORE__.getState().setAcctModal(false); return true;');

  // 主题
  await ev("window.__VANTA_STORE__.getState().switchPage('dashboard'); window.__VANTA_STORE__.getState().applyTheme('light'); return true;");
  await sleep(500);
  out.lightShot = await shot('light');
  out.lightClass = await ev("return document.documentElement.classList.contains('light-theme')");
  out.lightBg = await ev('return getComputedStyle(document.body).backgroundColor');
  await ev("window.__VANTA_STORE__.getState().applyTheme('dark'); return true;");

  // 后端轻探测
  out.hostStatus = await ev(
    "const h = await window.__TAURI__.core.invoke('host_status'); return { running: h.running, pin: h.pin, deviceId: h.deviceId };",
  );
  out.version = await ev("return await window.__TAURI__.core.invoke('vanta_version');");
  out.devicesApi = await ev(
    "try { const d = await window.__TAURI__.core.invoke('api_devices'); return { ok: true, n: (d.devices||[]).length }; } catch (e) { return { ok: false, e: String(e) }; }",
  );

  out.errors = errors.slice(0, 10);
  fs.writeFileSync(`${OUT}-report.json`, JSON.stringify(out, null, 2));
  console.log(JSON.stringify(out, null, 2));
  ws.close();
}

main().catch((e) => {
  console.error('SMOKE FAILED', e);
  process.exit(1);
});
