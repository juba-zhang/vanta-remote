// 端到端：账号 → 公网中继 → 连上（用假被控端，不依赖真手机）
// 前置：中继 jar 在 9000，FakeHost 以设备码 TESTDEV / PIN 123456 登记；
//       应用以 VANTA_RELAY_HOST/VANTA_RELAY_PORT/VANTA_RELAY_DEVICE 启动。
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
    const t0 = Date.now();
    let last;
    while (Date.now() - t0 < ms) { last = await ev(expr); if (last) return last; await sleep(300); }
    return last;
  };
  await send('Runtime.enable');
  const out = {};
  const acct = 'rly' + Date.now().toString().slice(-6);

  out.setup = await ev(`
    await window.__TAURI__.core.invoke('disconnect', { reason: 'reset' }).catch(() => {});
    await window.__TAURI__.core.invoke('acct_logout').catch(() => {});
    const r = await window.__TAURI__.core.invoke('acct_register', { server: 'http://127.0.0.1:9100', account: '${acct}', password: 'pw123456', nickname: '中继E2E' });
    const b1 = await window.__TAURI__.core.invoke('acct_bind_device', { name: 'relay-phone' });
    await window.__TAURI__.core.invoke('acct_heartbeat_now');
    const b2 = await window.__TAURI__.core.invoke('acct_bind_device', { name: 'this-pc' });
    await window.__TAURI__.core.invoke('acct_heartbeat_now');
    await loadAcct(); renderAccount();
    const devs = await window.__TAURI__.core.invoke('acct_devices');
    return { account: r.account, remoteId: b1.deviceId, selfId: b2.deviceId, devices: devs.devices };`);

  out.prefill = await until(`
    showPage('devices');
    await new Promise(r => setTimeout(r, 1200));
    const rows = [...document.querySelectorAll('#deviceList .row')];
    const btn = rows.map(r => r.querySelector('[data-act="relay"]')).find(b => b && !b.disabled);
    if (!btn) return '';
    btn.click();
    await new Promise(r => setTimeout(r, 400));
    return {
      onAssist: document.getElementById('page-assist').classList.contains('active'),
      mode: document.querySelector('#modeSeg .seg-item.active').dataset.mode,
      relayServer: document.getElementById('peerId').value,
      relayPort: document.getElementById('peerPort').value,
      deviceCode: document.getElementById('peerDevice').value,
      focused: document.activeElement && document.activeElement.id,
    };`);

  out.connect = await ev(`
    document.getElementById('tlsCheck').checked = false;   // 本机中继跑的是明文
    document.getElementById('peerPin').value = '123456';
    document.getElementById('connectBtn').click();
    return 'clicked';`);

  out.connected = await until(`return (await window.__TAURI__.core.invoke('is_connected')) ? 'yes' : ''`, 15000);
  await sleep(3000);
  out.after = await ev(`
    return {
      stats: document.getElementById('sessionStats').textContent,
      dev: document.getElementById('sessionDev').textContent,
      status: document.getElementById('connStatus').textContent,
      dims: await window.__TAURI__.core.invoke('frame_dims'),
    };`);

  out.teardown = await ev(`
    await window.__TAURI__.core.invoke('disconnect', { reason: 'relay e2e done' }).catch(() => {});
    await window.__TAURI__.core.invoke('acct_unbind', { deviceId: '${out.setup.remoteId}' }).catch(() => {});
    await window.__TAURI__.core.invoke('acct_unbind', { deviceId: '${out.setup.selfId}' }).catch(() => {});
    await window.__TAURI__.core.invoke('acct_logout').catch(() => {});
    await loadAcct(); renderAccount();
    return 'ok';`);

  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
