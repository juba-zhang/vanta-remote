// 检查内嵌 UI 是否是最新版本 + 页面元素是否齐全
const PORT = process.argv[2] || '9250';
async function main() {
  const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
  const page = list.find((t) => t.type === 'page');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((res, rej) => { ws.onopen = res; ws.onerror = () => rej(new Error('ws')); });
  let id = 0; const pend = new Map();
  ws.onmessage = (e) => { const m = JSON.parse(e.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); } };
  const send = (method, params = {}) => new Promise((r) => { const i = ++id; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
  await send('Runtime.enable');
  const ev = async (expr) => {
    const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true });
    if (r.result && r.result.exceptionDetails) return 'JSERR';
    return r.result && r.result.result ? r.result.result.value : 'UNDEF';
  };
  const out = {
    htmlLength: await ev(`document.documentElement.outerHTML.length`),
    privacyHint: await ev(`!!document.getElementById('privacyHint')`),
    workspaceEmpty: await ev(`!!document.getElementById('workspaceEmpty')`),
    ensureAccountModal: await ev(`typeof ensureAccountModal`),
    tailwindRuleCount: await ev(`document.styleSheets.length`),
    bgColor: await ev(`getComputedStyle(document.getElementById('appWindow')).backgroundColor`),
    fontSize17: await ev(`getComputedStyle(document.getElementById('headerTitle')).fontSize`),
    gridCards: await ev(`document.querySelectorAll('.vanta-device-card').length`),
    emptyHint: await ev(`document.getElementById('allDevicesGrid').innerText.slice(0,60)`),
  };
  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
