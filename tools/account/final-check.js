// 最终验收：连接 → 切到工作区 → 截画面（页面截图 + 画布 PNG）
const PORT = process.argv[2] || '9250';
const CODE = process.argv[3] || '';
const PIN = process.argv[4] || '';
const OUT = process.argv[5] || 'D:\\\\deepseek\\\\Feiyu\\\\out';
const fs = require('fs');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function main() {
  const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
  const page = list.find((t) => t.type === 'page');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((res, rej) => { ws.onopen = res; ws.onerror = () => rej(new Error('ws')); });
  let id = 0; const pend = new Map();
  ws.onmessage = (e) => { const m = JSON.parse(e.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); } };
  const send = (method, params = {}) => new Promise((r) => { const i = ++id; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
  await send('Runtime.enable');
  await send('Page.enable');
  const ev = async (expr) => {
    const r = await send('Runtime.evaluate', { expression: `(async () => { ${expr} })()`, awaitPromise: true, returnByValue: true });
    if (r.result && r.result.exceptionDetails) return 'JSERR ' + JSON.stringify(r.result.exceptionDetails).slice(0, 200);
    return r.result && r.result.result ? r.result.result.value : null;
  };
  const shot = async (name) => {
    const r = await send('Page.captureScreenshot', { format: 'png' });
    if (r.result && r.result.data) {
      const p = `${OUT}\\ui3-${name}.png`;
      fs.writeFileSync(p, Buffer.from(r.result.data, 'base64'));
      return p;
    }
    return 'fail';
  };
  const out = {};
  out.connect = await ev(`try { await window.__TAURI__.core.invoke('connect', { host: '192.168.1.1', port: 9000, pin: '${PIN}', relay: true, deviceCode: '${CODE}', tls: true }); return 'ok'; } catch (e) { return 'ERR ' + e; }`);
  await ev(`switchPage('workspace')`);
  await sleep(4000);
  out.canvas = await ev(`
    const c = document.getElementById('remoteDesktopCanvas');
    const ctx = c.getContext('2d');
    const d = ctx.getImageData(Math.floor(c.width/2), Math.floor(c.height/2), 1, 1).data;
    return { w: c.width, h: c.height, px: [d[0], d[1], d[2], d[3]] };`);
  out.workspaceShot = await shot('workspace-live');
  out.saved = await ev(`const c = document.getElementById('remoteDesktopCanvas'); return await window.__TAURI__.core.invoke('save_screenshot', { dataUrl: c.toDataURL('image/png') });`);
  out.net = await ev(`return await window.__TAURI__.core.invoke('net_stats')`);

  // 鼠标事件回传：在工作区画布中间点一下
  out.input = await ev(`
    const c = document.getElementById('remoteDesktopCanvas');
    const r = c.getBoundingClientRect();
    c.dispatchEvent(new MouseEvent('mousedown', { clientX: r.left + r.width/2, clientY: r.top + r.height/2, bubbles: true }));
    c.dispatchEvent(new MouseEvent('mouseup', { clientX: r.left + r.width/2, clientY: r.top + r.height/2, bubbles: true }));
    await window.__TAURI__.core.invoke('send_text', { text: 'a' }).catch(function(){});
    return 'sent';`);

  await ev(`switchPage('files')`);
  await sleep(2000);
  out.filesShot = await shot('files-live');
  out.remoteRows = await ev(`return document.getElementById('remoteFileList').children.length`);

  out.disconnect = await ev(`try { await window.__TAURI__.core.invoke('disconnect', { reason: '验收完成' }); return 'ok'; } catch (e) { return 'ERR ' + e; }`);
  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
