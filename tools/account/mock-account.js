// 账号服务 mock：按统一接口返回 {code,msg,...}，给安卓端联调用
// 用法: node mock-account.js [port]
const http = require('node:http');
const crypto = require('node:crypto');
const PORT = Number(process.argv[2] || 8099);

const users = new Map([['zhangtf', '123456']]);
const tokens = new Map(); // token -> username
const devices = new Map(); // username -> Map(device_id -> {name, os, verify})
let uidSeq = 1;

function verifyFor(deviceId) {
  const h = crypto.createHash('md5').update(deviceId).digest('hex');
  return String(parseInt(h.slice(0, 8), 16) % 900000 + 100000);
}
function send(res, code, msg, extra) {
  const body = JSON.stringify({ code, msg, ...(extra || {}) });
  res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
  res.end(body);
}
function body(req) {
  return new Promise((resolve) => {
    let s = '';
    req.on('data', (c) => (s += c));
    req.on('end', () => {
      try { resolve(JSON.parse(s || '{}')); } catch { resolve({}); }
    });
  });
}
function auth(req) {
  const h = req.headers['authorization'] || '';
  const t = h.replace(/^Bearer\s+/i, '');
  return tokens.get(t) || '';
}
function q(url) {
  const i = url.indexOf('?');
  const out = {};
  if (i < 0) return out;
  for (const kv of url.slice(i + 1).split('&')) {
    const [k, v] = kv.split('=');
    out[decodeURIComponent(k)] = decodeURIComponent(v || '');
  }
  return out;
}

http.createServer(async (req, res) => {
  const url = req.url || '/';
  const path = url.split('?')[0];
  const method = req.method || 'GET';
  const data = method === 'POST' ? await body(req) : {};
  console.log(method, url);

  if (path === '/api/register' || path === '/api/login') {
    const u = String(data.username || '').trim();
    const p = String(data.password || '');
    if (!u || p.length < 6) return send(res, 1, '用户名或密码不合法');
    if (path === '/api/register') {
      if (users.has(u)) return send(res, 1, '用户名已存在');
      users.set(u, p);
    } else if (users.get(u) !== p) {
      return send(res, 1, '账号或密码错误');
    }
    const token = 'tok-' + crypto.createHash('sha1').update(u + Date.now()).digest('hex').slice(0, 24);
    tokens.set(token, u);
    return send(res, 0, 'ok', { token, uid: uidSeq++ });
  }

  const user = auth(req);
  if (path === '/api/device/report') {
    if (!user) return send(res, 401, '未登录');
    const id = String(data.device_id || '');
    if (!id) return send(res, 1, 'device_id 为空');
    if (!devices.has(user)) devices.set(user, new Map());
    const m = devices.get(user);
    const v = m.get(id) || { name: String(data.name || id), os: String(data.os || ''), verify: verifyFor(id) };
    v.name = String(data.name || v.name);
    v.os = String(data.os || v.os);
    m.set(id, v);
    return send(res, 0, 'ok', { verify_code: v.verify, heartbeat: 25 });
  }

  if (path === '/api/devices') {
    if (!user) return send(res, 401, '未登录');
    const m = devices.get(user) || new Map();
    const list = [...m.entries()].map(([id, v]) => ({
      device_id: id, name: v.name, os: v.os, verify_code: v.verify, online: true,
    }));
    return send(res, 0, 'ok', { devices: list });
  }

  if (path === '/api/device/lookup') {
    if (!user) return send(res, 401, '未登录');
    const { device_id, code } = q(url);
    const m = devices.get(user) || new Map();
    const v = m.get(device_id);
    if (!v) return send(res, 1, '设备不存在');
    if (code && code !== v.verify) return send(res, 1, '验证码错误');
    return send(res, 0, 'ok');
  }

  if (path === '/api/device/rename') {
    if (!user) return send(res, 401, '未登录');
    const m = devices.get(user) || new Map();
    const v = m.get(String(data.device_id || ''));
    if (!v) return send(res, 1, '设备不存在');
    v.name = String(data.name || v.name);
    return send(res, 0, 'ok');
  }

  if (path === '/api/device/delete') {
    if (!user) return send(res, 401, '未登录');
    const m = devices.get(user) || new Map();
    m.delete(String(data.device_id || ''));
    return send(res, 0, 'ok');
  }

  return send(res, 404, '未知接口');
}).listen(PORT, '127.0.0.1', () => {
  console.log('mock account server: http://127.0.0.1:' + PORT);
});
