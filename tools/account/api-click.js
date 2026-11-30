// 点设备「连接」的完整路径：lookup（同账号免码）→ 填参 →（未配中继时跳到开始协助）
const PORT = process.argv[2] || '9236';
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

  // 等设备列表出来
  for (let i = 0; i < 10; i++) {
    const n = await ev(`showPage('devices'); await new Promise(function(r){setTimeout(r,500)}); return document.querySelectorAll('#deviceList .row [data-act="connect"]:not([disabled])').length;`);
    if (n > 0) break;
  }

  const out = await ev(`
    window.__promptCount = 0;
    const orig = window.prompt;
    window.prompt = function () { window.__promptCount++; return null; };
    // 清掉中继配置，走「未配中继」分支
    await window.__TAURI__.core.invoke('settings_save', { settings: {
      autoStart: false, autoHost: false, preventSleep: true, fixedPin: false, customPin: '',
      allowClipboard: true, allowInput: true, hotkeys: true, textWhole: false,
      hostPort: 9200, relayHost: '', relayPort: 9000, relayTls: true, quality: 'std' } });
    await loadSettings();
    const btn = document.querySelector('#deviceList .row [data-act="connect"]:not([disabled])');
    if (!btn) { window.prompt = orig; return { error: '没有可连接按钮' }; }
    btn.click();
    await new Promise(function (r) { setTimeout(r, 2500); });
    window.prompt = orig;
    return {
      promptCount: window.__promptCount,
      page: state.page,
      peerDevice: document.getElementById('peerDevice').value,
      peerPin: document.getElementById('peerPin').value,
      log: document.getElementById('logArea').textContent.split('\\n').filter(Boolean).slice(-3).join(' | '),
    };`);
  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
