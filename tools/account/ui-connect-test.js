// 连接流程实测：通过 CDP 驱动桌面端真实页面，点击「Redmi K20 Pro」并检查选路
// 用法: node tools/account/ui-connect-test.js [port] [deviceId] [verifyCode]

const port = Number(process.argv[2] || 9260);
const deviceId = process.argv[3] || '85f6fadb4e9967d5659c7c4a';
const verify = process.argv[4] || '453639';

function sleep(ms) {
  return new Promise((r) => setTimeout(r, ms));
}

async function main() {
  let targets = [];
  for (let i = 0; i < 40; i++) {
    try {
      const r = await fetch(`http://127.0.0.1:${port}/json/list`);
      targets = await r.json();
      if (targets.some((t) => t.type === 'page')) break;
    } catch (e) {}
    await sleep(500);
  }
  const page = targets.find((t) => t.type === 'page');
  if (!page) throw new Error('找不到页面调试目标');

  const ws = new WebSocket(page.webSocketDebuggerUrl);
  let seq = 0;
  const waits = new Map();
  const logs = [];
  ws.onmessage = (ev) => {
    const m = JSON.parse(ev.data);
    if (m.id && waits.has(m.id)) {
      waits.get(m.id)(m);
      waits.delete(m.id);
    } else if (m.method === 'Runtime.consoleAPICalled') {
      const txt = (m.params.args || []).map((a) => a.value ?? a.description ?? '').join(' ');
      logs.push(`[${m.params.type}] ${txt}`);
    } else if (m.method === 'Log.entryAdded') {
      logs.push(`[${m.params.entry.level}] ${m.params.entry.text}`);
    }
  };
  await new Promise((res, rej) => {
    ws.onopen = res;
    ws.onerror = () => rej(new Error('CDP 连接失败'));
  });
  const send = (method, params) =>
    new Promise((res) => {
      const id = ++seq;
      waits.set(id, res);
      ws.send(JSON.stringify({ id, method, params: params || {} }));
    });

  await send('Runtime.enable');
  await send('Log.enable');
  await sleep(800);

  const evalJs = async (expr) => {
    const r = await send('Runtime.evaluate', {
      expression: expr,
      awaitPromise: true,
      returnByValue: true,
    });
    if (r.result && r.result.exceptionDetails) {
      return { error: r.result.exceptionDetails.text };
    }
    return r.result && r.result.result ? r.result.result.value : null;
  };

  const before = await evalJs(`(async () => {
    try { await refreshDevices(); } catch (e) {}
    return JSON.stringify({
    brand: (document.querySelector('.brand-sub')||{}).textContent,
    acct: state.acct,
    relayHost: (state.settings||{}).relayHost,
    devices: (state.devices||[]).map(d => ({ id: d.id, name: d.name, lan: d.lanIps, port: d.lanPort }))
    });
  })()`);
  console.log('BEFORE ' + before);

  const started = Date.now();
  const res = await evalJs(`connectToDevice('Redmi K20 Pro','${deviceId}','${verify}').then(()=> 'ok').catch(e => 'throw:' + e)`);
  console.log('CALL ' + res + ' 用时 ' + (Date.now() - started) + 'ms');
  await sleep(9000);

  const after = await evalJs(`JSON.stringify({
    connected: state.connected,
    link: state.linkLabel,
    wsName: state.wsName,
    frameSeq: state.frameSeq || 0,
    canvas: (()=>{const c=document.getElementById('remoteDesktopCanvas'); return c? c.width+'x'+c.height : 'none';})(),
    tabs: Array.from(document.querySelectorAll('#wsSessionTabs .ws-tab-pill')).map(e=>e.textContent.trim())
  })`);
  console.log('AFTER ' + after);
  console.log('LOGS ' + JSON.stringify(logs.slice(-25)));
  ws.close();
}

main().catch((e) => {
  console.error('FAIL ' + e.message);
  process.exit(1);
});
