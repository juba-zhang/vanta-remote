// 验证：账号设备行点「连接」→ 开始协助页的中继参数被自动填好
// 前置：应用以 VANTA_RELAY_HOST / VANTA_RELAY_PORT / VANTA_RELAY_DEVICE 环境变量启动，
//       这样心跳会上报真实的中继信息。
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
  await send('Runtime.enable');

  const out = {};
  const acct = 'relay' + Date.now().toString().slice(-6);

  out.setup = await ev(`
    await window.__TAURI__.core.invoke('acct_logout').catch(() => {});
    const r = await window.__TAURI__.core.invoke('acct_register', { server: 'http://127.0.0.1:9100', account: '${acct}', password: 'pw123456', nickname: '中继预填' });
    const b = await window.__TAURI__.core.invoke('acct_bind_device', { name: 'relay-host-test' });
    await window.__TAURI__.core.invoke('acct_heartbeat_now');
    await loadAcct(); renderAccount();
    return { account: r.account, deviceId: b.deviceId };`);

  out.click = await ev(`
    showPage('devices');
    await new Promise(r => setTimeout(r, 1500));
    const btn = document.querySelector('#deviceList .row [data-act="use"]');
    if (!btn) return { error: '没有连接按钮', list: document.getElementById('deviceList').innerText };
    btn.click();
    await new Promise(r => setTimeout(r, 400));
    return {
      onAssistPage: document.getElementById('page-assist').classList.contains('active'),
      mode: document.querySelector('#modeSeg .seg-item.active').dataset.mode,
      peerId: document.getElementById('peerId').value,
      peerPort: document.getElementById('peerPort').value,
      deviceCode: document.getElementById('peerDevice').value,
      focused: document.activeElement && document.activeElement.id,
      logTail: document.getElementById('logArea').textContent.split('\\n').filter(Boolean).slice(-2).join(' | '),
    };`);

  out.cleanup = await ev(`
    await window.__TAURI__.core.invoke('acct_logout');
    await loadAcct(); renderAccount();
    return 'ok';`);

  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
