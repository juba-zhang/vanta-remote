// 调试：在运行中的应用里直接调用账号命令，打印返回值与日志
const PORT = process.argv[2] || '9223';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function pick() {
  const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
  return list.find((t) => t.type === 'page' && t.webSocketDebuggerUrl);
}

async function main() {
  const page = await pick();
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((res, rej) => { ws.onopen = res; ws.onerror = () => rej(new Error('ws')); });
  let id = 0; const pending = new Map();
  ws.onmessage = (ev) => { const m = JSON.parse(ev.data); if (m.id && pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); } };
  const send = (method, params = {}) => new Promise((res) => { const mid = ++id; pending.set(mid, res); ws.send(JSON.stringify({ id: mid, method, params })); });
  const evalJs = async (expr) => {
    const r = await send('Runtime.evaluate', { expression: `(async () => { ${expr} })()`, awaitPromise: true, returnByValue: true });
    if (r.result?.exceptionDetails) throw new Error(JSON.stringify(r.result.exceptionDetails).slice(0, 500));
    return r.result?.result?.value;
  };
  await send('Runtime.enable');

  const st = await evalJs(`return await window.__TAURI__.core.invoke('acct_status')`);
  console.log('acct_status:', JSON.stringify(st));

  const dev = await evalJs(`return await window.__TAURI__.core.invoke('acct_devices')`);
  console.log('acct_devices:', JSON.stringify(dev));

  const id0 = dev.devices?.[0]?.id;
  if (id0) {
    try {
      const r = await evalJs(`return await window.__TAURI__.core.invoke('acct_unbind', { deviceId: '${id0}' })`);
      console.log('unbind ok:', JSON.stringify(r));
    } catch (e) { console.log('unbind 失败:', e.message); }
    const after = await evalJs(`return await window.__TAURI__.core.invoke('acct_devices')`);
    console.log('after:', JSON.stringify(after));
  }
  const logs = await evalJs(`return document.getElementById('logArea').textContent.split('\\n').slice(-12).join(' | ')`);
  console.log('日志:', logs);
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
