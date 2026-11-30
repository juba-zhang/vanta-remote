// 设置页 UI 自检 + 开关真生效验证
const PORT = process.argv[2] || '9228';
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
    if (r.result?.exceptionDetails) throw new Error(JSON.stringify(r.result.exceptionDetails).slice(0, 400));
    return r.result?.result?.value;
  };
  const until = async (expr, ms = 8000) => {
    const t0 = Date.now(); let last;
    while (Date.now() - t0 < ms) { last = await ev(expr); if (last) return last; await sleep(250); }
    return last;
  };
  await send('Runtime.enable');
  const out = {};

  out.tabs = await ev(`return [...document.querySelectorAll('#setTabs .tab')].map(function(b){return b.textContent})`);
  out.general = await ev(`return [...document.querySelectorAll('#setGeneral .srow')].map(function(r){return r.querySelector('.stitle').textContent})`);

  // 切到安全页
  await ev(`document.querySelector('#setTabs [data-tab="security"]').click(); return 1;`);
  await sleep(400);
  out.security = await ev(`return [...document.querySelectorAll('#setSecurity .srow')].map(function(r){return r.querySelector('.stitle').textContent})`);
  out.securityVisible = await ev(`return !document.getElementById('setSecurity').hidden && document.getElementById('setGeneral').hidden`);

  // 切到网络页，检查账号服务行
  await ev(`document.querySelector('#setTabs [data-tab="network"]').click(); return 1;`);
  await sleep(800);
  out.network = await ev(`return [...document.querySelectorAll('#setNetwork .srow')].map(function(r){
     var t = r.querySelector('.stitle').textContent;
     var s = r.querySelector('.ssub');
     return t + ' :: ' + (s ? s.textContent : '');
  })`);

  // 开关真生效：关掉「允许控制端发送按键」
  await ev(`document.querySelector('#setTabs [data-tab="security"]').click(); return 1;`);
  await sleep(300);
  out.allowInputBefore = await ev(`return (await window.__TAURI__.core.invoke('settings_get')).allowInput`);
  await ev(`
    var rows = [...document.querySelectorAll('#setSecurity .srow')];
    var row = rows.find(function(r){ return r.querySelector('.stitle').textContent.indexOf('按键') >= 0; });
    row.querySelector('input[type=checkbox]').click();
    return 1;`);
  await sleep(1200);
  out.allowInputAfter = await ev(`return (await window.__TAURI__.core.invoke('settings_get')).allowInput`);
  // 关掉后 send_key 应被拒绝
  out.sendKeyBlocked = await ev(`
    try { await window.__TAURI__.core.invoke('send_key', { code: 4 }); return '没拦住'; }
    catch (e) { return String(e).slice(0, 40); }`);
  // 恢复
  await ev(`
    var rows = [...document.querySelectorAll('#setSecurity .srow')];
    var row = rows.find(function(r){ return r.querySelector('.stitle').textContent.indexOf('按键') >= 0; });
    row.querySelector('input[type=checkbox]').click();
    return 1;`);
  await sleep(1200);
  out.allowInputRestored = await ev(`return (await window.__TAURI__.core.invoke('settings_get')).allowInput`);

  // 开机自启开关（真写注册表）
  await ev(`document.querySelector('#setTabs [data-tab="general"]').click(); return 1;`);
  await sleep(400);
  out.autoStartBefore = await ev(`return (await window.__TAURI__.core.invoke('settings_get')).autoStartReal`);
  await ev(`
    var rows = [...document.querySelectorAll('#setGeneral .srow')];
    var row = rows.find(function(r){ return r.querySelector('.stitle').textContent.indexOf('开机自动启动') >= 0; });
    row.querySelector('input[type=checkbox]').click();
    return 1;`);
  await sleep(1500);
  out.autoStartAfter = await ev(`return (await window.__TAURI__.core.invoke('settings_get')).autoStartReal`);
  // 关回去
  await ev(`
    var rows = [...document.querySelectorAll('#setGeneral .srow')];
    var row = rows.find(function(r){ return r.querySelector('.stitle').textContent.indexOf('开机自动启动') >= 0; });
    row.querySelector('input[type=checkbox]').click();
    return 1;`);
  await sleep(1500);
  out.autoStartRestored = await ev(`return (await window.__TAURI__.core.invoke('settings_get')).autoStartReal`);

  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
