// 采样桌面端画布像素，判断是否真的收到画面帧
// 用法: node tools/account/ui-canvas.js [port]

const port = Number(process.argv[2] || 9260);

async function main() {
  const list = await (await fetch(`http://127.0.0.1:${port}/json/list`)).json();
  const page = list.find((t) => t.type === 'page');
  if (!page) throw new Error('没有页面目标');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  let seq = 0;
  const waits = new Map();
  ws.onmessage = (ev) => {
    const m = JSON.parse(ev.data);
    if (m.id && waits.has(m.id)) {
      waits.get(m.id)(m);
      waits.delete(m.id);
    }
  };
  await new Promise((res, rej) => {
    ws.onopen = res;
    ws.onerror = () => rej(new Error('连接失败'));
  });
  const send = (method, params) =>
    new Promise((res) => {
      const id = ++seq;
      waits.set(id, res);
      ws.send(JSON.stringify({ id, method, params: params || {} }));
    });
  await send('Runtime.enable');
  const ev = async (expr) => {
    const r = await send('Runtime.evaluate', {
      expression: expr,
      awaitPromise: true,
      returnByValue: true,
    });
    if (r.result && r.result.exceptionDetails) return 'ERR ' + r.result.exceptionDetails.text;
    return r.result && r.result.result ? r.result.result.value : null;
  };
  const expr = `(() => {
    const c = document.getElementById('remoteDesktopCanvas');
    if (!c) return 'no canvas';
    const g = c.getContext('2d');
    const d = g.getImageData(0, 0, c.width, c.height).data;
    let sum = 0, nonBlack = 0, colors = new Set();
    for (let i = 0; i < d.length; i += 4 * 97) {
      const v = (d[i] + d[i+1] + d[i+2]) / 3;
      sum += v;
      if (v > 8) nonBlack++;
      colors.add((d[i] >> 4) + ',' + (d[i+1] >> 4) + ',' + (d[i+2] >> 4));
    }
    const n = Math.ceil(d.length / (4 * 97));
    return JSON.stringify({ w: c.width, h: c.height, avg: +(sum / n).toFixed(1), nonBlackPct: +(100 * nonBlack / n).toFixed(0), distinctColors: colors.size });
  })()`;
  console.log('SAMPLE1 ' + (await ev(expr)));
  await new Promise((r) => setTimeout(r, 2500));
  console.log('SAMPLE2 ' + (await ev(expr)));
  ws.close();
}

main().catch((e) => {
  console.error('FAIL ' + e.message);
  process.exit(1);
});
