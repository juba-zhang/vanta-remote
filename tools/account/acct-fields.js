// 调试：读取账号设备字段，确认 lanIp/lanPort 有没有上报上来
const PORT = process.argv[2] || '9224';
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
  await send('Runtime.enable');
  console.log('status  :', JSON.stringify(await ev(`return await window.__TAURI__.core.invoke('acct_status')`)));
  console.log('host    :', JSON.stringify(await ev(`return await window.__TAURI__.core.invoke('host_status')`)));
  console.log('hb      :', JSON.stringify(await ev(`
     try { await window.__TAURI__.core.invoke('acct_heartbeat_now'); return 'sent'; } catch (e) { return 'ERR ' + e; }`)));
  console.log('devices :', JSON.stringify(await ev(`return await window.__TAURI__.core.invoke('acct_devices')`)));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
