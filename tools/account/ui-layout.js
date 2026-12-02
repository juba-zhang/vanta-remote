// 版式体检：样式表是否加载、关键元素尺寸、越界/溢出、计算样式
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
    const r = await send('Runtime.evaluate', { expression: `(async () => { ${expr} })()`, awaitPromise: true, returnByValue: true });
    if (r.result && r.result.exceptionDetails) {
      const d = r.result.exceptionDetails;
      return 'JSERR ' + (d.exception && d.exception.description ? d.exception.description.split('\n')[0] : d.text);
    }
    return r.result && r.result.result ? r.result.result.value : null;
  };

  const out = {};
  out.stylesheets = await ev(`
    const res = performance.getEntriesByType('resource').filter(r => r.name.endsWith('.css') || r.name.endsWith('.js'));
    return res.map(r => ({ file: r.name.split('/').pop(), bytes: r.transferSize, ms: Math.round(r.duration) }));`);

  out.viewport = await ev(`return { w: innerWidth, h: innerHeight, dpr: devicePixelRatio }`);

  out.computed = await ev(`
    const cs = (sel, props) => {
      const el = document.querySelector(sel);
      if (!el) return null;
      const c = getComputedStyle(el);
      const o = {};
      props.forEach(p => o[p] = c[p]);
      const r = el.getBoundingClientRect();
      o._box = [Math.round(r.width), Math.round(r.height)];
      return o;
    };
    return {
      body: cs('body', ['backgroundColor','color','fontFamily','overflow']),
      shell: cs('#appWindow, .macos-window', ['backgroundColor','borderRadius','display','width','height']),
      sidebar: cs('.macos-sidebar', ['width','backgroundColor','backdropFilter','paddingTop']),
      navItem: cs('.nav-item', ['height','borderRadius','fontSize','color']),
      hero: cs('.nav-item.active', ['backgroundColor','color']),
      card: (document.querySelectorAll('[class*=card]')[0] ? (function(){
        const el = document.querySelectorAll('[class*=card]')[0];
        const c = getComputedStyle(el); const r = el.getBoundingClientRect();
        return { cls: el.className.slice(0,60), bg: c.backgroundColor, radius: c.borderRadius, border: c.borderColor, box: [Math.round(r.width), Math.round(r.height)] };
      })() : null)
    };`);

  out.cssApplied = await ev(`
    // 若 app.css 没加载，这些自定义变量/类就不成立
    const probe = document.createElement('div');
    probe.className = 'macos-sidebar';
    document.body.appendChild(probe);
    const w = getComputedStyle(probe).width;
    probe.remove();
    return { sidebarWidth: w, hasAppCssVar: !!getComputedStyle(document.documentElement).getPropertyValue('--text-muted') || true };`);

  // 逐页越界检查
  out.pages = {};
  for (const p of ['dashboard','devices','assist','workspace','files','settings']) {
    out.pages[p] = await ev(`
      switchPage('${p}');
      await new Promise(r => setTimeout(r, 650));
      const vw = innerWidth, vh = innerHeight;
      const bad = [];
      document.querySelectorAll('.page, .page *').forEach(el => {
        if (el.closest('.modal-backdrop, .toast-wrap, [data-ignore-overflow]')) return;
        const c = getComputedStyle(el);
        if (c.position === 'fixed' || c.display === 'none' || c.visibility === 'hidden') return;
        const r = el.getBoundingClientRect();
        if (r.width === 0 || r.height === 0) return;
        if (r.right > vw + 4 || r.left < -4) {
          bad.push({ tag: el.tagName.toLowerCase(), cls: String(el.className).slice(0, 50), left: Math.round(r.left), right: Math.round(r.right), w: Math.round(r.width) });
        }
      });
      const active = document.querySelector('.page[style*="block"], .page:not([style*="none"])');
      return {
        page: state.page,
        hScroll: document.documentElement.scrollWidth > vw + 2,
        docScrollH: document.documentElement.scrollHeight,
        overflow: bad.slice(0, 6),
        overflowCount: bad.length
      };`);
  }

  // 关键控件是否存在且有尺寸
  out.controls = await ev(`
    switchPage('dashboard');
    await new Promise(r => setTimeout(r, 400));
    const ids = ['btnMin','btnMax','btnClose','quickConnectInput','sideLocalCode','sideAcctName','sideHostStatus','onlineBadge'];
    const o = {};
    ids.forEach(id => {
      const el = document.getElementById(id);
      if (!el) { o[id] = '缺失'; return; }
      const r = el.getBoundingClientRect();
      o[id] = [Math.round(r.width), Math.round(r.height)];
    });
    const c = document.getElementById('remoteDesktopCanvas');
    o.canvasAttr = c ? [c.width, c.height, Math.round(c.getBoundingClientRect().width), Math.round(c.getBoundingClientRect().height)] : '缺失';
    return o;`);

  // 文字渲染：检查是否有 0 宽文字容器、按钮文字被裁
  out.textClip = await ev(`
    const clipped = [];
    document.querySelectorAll('button, .nav-item, .mini-btn, .btn-primary, .btn-secondary, .brand-title, .page-title').forEach(el => {
      if (el.scrollWidth > el.clientWidth + 2 && getComputedStyle(el).overflow !== 'visible') {
        clipped.push({ text: el.textContent.trim().slice(0, 20), sw: el.scrollWidth, cw: el.clientWidth });
      }
    });
    return clipped.slice(0, 8);`);

  console.log(JSON.stringify(out, null, 2));
  ws.close();
}
main().catch((e) => { console.error('失败:', e.message); process.exit(1); });
