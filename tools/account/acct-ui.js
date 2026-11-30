// 通过 WebView2 CDP 驱动 VANTA 桌面端，验证账号界面与后端命令
// 前置：应用以 WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS=--remote-debugging-port=9223 启动
// 用法: node acct-ui.js [port]
const PORT = process.argv[2] || '9223';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function pick() {
  for (let i = 0; i < 40; i++) {
    try {
      const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
      const p = list.find((t) => t.type === 'page' && t.webSocketDebuggerUrl);
      if (p) return p;
    } catch { }
    await sleep(250);
  }
  throw new Error('找不到页面目标');
}

async function main() {
  const page = await pick();
  console.log('页面:', page.url, page.title);
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((res, rej) => { ws.onopen = res; ws.onerror = () => rej(new Error('ws error')); });
  let id = 0;
  const pending = new Map();
  ws.onmessage = (ev) => {
    const m = JSON.parse(ev.data);
    if (m.id && pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); }
  };
  const send = (method, params = {}) => new Promise((res) => {
    const mid = ++id; pending.set(mid, res);
    ws.send(JSON.stringify({ id: mid, method, params }));
  });
  const evalJs = async (expr) => {
    const r = await send('Runtime.evaluate', {
      expression: `(async () => { ${expr} })()`, awaitPromise: true, returnByValue: true,
    });
    if (r.result?.exceptionDetails) throw new Error('JS 异常: ' + JSON.stringify(r.result.exceptionDetails).slice(0, 500));
    return r.result?.result?.value;
  };
  const until = async (expr, ms = 6000) => {
    const t0 = Date.now();
    let last;
    while (Date.now() - t0 < ms) { last = await evalJs(expr); if (last) return last; await sleep(200); }
    return last;
  };
  await send('Runtime.enable');
  const out = {};

  // 0) 先退出已登录状态，回到未登录界面
  await evalJs(`await window.__TAURI__.core.invoke('acct_logout'); await loadAcct(); renderAccount(); return 1;`);

  out.boot = await evalJs(`return document.getElementById('sideName').textContent`);
  out.pageOpen = await evalJs(`
    showPage('account');
    return { active: document.getElementById('page-account').classList.contains('active'),
             loginVisible: !document.getElementById('acctLoginPane').hidden,
             server: document.getElementById('acctServer').value };`);

  const acct = 'ui' + Date.now().toString().slice(-6);
  out.fill = await evalJs(`
    document.querySelector('#acctSeg [data-mode="register"]').click();
    document.getElementById('acctServer').value = 'http://127.0.0.1:9100';
    document.getElementById('acctAccount').value = '${acct}';
    document.getElementById('acctPassword').value = 'pw123456';
    document.getElementById('acctNickname').value = 'UI 测试机';
    return { btn: document.getElementById('acctSubmit').textContent };`);

  await evalJs(`document.getElementById('acctSubmit').click(); return 1;`);
  out.registerOk = await until(`return !document.getElementById('acctHome').hidden && 'ok'`);
  out.registered = await evalJs(`
    return { name: document.getElementById('acctHomeName').textContent,
             account: document.getElementById('acctHomeId').textContent,
             sideName: document.getElementById('sideName').textContent,
             sideSub: document.getElementById('sideSub').textContent };`);

  // 启动被控服务，这样中继码才有值
  out.host = await evalJs(`return await window.__TAURI__.core.invoke('host_toggle', { on: true })`);

  await evalJs(`document.getElementById('acctBind').click(); return 1;`);
  out.bound = await until(`const d = document.getElementById('acctHomeDevice').textContent; return (d && d !== '未绑定') ? d : ''`);
  out.afterBind = await evalJs(`
    return { device: document.getElementById('acctHomeDevice').textContent,
             bindBtn: document.getElementById('acctBind').textContent, disabled: document.getElementById('acctBind').disabled };`);

  await evalJs(`document.getElementById('acctHeartbeat').click(); return 1;`);
  out.relay = await until(`const t = document.getElementById('acctHomeRelay').textContent; return (t && t !== '—') ? t : ''`, 5000);

  await evalJs(`showPage('devices'); return 1;`);
  out.devices = await until(`
    const rows = [...document.querySelectorAll('#deviceList .row')].map(r => r.innerText.replace(/\\s+/g, ' ').trim());
    return rows.length ? { count: rows.length, rows } : '';`);

  // 用界面上的「解绑」按钮（不是直接 invoke）验证按钮绑定
  out.clickUnbind = await evalJs(`const b = document.querySelector('#deviceList .row [data-act="unbind"]'); if (!b) return 'no-button'; b.click(); return 'clicked';`);
  out.afterUnbind = await until(`
    const rows = [...document.querySelectorAll('#deviceList .row')].length;
    return rows === 0 ? { rows } : '';`, 6000) || await evalJs(`
    return { rows: document.querySelectorAll('#deviceList .row').length,
             device: document.getElementById('acctHomeDevice').textContent };`);

  // 退出登录后界面回到登录表单
  out.logout = await evalJs(`
    await window.__TAURI__.core.invoke('acct_logout'); await loadAcct(); renderAccount();
    return { loginVisible: !document.getElementById('acctLoginPane').hidden,
             sideName: document.getElementById('sideName').textContent };`);

  const logs = await evalJs(`return document.getElementById('logArea').textContent.split('\\n').filter(Boolean).slice(-6).join(' | ')`);
  out.logs = logs;
  console.log(JSON.stringify(out, null, 2));
  ws.close();
}

main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
