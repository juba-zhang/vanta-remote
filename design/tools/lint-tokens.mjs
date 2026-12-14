#!/usr/bin/env node
/**
 * VANTA · 设计系统纪律检查（零依赖）
 *
 * 目的：把「不许在组件里写死颜色 / 半档字号 / 随意圆角」变成可执行的门禁，
 * 而不是靠人眼审。改造任何页面之前先跑一遍，改造完再跑一遍，违规数必须为 0。
 *
 * 规则：
 *   R1 硬编码颜色：组件源码里出现 #rrggbb / rgba(0,0,0,…) 等字面量
 *      （令牌文件 design/vanta_tokens.dart、styles/tokens.css、tailwind.config.js 除外）
 *   R2 半档字号：13.5 / 12.5 / 11.5 / 14.5 / 15.5 这类非整数步进
 *   R3 随意圆角：rounded-[Npx] / BorderRadius.circular(N) 中 N 不在 {6,8,10,12,14,16,20,22,999} 内
 *   R4 已废弃类名：旧颜色工具类 text-ink / bg-card / border-line …（语义令牌已改名）
 *
 * 用法：node design/tools/lint-tokens.mjs [--verbose]
 * 退出码：0 无违规；1 有违规（可直接塞进 CI 或交给 AI 当验收命令）
 */

import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join, relative, extname, dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

/* 仓库根锚在本文件位置（design/tools/ → 上两级），与调用时的 cwd 无关。
   否则从 pc-tauri/ui-src 里跑会扫到 0 个文件并假报「全部通过」。 */
const root = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..');
const verbose = process.argv.includes('--verbose');

const ALLOW_FILES = new Set([
  'pc-tauri/ui-src/src/styles/tokens.css',
  'pc-tauri/ui-src/tailwind.config.js',
  'flutter_app/lib/design/vanta_tokens.dart',
  'design/tools/lint-tokens.mjs',
]);

const SCAN = [
  { dir: 'pc-tauri/ui-src/src', ext: ['.tsx', '.ts', '.css'] },
  { dir: 'flutter_app/lib', ext: ['.dart'] },
];

const RADIUS_OK = new Set([0, 2, 4, 6, 8, 10, 12, 14, 16, 20, 22, 999]);
const HALF_STEPS = ['11.5', '12.5', '13.5', '14.5', '15.5', '16.5', '10.5'];

const rules = {
  R1: { name: '硬编码颜色', re: /#[0-9a-fA-F]{3,8}\b|rgba?\(\s*\d+\s*,\s*\d+\s*,\s*\d+/g },
  R2: { name: '半档字号', re: new RegExp(`(?:fontSize:\\s*|text-\\[)(${HALF_STEPS.join('|')})`, 'g') },
  R3: { name: '随意圆角', re: /(?:rounded-\[(\d+)px\]|BorderRadius\.circular\((\d+)\))/g },
  R4: {
    name: '废弃类名',
    re: /\b(?:text-ink|text-ink2|text-ink3|bg-card|bg-raised|border-line|bg-brand|bg-win|bg-side)\b/g,
  },
};

function walk(dir, exts, out = []) {
  let entries;
  try {
    entries = readdirSync(dir, { withFileTypes: true });
  } catch {
    return out;
  }
  for (const e of entries) {
    if (e.name === 'node_modules' || e.name === 'build' || e.name.startsWith('.')) continue;
    const full = join(dir, e.name);
    if (e.isDirectory()) walk(full, exts, out);
    else if (exts.includes(extname(e.name))) out.push(full);
  }
  return out;
}

const findings = [];
let scanned = 0;
for (const { dir, ext } of SCAN) {
  for (const file of walk(join(root, dir), ext)) {
    scanned += 1;
    const rel = relative(root, file).replace(/\\/g, '/');
    if (ALLOW_FILES.has(rel)) continue;
    const lines = readFileSync(file, 'utf8').split('\n');
    lines.forEach((line, i) => {
      if (/^\s*(\/\/|\/\/\/|\*|\/\*)/.test(line)) return; // 注释不算
      for (const [id, rule] of Object.entries(rules)) {
        rule.re.lastIndex = 0;
        let m;
        while ((m = rule.re.exec(line)) !== null) {
          if (id === 'R3') {
            const n = Number(m[1] ?? m[2]);
            if (RADIUS_OK.has(n)) continue;
          }
          findings.push({ id, rule: rule.name, rel, line: i + 1, text: m[0].trim() });
        }
      }
    });
  }
}

const byRule = {};
const byFile = {};
for (const f of findings) {
  byRule[f.id] = (byRule[f.id] ?? 0) + 1;
  byFile[f.rel] = (byFile[f.rel] ?? 0) + 1;
}

console.log('VANTA · 设计系统纪律检查\n');
if (scanned === 0) {
  console.error(`❌ 一个文件都没扫到，路径锚点失效。期望在 ${root} 下找到 ${SCAN.map((s) => s.dir).join(' / ')}`);
  process.exit(2);
}
console.log(`扫描 ${scanned} 个文件（根：${root}）\n`);
if (findings.length === 0) {
  console.log('✅ 全部通过：组件源码里没有硬编码颜色 / 半档字号 / 越界圆角 / 废弃类名。');
  process.exit(0);
}

console.log('按规则统计：');
for (const [id, rule] of Object.entries(rules)) {
  const n = byRule[id] ?? 0;
  if (n > 0) console.log(`  ${id} ${rule.name.padEnd(8)} ${String(n).padStart(4)} 处`);
}
console.log('\n按文件统计（前 20）：');
for (const [f, n] of Object.entries(byFile).sort((a, b) => b[1] - a[1]).slice(0, 20)) {
  console.log(`  ${String(n).padStart(4)}  ${f}`);
}

if (verbose) {
  console.log('\n明细：');
  for (const f of findings) console.log(`  ${f.rel}:${f.line}  [${f.id}] ${f.text}`);
} else {
  console.log('\n（加 --verbose 看逐行明细）');
}

console.log(`\n总计 ${findings.length} 处待清理。改造目标：降为 0。`);
process.exit(1);
