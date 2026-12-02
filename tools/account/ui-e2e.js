// 端到端测试：登录 → 设备列表 → 连接中继 → 帧/RTT → 文件 → 隐私
const PORT = process.argv[2] || '9250';
const USER = process.argv[3] || 'zhangtf';
const PASS = process.argv[4] || '123456';
const RELAY_HOST = process.argv[5] || '192.168.1.1';
const RELAY_PORT = Number(process.argv[6] || 9000);
const DEVICE_CODE = process.argv[7] || '';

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
  const ev = async (expr) => {
    const r = await send('Runtime.evaluate', { expression: `(async () => { ${expr} })()`, awaitPromise: true, returnByValue: true });
    if (r.result && r.result.exceptionDetails) return 'JSERR ' + JSON.stringify(r.result.exceptionDetails).slice(0, 300);
    return r.result && r.result.result ? r.result.result.value : null;
  };
  const out = {};

  out.login = await ev(`try { const r = await window.__TAURI__.core.invoke('api_login', { username: '${USER}', password: '${PASS}' }); return { ok: true, user: r.username, uid: r.uid }; } catch (e) { return 'ERR ' + e; }`);
  await ev(`return await refreshAccount()`);
  await sleep(500);
  out.devices = await ev(`return window.__state ? 1 : document.querySelectorAll('#allDevicesGrid [data-dev]').length`);
  out.deviceNames = await ev(`return [...document.querySelectorAll('#allDevicesGrid .text-\\[13\\.5px\\]')].map(e=>e.textContent)`);
  await sleep(3000);
  out.pings = await ev(`return JSON.stringify(state.pings)`);
  out.metricRtt = await ev(`return document.getElementById('metricRtt').textContent`);

  if (DEVICE_CODE) {
    out.connect = await ev(`try { await window.__TAURI__.core.invoke('connect', { host: '${RELAY_HOST}', port: ${RELAY_PORT}, pin: '', relay: true, deviceCode: '${DEVICE_CODE}', tls: true }); return 'ok'; } catch (e) { return 'ERR ' + e; }`);
    await sleep(4000);
    out.connected = await ev(`return await window.__TAURI__.core.invoke('is_connected')`);
    const s0 = await ev(`return await window.__TAURI__.core.invoke('frame_seq')`);
    await sleep(3000);
    const s1 = await ev(`return await window.__TAURI__.core.invoke('frame_seq')`);
    out.frames = s1 - s0;
    out.dims = await ev(`return await window.__TAURI__.core.invoke('frame_dims')`);
    await sleep(1200);
    out.net = await ev(`return await window.__TAURI__.core.invoke('net_stats')`);
    out.canvasDrawn = await ev(`const c = document.getElementById('remoteDesktopCanvas'); return c.toDataURL('image/png').length`);
    out.fileList = await ev(`try { await window.__TAURI__.core.invoke('file_list', { path: '/sdcard' }); return 'requested'; } catch (e) { return 'ERR ' + e; }`);
    await sleep(2500);
    out.remoteRows = await ev(`return document.getElementById('remoteFileList').children.length`);
    out.localList = await ev(`try { const r = await window.__TAURI__.core.invoke('local_list', { dir: '' }); return { path: r.path, n: r.rows.length, err: r.error || '' }; } catch (e) { return 'ERR ' + e; }`);
    out.transfer = await ev(`return await window.__TAURI__.core.invoke('transfer_status')`);
    out.privacyOn = await ev(`try { return await window.__TAURI__.core.invoke('privacy_set', { on: true }); } catch (e) { return 'ERR ' + e; }`);
    await sleep(800);
    out.privacyOff = await ev(`try { return await window.__TAURI__.core.invoke('privacy_set', { on: false }); } catch (e) { return 'ERR ' + e; }`);
    out.screenshot = await ev(`try { const c=document.getElementById('remoteDesktopCanvas'); const p = await window.__TAURI__.core.invoke('save_screenshot', { dataUrl: c.toDataURL('image/png') }); return p; } catch (e) { return 'ERR ' + e; }`);
  }

  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
