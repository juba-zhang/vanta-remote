// 验证多会话标签样式与实际渲染，以及未连接时的剪贴板提示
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
    switchPage('workspace');
    const tabs = document.getElementById('wsSessionTabs');
    const before = tabs ? tabs.children.length : -1;
    // 直接调用前端自己的标签渲染，模拟两个会话
    if (typeof upsertSessionTab === 'function') {
      upsertSessionTab({ id: 'aaa', name: '测试机 A', deviceId: 'aaa' });
      upsertSessionTab({ id: 'bbb', name: '测试机 B', deviceId: 'bbb' });
      renderSessionTabs();
    }
    const pills = Array.from(document.querySelectorAll('.ws-tab-pill'));
    const first = pills[0];
    const cs = first ? getComputedStyle(first) : null;
    const info = pills.map((p) => ({
      text: p.textContent.trim().replace(/\\s+/g, ' '),
      radius: getComputedStyle(p).borderRadius,
      bg: getComputedStyle(p).backgroundColor,
      border: getComputedStyle(p).borderColor,
      active: p.classList.contains('active'),
    }));
    // 清掉测试标签
    if (typeof state !== 'undefined') { state.sessions = []; }
    renderSessionTabs();
    return {
      before,
      tabCount: pills.length,
      tabsDisplay: tabs ? getComputedStyle(tabs).display : null,
      pills: info,
      rounded: cs ? cs.borderRadius : null,
    };
  })()`;
  const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true });
  console.log(JSON.stringify(r.result.result.value, null, 2));

  const r2 = await send('Runtime.evaluate', {
    expression: `(() => { syncClipboardToRemote(); return document.getElementById('toastMessage') ? document.getElementById('toastMessage').textContent : '(no toast el)'; })()`,
    returnByValue: true,
    awaitPromise: false,
  });
  console.log('剪贴板未连接提示:', JSON.stringify(r2.result.result.value));
  ws.close();
}

main().catch((e) => {
  console.error('ERR', e.message);
  process.exit(1);
});
