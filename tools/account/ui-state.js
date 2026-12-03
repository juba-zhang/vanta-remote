// 读取桌面端当前状态（CDP），用于观察画面帧与连接情况
// 用法: node tools/account/ui-state.js [port]

const port = Number(process.argv[2] || 9260);

function sleep(ms) {
  return new Promise((r) => setTimeout(r, ms));
}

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
  console.log(
    await ev(`JSON.stringify({
      connected: state.connected,
      link: state.linkLabel,
      frameSeq: state.frameSeq,
      lastFrame: state.lastFrameMs,
      canvas: (()=>{const c=document.getElementById('remoteDesktopCanvas'); return c? c.width+'x'+c.height : 'none';})(),
      quality: document.getElementById('qualityLabel') ? document.getElementById('qualityLabel').textContent : ''
    })`)
  );
  await sleep(3000);
  console.log(
    await ev(`JSON.stringify({ frameSeq: state.frameSeq, canvas: (()=>{const c=document.getElementById('remoteDesktopCanvas'); return c? c.width+'x'+c.height : 'none';})() })`)
  );
  ws.close();
}

main().catch((e) => {
  console.error('FAIL ' + e.message);
  process.exit(1);
});
