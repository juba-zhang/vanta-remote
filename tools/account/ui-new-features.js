// 检查新版 UI 的多会话标签、工具栏按钮、剪贴板与截图入口是否就位
const http = require('http');
const PORT = Number(process.argv[2] || 9250);

function get(path) {
  return new Promise((resolve, reject) => {
    http.get({ host: '127.0.0.1', port: PORT, path }, (res) => {
      let d = '';
      res.on('data', (c) => (d += c));
      res.on('end', () => resolve(d));
    }).on('error', reject);
  });
}

async function main() {
  const list = JSON.parse(await get('/json/list'));
  const page = list.find((t) => t.type === 'page');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  let id = 0;
  const pending = new Map();
  const send = (method, params) => new Promise((res) => {
    const mid = ++id;
    pending.set(mid, res);
    ws.send(JSON.stringify({ id: mid, method, params }));
  });
  ws.onmessage = (ev) => {
    const m = JSON.parse(ev.data);
    if (m.id && pending.has(m.id)) {
      pending.get(m.id)(m);
      pending.delete(m.id);
    }
  };
  await new Promise((r) => (ws.onopen = r));

  const expr = `(() => {
    const q = (s) => document.querySelector(s);
    const toolbarBtns = Array.from(document.querySelectorAll('.ws-toolbar button')).map((b) => b.textContent.trim());
    const tabs = q('#wsSessionTabs');
    const cs = tabs ? getComputedStyle(tabs) : null;
    const pills = document.querySelectorAll('.ws-tab-pill').length;
    const sideNav = Array.from(document.querySelectorAll('.nav-item')).map((n) => n.textContent.trim().replace(/\\s+/g, ' '));
    return {
      brand: (q('.brand-name') || {}).textContent || '',
      version: (q('.brand-sub') || {}).textContent || (q('.brand-meta') || {}).textContent || '',
      tabsExists: !!tabs,
      tabsDisplay: cs ? cs.display : null,
      tabPills: pills,
      toolbarLabels: toolbarBtns,
      navLabels: sideNav,
      hasClipboardApi: !!(navigator.clipboard && navigator.clipboard.readText),
      connectBtns: Array.from(document.querySelectorAll('[onclick*="switchPage"]')).length,
      wsEmpty: !!q('.workspace-empty'),
      settingsCards: document.querySelectorAll('#page-settings .vanta-card, #page-settings .settings-card').length
    };
  })()`;
  const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true });
  console.log(JSON.stringify(r.result.result.value, null, 2));
  ws.close();
}

main().catch((e) => {
  console.error('ERR', e.message);
  process.exit(1);
});
