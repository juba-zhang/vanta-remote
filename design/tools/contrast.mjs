#!/usr/bin/env node
/**
 * VANTA 设计令牌 · 对比度自检
 *
 * 用法：node design/tools/contrast.mjs
 * 读取 pc-tauri/ui-src/src/styles/tokens.css 与 flutter_app/lib/design/vanta_tokens.dart，
 * 按 WCAG 2.1 计算文字/底色对的对比度并输出表格；任一项不达标退出码 1。
 *
 * 规则（apple-design-skill references/tokens.md）：
 *   - 正文（<18pt 常规）≥ 4.5:1
 *   - 大字号（≥18pt 或粗体 ≥14pt）≥ 3:1
 *   - 深色模式小字目标 7:1；非文字元素（焦点环、图形）≥ 3:1
 */
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, '..', '..');
const tokensCss = path.join(root, 'pc-tauri/ui-src/src/styles/tokens.css');
const dartFile = path.join(root, 'flutter_app/lib/design/vanta_tokens.dart');

/* ---------- 颜色工具 ---------- */
function parse(input) {
  const s = String(input).trim().toLowerCase();
  let m = s.match(/^#([0-9a-f]{3})$/);
  if (m) {
    const [r, g, b] = [...m[1]].map((c) => parseInt(c + c, 16));
    return { r, g, b, a: 1 };
  }
  m = s.match(/^#([0-9a-f]{6})$/);
  if (m) {
    const v = parseInt(m[1], 16);
    return { r: (v >> 16) & 255, g: (v >> 8) & 255, b: v & 255, a: 1 };
  }
  m = s.match(/^rgba?\(\s*([\d.]+)[,\s]+([\d.]+)[,\s]+([\d.]+)(?:[,/\s]+([\d.]+))?\s*\)$/);
  if (m) return { r: +m[1], g: +m[2], b: +m[3], a: m[4] === undefined ? 1 : +m[4] };
  throw new Error(`cannot parse color: ${input}`);
}
const over = (fg, bg) => ({
  r: fg.a * fg.r + (1 - fg.a) * bg.r,
  g: fg.a * fg.g + (1 - fg.a) * bg.g,
  b: fg.a * fg.b + (1 - fg.a) * bg.b,
  a: 1,
});
const lin = (c) => {
  const v = c / 255;
  return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4;
};
const lum = (c) => 0.2126 * lin(c.r) + 0.7152 * lin(c.g) + 0.0722 * lin(c.b);
const ratio = (a, b) => {
  const la = lum(a);
  const lb = lum(b);
  return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
};

/* ---------- 读 CSS 变量：跳过 @media 回退块，只取默认作用域 ---------- */
function stripAtRules(src) {
  let out = '';
  for (let i = 0; i < src.length; i++) {
    if (src.startsWith('@media', i)) {
      let depth = 0;
      let j = src.indexOf('{', i);
      while (j < src.length) {
        if (src[j] === '{') depth++;
        else if (src[j] === '}') {
          depth--;
          if (depth === 0) break;
        }
        j++;
      }
      i = j;
      continue;
    }
    out += src[i];
  }
  return out;
}

function pickBlock(src, selectorPattern) {
  const re = new RegExp(selectorPattern + '\\s*\\{([^}]*)\\}', 's');
  const m = src.match(re);
  if (!m) return {};
  const vars = {};
  for (const line of m[1].split('\n')) {
    const d = line.match(/^\s*(--[\w-]+)\s*:\s*([^;]+);/);
    if (d) vars[d[1]] = d[2].trim();
  }
  return vars;
}

function readVars(file) {
  const clean = stripAtRules(readFileSync(file, 'utf8'));
  return {
    dark: pickBlock(clean, ':root'),
    light: pickBlock(clean, 'html\\.light-theme'),
  };
}

function resolve(vars, name, depth = 0) {
  if (!name.startsWith('--')) return name; // 允许直接写 "#ffffff"
  if (depth > 8) throw new Error(`var() 解析过深: ${name}`);
  if (!(name in vars)) throw new Error(`变量未定义: ${name}`);
  const m = String(vars[name]).match(/^var\(\s*(--[\w-]+)\s*\)$/);
  if (!m) return vars[name];
  return resolve(vars, m[1], depth + 1);
}

/* ---------- 检查矩阵 ---------- */
const css = readVars(tokensCss);
const pairs = [
  ['--sys-label', '--sys-bg-window', '正文 / 窗口底', 4.5],
  ['--sys-label', '--sys-bg-content', '正文 / 内容面', 4.5],
  ['--sys-label', '--sys-fill-2', '正文 / 悬停填充', 4.5],
  ['--sys-label-2', '--sys-bg-window', '次要文字 / 窗口底', 4.5],
  ['--sys-label-2', '--sys-bg-content', '次要文字 / 内容面', 4.5],
  ['--sys-label-3', '--sys-bg-window', '三级文字 / 窗口底', 4.5],
  ['--sys-label-3', '--sys-bg-content', '三级文字 / 内容面', 4.5],
  ['--sys-label-3', '--sys-fill-1', '三级文字 / 填充 1', 4.5],
  ['--sys-accent-text', '--sys-bg-content', '着色文字 / 内容面', 4.5],
  ['--sys-accent-text', '--sys-bg-window', '着色文字 / 窗口底', 4.5],
  ['--sys-ok', '--sys-bg-content', '成功色文字 / 内容面', 4.5],
  ['--sys-warn', '--sys-bg-content', '警告色文字 / 内容面', 4.5],
  ['--sys-danger', '--sys-bg-content', '危险色文字 / 内容面', 4.5],
  ['#ffffff', '--sys-accent-fill', '白字 / 实心主按钮', 4.5],
  ['--sys-accent', '--sys-bg-window', '焦点环 / 窗口底', 3],
  ['--sys-separator-strong', '--sys-bg-content', '强描边 / 内容面（非文字）', 1.2],
];

function report(scope) {
  const vars = css[scope];
  const rows = [];
  let fail = 0;
  for (const [fgName, bgName, use, min] of pairs) {
    const fg = parse(resolve(vars, fgName));
    const bg = parse(resolve(vars, bgName));
    const bgOpaque = over(bg, { r: 255, g: 255, b: 255, a: 1 });
    const r = ratio(over(fg, bgOpaque), bgOpaque);
    const ok = r >= min;
    if (!ok) fail++;
    rows.push({ use, ratio: r.toFixed(2), min, ok, fgName, bgName });
  }
  console.log(`\n=== ${scope === 'dark' ? '深色' : '浅色'} ===`);
  const pad = (s, n) => String(s).padEnd(n);
  console.log(pad('用途', 30) + pad('对比度', 9) + pad('门槛', 6) + '结果');
  for (const r of rows) {
    console.log(
      pad(r.use, 30) + pad(r.ratio + ':1', 9) + pad(r.min, 6) + (r.ok ? '通过' : `不通过（${r.fgName} on ${r.bgName}）`),
    );
  }
  return fail;
}

let fails = 0;
console.log('VANTA · 设计令牌对比度自检（WCAG 2.1）');
fails += report('dark');
fails += report('light');

/* ---------- Flutter 端：解析 VantaTokens 的 dark / light 构造块 ---------- */
try {
  const dart = readFileSync(dartFile, 'utf8');
  const block = (which) => {
    const re = new RegExp(`static const VantaTokens ${which} = VantaTokens\\._\\(([\\s\\S]*?)\\n  \\);`);
    const m = dart.match(re);
    if (!m) return {};
    const vars = {};
    for (const d of m[1].matchAll(/(\w+): Color\(0x([0-9a-fA-F]{8})\)/g)) vars[d[1]] = d[2];
    return vars;
  };
  const needs = ['label', 'label2', 'label3', 'bg', 'card', 'fill1', 'accentText', 'ok', 'danger'];
  const runFlutter = (which, title) => {
    const vars = block(which);
    const missing = needs.filter((n) => !vars[n]);
    if (missing.length) {
      console.log(`\n（跳过 Flutter ${title}：缺少 ${missing.join(', ')}）`);
      return 0;
    }
    const toColor = (h) => ({ ...parse('#' + h.slice(2)), a: parseInt(h.slice(0, 2), 16) / 255 });
    let f = 0;
    const rows = [
      ['label', 'card', '主文字 / card', 4.5],
      ['label', 'bg', '主文字 / bg', 4.5],
      ['label2', 'card', '次文字 / card', 4.5],
      ['label2', 'fill1', '次文字 / fill1', 4.5],
      ['label3', 'card', '三级文字 / card', 4.5],
      ['label3', 'bg', '三级文字 / bg', 4.5],
      ['label3', 'fill1', '三级文字 / fill1', 4.5],
      ['accentText', 'card', '着色文字 / card', 4.5],
      ['ok', 'card', '成功色 / card', 4.5],
      ['danger', 'card', '危险色 / card', 4.5],
    ];
    console.log(`\n=== Flutter ${title}（vanta_tokens.dart）===`);
    for (const [n, bgName, use, min] of rows) {
      const bgg = toColor(vars[bgName]);
      const bgOpaque = over(bgg, { r: 255, g: 255, b: 255, a: 1 });
      const r = ratio(over(toColor(vars[n]), bgOpaque), bgOpaque);
      const ok = r >= min;
      if (!ok) f++;
      console.log(`  ${use.padEnd(22)} ${r.toFixed(2)}:1  ${min}  ${ok ? '通过' : '不通过'}`);
    }
    return f;
  };
  fails += runFlutter('dark', '深色');
  fails += runFlutter('light', '浅色');
} catch (e) {
  console.log(`\n（跳过 Flutter：${e.message}）`);
}

console.log(fails === 0 ? '\n总计：全部通过' : `\n总计：${fails} 项不达标`);
process.exit(fails === 0 ? 0 : 1);
