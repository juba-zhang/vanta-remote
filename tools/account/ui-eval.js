// 在桌面端页面里执行任意表达式（调试用）
// 用法: node tools/account/ui-eval.js "表达式" [port]

const code = process.argv[2];
const port = Number(process.argv[3] || 9260);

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
  const r = await send('Runtime.evaluate', {
    expression: code,
    awaitPromise: true,
    returnByValue: true,
  });
  if (r.result && r.result.exceptionDetails) {
    console.log('EXCEPTION ' + JSON.stringify(r.result.exceptionDetails).slice(0, 500));
  } else {
    const v = r.result && r.result.result ? r.result.result.value : null;
    console.log(typeof v === 'string' ? v : JSON.stringify(v));
  }
  ws.close();
}

main().catch((e) => {
  console.error('FAIL ' + e.message);
  process.exit(1);
});
