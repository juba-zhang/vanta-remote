// 验证：启动内置账号服务后关闭应用，服务进程应一并退出
const PORT = process.argv[2] || '9226';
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
    return r.result?.result?.value;
  };
  await send('Runtime.enable');

  await ev(`document.getElementById('acctServerStart').click(); return 1;`);
  await sleep(3500);
  console.log('启动后状态:', await ev(`return document.getElementById('acctServerState').textContent`));
  try {
    const h = await (await fetch('http://127.0.0.1:9100/api/health')).text();
    console.log('健康检查:', h);
  } catch (e) {
    console.log('健康检查失败:', e.message);
  }

  console.log('关闭应用…');
  await ev(`window.__TAURI__.window.getCurrentWindow().close(); return 1;`).catch(() => {});
  await sleep(3000);

  let state = '已关闭';
  try {
    await fetch('http://127.0.0.1:9100/api/health');
    state = '仍然可访问（说明服务没被关掉）';
  } catch { state = '已关闭'; }
  console.log('退出后 9100:', state);
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
