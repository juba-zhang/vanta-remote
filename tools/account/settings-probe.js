// 调试：直接调 settings_get/settings_save，看看发生了什么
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
    if (r.result?.exceptionDetails) return 'ERR ' + JSON.stringify(r.result.exceptionDetails).slice(0, 300);
    return r.result?.result?.value;
  };
  await send('Runtime.enable');

  console.log('settings_get:', JSON.stringify(await ev(`return await window.__TAURI__.core.invoke('settings_get')`)));
  console.log('state.settings:', JSON.stringify(await ev(`return state.settings`)));

  console.log('直接 settings_save 测试:', JSON.stringify(await ev(`
    try {
      var cur = await window.__TAURI__.core.invoke('settings_get');
      var payload = { autoStart: true, autoHost: cur.autoHost, preventSleep: cur.preventSleep,
        fixedPin: cur.fixedPin, customPin: cur.customPin, allowClipboard: cur.allowClipboard,
        allowInput: false, hotkeys: cur.hotkeys, textWhole: cur.textWhole,
        hostPort: cur.hostPort, relayHost: cur.relayHost, relayPort: cur.relayPort,
        relayTls: cur.relayTls, quality: cur.quality };
      var r = await window.__TAURI__.core.invoke('settings_save', { settings: payload });
      return { saved: r, allowInput: r.allowInput, autoStartReal: r.autoStartReal };
    } catch (e) { return 'ERR ' + String(e); }`)));

  console.log('send_key 被拦:', JSON.stringify(await ev(`
    try { await window.__TAURI__.core.invoke('send_key', { code: 4 }); return '没拦住'; }
    catch (e) { return String(e).slice(0, 60); }`)));

  // 还原
  console.log('还原:', JSON.stringify(await ev(`
    var cur = await window.__TAURI__.core.invoke('settings_get');
    var payload = { autoStart: false, autoHost: cur.autoHost, preventSleep: cur.preventSleep,
      fixedPin: cur.fixedPin, customPin: cur.customPin, allowClipboard: cur.allowClipboard,
      allowInput: true, hotkeys: cur.hotkeys, textWhole: cur.textWhole,
      hostPort: cur.hostPort, relayHost: cur.relayHost, relayPort: cur.relayPort,
      relayTls: cur.relayTls, quality: cur.quality };
    var r = await window.__TAURI__.core.invoke('settings_save', { settings: payload });
    return { allowInput: r.allowInput, autoStartReal: r.autoStartReal };`)));

  console.log('日志尾部:', JSON.stringify(await ev(`return document.getElementById('logArea2').textContent.split('\\n').filter(Boolean).slice(-5).join(' | ')`)));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
