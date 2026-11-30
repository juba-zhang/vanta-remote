// 界面走查：未登录进登录页 → 登录 → 设备页出现账号设备 → 点设备走 lookup → 填参
const PORT = process.argv[2] || '9236';
const USER = process.argv[3] || 'zhangtf';
const PASS = process.argv[4] || '123456';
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
    if (r.result?.exceptionDetails) throw new Error(JSON.stringify(r.result.exceptionDetails).slice(0, 500));
    return r.result?.result?.value;
  };
  const until = async (expr, ms = 15000) => {
    const t0 = Date.now(); let last;
    while (Date.now() - t0 < ms) { last = await ev(expr); if (last) return last; await sleep(300); }
    return last;
  };
  await send('Runtime.enable');
  const out = {};

  out.startPage = await ev(`
    await window.__TAURI__.core.invoke('api_logout').catch(function(){});
    await loadAcct(); renderAccount(); showPage('account');
    return { page: state.page, loginVisible: !document.getElementById('acctLoginPane').hidden,
             apiHint: document.getElementById('apiBaseHint').textContent,
             hasServerInput: !!document.getElementById('acctServer') };`);

  // 用界面登录
  out.loginUi = await ev(`
    document.getElementById('acctUsername').value = '${USER}';
    document.getElementById('acctPassword').value = '${PASS}';
    document.getElementById('acctSubmit').click();
    return 'clicked';`);
  out.logged = await until(`return (state.acct && state.acct.loggedIn) ? state.acct.username : ''`);
  await sleep(1200);

  out.devicesPage = await ev(`
    showPage('devices');
    await new Promise(function(r){ setTimeout(r, 6000); });
    var rows = [...document.querySelectorAll('#deviceList .row')].map(function(r){ return r.innerText.replace(/\\s+/g,' ').trim(); });
    return { page: state.page, rows: rows };`);

  // 点第一台设备的「连接」：同账号应当免码（不弹 prompt）
  out.clickConnect = await ev(`
    window.__promptCount = 0;
    window.__origPrompt = window.prompt;
    window.prompt = function(){ window.__promptCount++; return null; };
    var btn = document.querySelector('#deviceList .row [data-act="connect"]:not([disabled])');
    if (!btn) { window.prompt = window.__origPrompt; return '没有可连接的行'; }
    btn.click();
    await new Promise(function(r){ setTimeout(r, 4000); });
    window.prompt = window.__origPrompt;
    return { promptCount: window.__promptCount,
             page: state.page,
             mode: (document.querySelector('#modeSeg .seg-item.active')||{}).dataset ? document.querySelector('#modeSeg .seg-item.active').dataset.mode : '',
             peerDevice: document.getElementById('peerDevice').value,
             peerPin: document.getElementById('peerPin').value,
             peerId: document.getElementById('peerId').value };`);

  // 账号页信息
  out.accountPage = await ev(`
    showPage('account');
    await new Promise(function(r){ setTimeout(r, 800); });
    return { name: document.getElementById('acctHomeName').textContent,
             uid: document.getElementById('acctHomeUid').textContent,
             remain: document.getElementById('acctHomeRemain').textContent,
             device: document.getElementById('acctHomeDevice').textContent,
             code: document.getElementById('acctHomeCode').textContent,
             hint: document.getElementById('acctHomeHint').textContent };`);

  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
