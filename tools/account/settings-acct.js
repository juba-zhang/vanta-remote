// 验证安装版：设置页「内置账号服务」启动 → 健康检查 → 停止
const PORT = process.argv[2] || '9230';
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
    if (r.result?.exceptionDetails) throw new Error(JSON.stringify(r.result.exceptionDetails).slice(0, 300));
    return r.result?.result?.value;
  };
  await send('Runtime.enable');
  const out = {};

  await ev(`await window.__TAURI__.core.invoke('acct_server_stop').catch(function(){}); showPage('settings'); return 1;`);
  await sleep(500);
  await ev(`document.querySelector('#setTabs [data-tab="network"]').click(); return 1;`);
  await sleep(800);

  out.btn = await ev(`
    const rows = [...document.querySelectorAll('#setNetwork .srow')];
    const row = rows.find((r) => r.querySelector('.stitle').textContent.indexOf('内置账号服务') >= 0);
    const b = row.querySelector('button');
    const label = b.textContent;
    b.click();
    return label;`);
  await sleep(4000);

  out.state = await ev(`
    const rows = [...document.querySelectorAll('#setNetwork .srow')];
    const row = rows.find((r) => r.querySelector('.stitle').textContent.indexOf('内置账号服务') >= 0);
    return row.querySelector('.ssub').textContent;`);

  let health = null;
  for (let i = 0; i < 20; i++) {
    try { health = await (await fetch('http://127.0.0.1:9100/api/health')).text(); break; } catch { await sleep(400); }
  }
  out.health = health;

  out.stopLabel = await ev(`
    const rows = [...document.querySelectorAll('#setNetwork .srow')];
    const row = rows.find((r) => r.querySelector('.stitle').textContent.indexOf('内置账号服务') >= 0);
    const b = row.querySelector('button');
    const label = b.textContent;
    b.click();
    return label;`);
  await sleep(2500);
  let after = 'stopped';
  try { await fetch('http://127.0.0.1:9100/api/health'); after = 'still-up'; } catch { after = 'stopped'; }
  out.afterStop = after;

  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
