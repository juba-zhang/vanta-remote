// 验证内置账号服务：设置页点「启动」→ 健康检查 → 注册登录 → 停掉
const PORT = process.argv[2] || '9224';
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
  throw new Error('找不到页面');
}

async function main() {
  const page = await pick();
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((res, rej) => { ws.onopen = res; ws.onerror = () => rej(new Error('ws')); });
  let id = 0; const pending = new Map();
  ws.onmessage = (ev) => { const m = JSON.parse(ev.data); if (m.id && pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); } };
  const send = (m, p = {}) => new Promise((r) => { const mid = ++id; pending.set(mid, r); ws.send(JSON.stringify({ id: mid, method: m, params: p })); });
  const ev = async (expr) => {
    const r = await send('Runtime.evaluate', { expression: `(async () => { ${expr} })()`, awaitPromise: true, returnByValue: true });
    if (r.result?.exceptionDetails) throw new Error(JSON.stringify(r.result.exceptionDetails).slice(0, 400));
    return r.result?.result?.value;
  };
  const until = async (expr, ms = 15000) => {
    const t0 = Date.now(); let last;
    while (Date.now() - t0 < ms) { last = await ev(expr); if (last) return last; await sleep(300); }
    return last;
  };
  await send('Runtime.enable');
  const out = {};

  out.before = await ev(`
    await window.__TAURI__.core.invoke('acct_server_stop').catch(() => {});
    showPage('settings');
    await new Promise(r => setTimeout(r, 600));
    return {
      state: document.getElementById('acctServerState').textContent,
      dataDir: document.getElementById('acctServerData').value,
      startDisabled: document.getElementById('acctServerStart').disabled,
      stopDisabled: document.getElementById('acctServerStop').disabled,
    };`);

  await ev(`document.getElementById('acctServerStart').click(); return 1;`);
  out.started = await until(`const t = document.getElementById('acctServerState').textContent; return t.includes('运行中') ? t : '';`);
  out.statusCmd = await ev(`return await window.__TAURI__.core.invoke('acct_server_status')`);

  // 真的从 HTTP 打一次健康检查
  let health = null;
  for (let i = 0; i < 25; i++) {
    try { health = await (await fetch('http://127.0.0.1:9100/api/health')).text(); break; } catch { }
    await sleep(300);
  }
  out.health = health;

  // 通过界面注册一个账号，确认内置服务可正常用
  const acct = 'builtin' + Date.now().toString().slice(-5);
  out.register = await ev(`
    const r = await window.__TAURI__.core.invoke('acct_register', { server: 'http://127.0.0.1:9100', account: '${acct}', password: 'pw123456', nickname: '内置服务' });
    await window.__TAURI__.core.invoke('acct_logout').catch(() => {});
    return { account: r.account, nick: r.nickname, loggedIn: r.loggedIn };`);

  await ev(`document.getElementById('acctServerStop').click(); return 1;`);
  out.stopped = await until(`const t = document.getElementById('acctServerState').textContent; return t.includes('未运行') ? t : '';`);
  await sleep(600);
  let afterHealth = 'reachable';
  try { await fetch('http://127.0.0.1:9100/api/health'); } catch { afterHealth = 'stopped'; }
  out.afterStopHealth = afterHealth;

  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
