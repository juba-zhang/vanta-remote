// 端到端：账号 → 局域网直连 → 真画面
// 思路：本机开被控服务后绑定两台「设备」（一台本机 + 一台别的机器），
//       再在账号设备列表里点非本机那台的「直连」，用自动填好的地址连上真被控服务。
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
  const acct = 'e2e' + Date.now().toString().slice(-6);

  // 1) 注册 + 开被控服务 + 绑定两台设备（第一台拿到局域网地址）
  out.setup = await ev(`
    await window.__TAURI__.core.invoke('disconnect', { reason: 'reset' }).catch(() => {});
    await window.__TAURI__.core.invoke('acct_logout').catch(() => {});
    const r = await window.__TAURI__.core.invoke('acct_register', { server: 'http://127.0.0.1:9100', account: '${acct}', password: 'pw123456', nickname: 'E2E' });
    const pin = await window.__TAURI__.core.invoke('host_toggle', { on: true });
    const b1 = await window.__TAURI__.core.invoke('acct_bind_device', { name: 'remote-phone' });
    await window.__TAURI__.core.invoke('acct_heartbeat_now');
    const b2 = await window.__TAURI__.core.invoke('acct_bind_device', { name: 'this-pc' });
    await window.__TAURI__.core.invoke('acct_heartbeat_now');
    await loadAcct(); renderAccount();
    const devs = await window.__TAURI__.core.invoke('acct_devices');
    return { account: r.account, remoteId: b1.deviceId, selfId: b2.deviceId, pin, devices: devs.devices };`);

  // 2) 在账号设备列表里点非本机那台的「直连」
  out.prefill = await until(`
    showPage('devices');
    await new Promise(r => setTimeout(r, 1200));
    const rows = [...document.querySelectorAll('#deviceList .row')];
    const btn = rows.map(r => r.querySelector('[data-act="lan"]')).find(b => b && !b.disabled);
    if (!btn) return '';
    btn.click();
    await new Promise(r => setTimeout(r, 400));
    return {
      onAssist: document.getElementById('page-assist').classList.contains('active'),
      mode: document.querySelector('#modeSeg .seg-item.active').dataset.mode,
      ip: document.getElementById('peerId').value,
      port: document.getElementById('peerPort').value,
      focused: document.activeElement && document.activeElement.id,
    };`);

  // 3) 填上识别码并连接
  out.connect = await ev(`
    document.getElementById('peerPin').value = '${out.setup.pin}';
    document.getElementById('connectBtn').click();
    return 'clicked';`);

  const connected = await until(`return (await window.__TAURI__.core.invoke('is_connected')) ? 'yes' : ''`, 12000);
  out.connected = connected;
  const seq0 = await ev(`return await window.__TAURI__.core.invoke('frame_seq')`);
  await sleep(3500);
  const seq1 = await ev(`return await window.__TAURI__.core.invoke('frame_seq')`);
  out.frames = { first: seq0, later: seq1, delta: seq1 - seq0 };
  out.picture = await ev(`
    const c = document.getElementById('canvas');
    return { w: c.width, h: c.height, drawn: c.style.display !== 'none',
             hintShown: document.getElementById('screenHint').style.display !== 'none',
             stats: document.getElementById('sessionStats').textContent };`);

  // 4) 断开 + 清理（关被控、退出账号；测试设备留在账号里无所谓）
  out.teardown = await ev(`
    await window.__TAURI__.core.invoke('disconnect', { reason: 'e2e done' }).catch(() => {});
    await window.__TAURI__.core.invoke('host_toggle', { on: false }).catch(() => {});
    await window.__TAURI__.core.invoke('acct_unbind', { deviceId: '${out.setup.remoteId}' }).catch(() => {});
    await window.__TAURI__.core.invoke('acct_unbind', { deviceId: '${out.setup.selfId}' }).catch(() => {});
    await window.__TAURI__.core.invoke('acct_logout').catch(() => {});
    await loadAcct(); renderAccount();
    return 'ok';`);

  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
