// 调试：设备页为什么空
const PORT = process.argv[2] || '9236';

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
    if (r.result?.exceptionDetails) return 'JSERR ' + JSON.stringify(r.result.exceptionDetails).slice(0, 300);
    return r.result?.result?.value;
  };
  await send('Runtime.enable');

  console.log('logged        :', JSON.stringify(await ev(`return state.acct && state.acct.loggedIn`)));
  console.log('api_devices   :', JSON.stringify(await ev(`
    try { const r = await window.__TAURI__.core.invoke('api_devices'); return { n: r.devices.length }; }
    catch (e) { return 'ERR ' + String(e); }`)));
  console.log('refresh       :', JSON.stringify(await ev(`
    try { const l = await refreshAcctDevices(); return { n: l.length }; }
    catch (e) { return 'ERR ' + String(e); }`)));
  console.log('renderDevices :', JSON.stringify(await ev(`
    try {
      await renderDevices();
      return { rows: document.querySelectorAll('#deviceList .row').length,
               text: document.getElementById('deviceList').innerText.slice(0, 200) };
    } catch (e) { return 'ERR ' + String(e); }`)));
  console.log('logs          :', JSON.stringify(await ev(`
    return document.getElementById('logArea').textContent.split('\\n').filter(Boolean).slice(-6).join(' | ')`)));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
