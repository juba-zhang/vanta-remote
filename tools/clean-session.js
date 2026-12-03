#!/usr/bin/env node
/*
 * clean-session.js —— 从 DSH 会话文件生成「clean 版」对话记录。
 *
 * 只保留用户消息与助手可见回复，去掉思考链、工具调用与工具结果。
 *
 * 用法：
 *   node tools/clean-session.js --file <session.v4.jsonl.zstd> --out <clean.md>
 *   node tools/clean-session.js --session <会话ID> [--workspace D:\deepseek\Feiyu] --out <clean.md>
 */

'use strict';

const fs = require('fs');
const path = require('path');
const zlib = require('zlib');
const crypto = require('crypto');

function parseArgs(argv) {
  const out = {};
  for (let i = 2; i < argv.length; i++) {
    const a = argv[i];
    if (a === '--file') out.file = argv[++i];
    else if (a === '--out') out.out = argv[++i];
    else if (a === '--session') out.session = argv[++i];
    else if (a === '--workspace') out.workspace = argv[++i];
    else if (a === '--title') out.title = argv[++i];
    else if (a === '--help' || a === '-h') out.help = true;
  }
  return out;
}

function die(msg) {
  console.error('clean-session: ' + msg);
  process.exit(1);
}

function findSessionFile(args) {
  if (args.file) return path.resolve(args.file);
  if (!args.session) die('需要 --file 或 --session');

  const dsh = path.join(process.env.USERPROFILE || process.env.HOME, '.dsh');
  const pool = path.join(dsh, 'sessions');
  if (!fs.existsSync(pool)) die('找不到 ' + pool);

  for (const ws of fs.readdirSync(pool)) {
    const candidate = path.join(pool, ws, args.session, 'session.v4.jsonl.zstd');
    if (fs.existsSync(candidate)) return candidate;
  }
  die('找不到会话 ' + args.session);
}

// DSH 的会话文件是「多帧拼接」的 zstd：zstdDecompressSync 默认只解第一帧，
// 必须按帧头 28 B5 2F FD 切开逐帧解压，否则只能拿到开头的 session 元信息。
function decodeAllFrames(raw) {
  const MAGIC = Buffer.from([0x28, 0xb5, 0x2f, 0xfd]);
  const bounds = [];
  let i = 0;
  while ((i = raw.indexOf(MAGIC, i)) >= 0) {
    bounds.push(i);
    i += 4;
  }
  if (bounds.length === 0) return zlib.zstdDecompressSync(raw);

  const out = [];
  let k = 0;
  while (k < bounds.length) {
    let next = k + 1;
    let end = next < bounds.length ? bounds[next] : raw.length;
    let decoded = null;
    for (;;) {
      try {
        decoded = zlib.zstdDecompressSync(raw.subarray(bounds[k], end));
        break;
      } catch {
        // 帧头字节可能碰巧出现在数据里，往后并入下一帧再试
        if (next < bounds.length) {
          next++;
          end = next < bounds.length ? bounds[next] : raw.length;
          continue;
        }
        break;
      }
    }
    if (decoded) out.push(decoded);
    k = next;
  }
  return Buffer.concat(out);
}

function readEvents(file) {
  const raw = fs.readFileSync(file);
  const text = decodeAllFrames(raw).toString('utf8');
  const events = [];
  for (const line of text.split('\n')) {
    if (!line) continue;
    try {
      events.push(JSON.parse(line));
    } catch {
      /* 忽略坏行 */
    }
  }
  return { events, hash: crypto.createHash('sha256').update(raw).digest('hex').toUpperCase() };
}

// 从 content 数组里取可见文本（丢弃 reasoning / tool 调用）
function visibleText(content) {
  if (typeof content === 'string') return content.trim();
  if (!Array.isArray(content)) return '';
  const parts = [];
  for (const p of content) {
    if (!p || typeof p !== 'object') continue;
    if (p.type === 'text' && typeof p.text === 'string') parts.push(p.text);
  }
  return parts.join('\n\n').trim();
}

function build(events) {
  const turns = [];
  let current = null;

  for (const e of events) {
    if (!e || typeof e !== 'object') continue;
    if (e.type === 'turn/start') {
      current = { index: turns.length + 1, user: [], assistant: [] };
      turns.push(current);
      continue;
    }
    if (!current) continue;

    if (e.type === 'user/message') {
      const t = visibleText(e.data && e.data.content);
      if (t) current.user.push(t);
    } else if (e.type === 'assistant/message') {
      const msg = e.data && e.data.message;
      const t = visibleText(msg && msg.content);
      if (t) current.assistant.push(t);
    }
  }
  return turns;
}

function render(turns, meta) {
  const lines = [];
  lines.push('# ' + meta.title);
  lines.push('');
  lines.push('> 只保留用户消息与助手可见回复，去掉思考、工具调用和结果。');
  lines.push('');
  lines.push('- 会话 ID：`' + meta.sessionId + '`');
  lines.push('- 工作区：`' + meta.workspace + '`');
  lines.push('- 轮数：' + turns.length);
  lines.push('- 事件数：' + meta.eventCount);
  lines.push('- 生成时间：' + meta.generatedAt);
  lines.push('- 源文件 sha256：`' + meta.hash + '`');
  lines.push('');
  lines.push('---');

  for (const t of turns) {
    lines.push('');
    lines.push('## Turn ' + t.index);
    lines.push('');
    for (const u of t.user) {
      lines.push('**用户**：' + u);
      lines.push('');
    }
    for (const a of t.assistant) {
      lines.push('**助手**：' + a);
      lines.push('');
    }
  }
  return lines.join('\n').replace(/\n{3,}/g, '\n\n').replace(/\n*$/, '\n');
}

function now() {
  const d = new Date();
  const p = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`;
}

function main() {
  const args = parseArgs(process.argv);
  if (args.help) {
    console.log('node tools/clean-session.js --file <会话文件> --out <输出.md>');
    return;
  }
  if (!args.out) die('需要 --out');

  const file = findSessionFile(args);
  const { events, hash } = readEvents(file);
  const turns = build(events);
  const sessionId = path.basename(path.dirname(file));

  const md = render(turns, {
    title: args.title || 'VANTA 主会话 clean 版',
    sessionId,
    workspace: args.workspace || path.dirname(path.dirname(path.dirname(path.dirname(file)))),
    eventCount: events.length,
    generatedAt: now(),
    hash,
  });

  fs.mkdirSync(path.dirname(path.resolve(args.out)), { recursive: true });
  fs.writeFileSync(args.out, md, 'utf8');

  const bytes = Buffer.byteLength(md, 'utf8');
  console.log(`clean.md 已生成：${args.out}  ${bytes} B  ${turns.length} 轮  ${events.length} 事件`);
}

main();
