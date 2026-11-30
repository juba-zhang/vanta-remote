// 截设置页 + 量一下行高/标签宽度
const fs = require('node:fs');
const PORT = process.argv[2] || '9229';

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
    if (r.result?.exceptionDetails) throw new Error(JSON.stringify(r.result.exceptionDetails).slice(0, 300));
    return r.result?.result?.value;
  };
  await send('Runtime.enable');

  await ev(`showPage('settings'); return 1;`);
  await new Promise((r) => setTimeout(r, 900));

  const shot = await send('Page.captureScreenshot', { format: 'png' });
  fs.writeFileSync('out/settings-ui.png', Buffer.from(shot.result.data, 'base64'));

  const metrics = await ev(`
    const row = document.querySelector('#setGeneral .srow');
    const b = row.getBoundingClientRect();
    const tabs = [...document.querySelectorAll('#setTabs .tab')].map((t) => {
      const bb = t.getBoundingClientRect();
      return t.textContent + ':' + Math.round(bb.width) + 'x' + Math.round(bb.height);
    });
    const sw = row.querySelector('.switch');
    const swb = sw ? sw.getBoundingClientRect() : null;
    return {
      rowH: Math.round(b.height),
      rowW: Math.round(b.width),
      tabs,
      rows: document.querySelectorAll('#setGeneral .srow').length,
      switchSize: swb ? Math.round(swb.width) + 'x' + Math.round(swb.height) : null,
      icons: [...document.querySelectorAll('#setGeneral .sicon')].map((i) => Math.round(i.getBoundingClientRect().width)),
    };`);
  console.log(JSON.stringify(metrics, null, 2));

  // 顺手截 安全 和 网络 两个标签
  for (const tab of ['security', 'network']) {
    await ev(`document.querySelector('#setTabs [data-tab="${tab}"]').click(); return 1;`);
    await new Promise((r) => setTimeout(r, 600));
    const s = await send('Page.captureScreenshot', { format: 'png' });
    fs.writeFileSync(`out/settings-${tab}.png`, Buffer.from(s.result.data, 'base64'));
  }
  await ev(`document.querySelector('#setTabs [data-tab="general"]').click(); return 1;`);
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
