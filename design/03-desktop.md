# 03 · 桌面端（Tauri + React）设计规范与改造说明

> 目录：`pc-tauri/ui-src/` → 构建产物写入 `pc-tauri/ui/`（`vite.config.ts` 的 `outDir: '../ui'`、`emptyOutDir: true`）。
> 这条链路决定了：**只改源码 + 跑构建**就够，不需要单独发布流程。

---

## 1. 文件职责（改 UI 只动这些）

| 文件 | 角色 | 谁在用 |
| --- | --- | --- |
| `src/styles/tokens.css` | 语义令牌 + 兼容别名 + 辅助功能回退 | `main.tsx` 全局引入 |
| `src/index.css` | 全局基底：Tailwind 层、`.app-frame`、`.drag-region`、滚动条、焦点环、关键帧 | 全局 |
| `tailwind.config.js` | 把令牌映射成语义类名 | 构建期 |
| `src/components/ui.tsx` | **唯一**原子控件来源 | 所有页面 |
| `src/App.tsx` | 外壳：侧栏 + 窗口条 + 内容区 + 全局弹层 | 入口 |
| `src/pages/*.tsx` | 六个页面 | 路由状态 |
| `src/components/*.tsx` | 侧栏、窗口条、命令面板、两个弹层、Toast | 外壳 |

改页面的顺序永远是：**先看 `ui.tsx` 有没有现成控件 → 没有再考虑加到 `ui.tsx` → 最后才在页面里拼布局**。页面里出现自绘按钮/自绘开关，评审直接打回。

---

## 2. 外壳结构（已定稿，不要重排）

```
<div class="app-frame">                      ← 圆角 20 + 1px 描边，窗口底 bg-bgwin
  <Sidebar/>                                 ← 228px，bg-bgside，border-r border-sep
  <div class="flex min-w-0 flex-1 flex-col">
    <WindowChrome/>                          ← 36px，拖拽区，no-drag 按钮组
    <main class="min-h-0 flex-1 overflow-y-auto bg-bgwin px-6 py-5">
      {page}                                 ← 每页自己用 mx-auto max-w-[1120px] 收口
    </main>
  </div>
  <CommandPalette/> <ConnectModal/> <AcctModal/> <Toasts/>
</div>
```

要点：
- **滚动发生在 `<main>` 内部**，不在窗口层 —— 侧栏与标题栏固定，符合桌面直觉。
- 页面宽度上限 1120px：再宽的显示器也不拉满，避免行长超过 ~110 字符。
- 弹层挂在 `app-frame` 同级，避免被 `main` 的滚动容器裁掉。

---

## 3. 原子控件清单（`components/ui.tsx`）

| 控件 | 签名要点 | 用法约定 |
| --- | --- | --- |
| `PageHeader` | `{title, subtitle?, actions?}` | 每页**只有一个**，字号 `text-largetitle` |
| `Card` | `{padded?, className?}` | 内容面；同一个 Card 里不要再套 Card |
| `ListGroup` | `{title?, footer?, children, inset?}` | iOS 分组：自动分隔线，圆角 `md` |
| `ListRow` | `{icon?, title, subtitle?, trailing?, onClick?, danger?}` | 行高 40；整行可点 |
| `Divider` | `{}` | 0.5px `border-sep` |
| `SectionTitle` | `{title, hint?, right?}` | 旧页面兼容用；新页面优先 `ListGroup title` |
| `Button` | `variant: primary\|glass\|ghost\|danger\|plain`，`size: sm\|md\|lg\|icon` | `primary` 一屏 ≤1 个 |
| `Switch` | `{checked, onChange, label?}` | 可视 42×24，命中 58×40；带 `role="switch"` |
| `TextInput` | `{value, onChange, placeholder, mono?, error?}` | 错误行内展示，不弹 toast |
| `Segmented` | `{value, options, onChange}` | 2–4 段，滑块用 `.segmented-thumb` |
| `Stat` | `{label, value, unit?, tone?}` | 数字用 `tnum` 等宽数字 |
| `Badge` | `{tone: neutral\|accent\|ok\|warn\|danger}` | 状态标签 |
| `Dot` | `{tone, pulse?}` | 8px，配文字使用 |
| `Empty` | `{icon, title, hint, action?}` | 空态；必须给下一步动作 |
| `Modal` | `{open, onClose, title, subtitle?, width?}` | 遮罩 `--sys-scrim`，面板 `shadow-modal` |
| `Kbd` | `{}` | 快捷键提示 |

`cls()` 用于合并类名；不要引入 `clsx`（项目已有实现，保持零新依赖）。

---

## 4. 语义类名速查（Tailwind）

```
底色     bg-bgwin   bg-bgside   bg-content   bg-fill1   bg-fill2   bg-fill3
文字     text-label text-label2 text-label3 text-accentText text-ok text-warn text-danger
描边     border-sep border-sepstrong  聚焦 ring-accent
圆角     rounded-xs sm md lg xl 2xl
字号     text-largetitle title headline body callout footnote
间距     p-t1..p-t8（4..40）   阴影 shadow-card / shadow-pop / modal
动效     ease-standard / ease-out     duration-dur-fast / base / slow
```

旧类名（`bg-win / bg-card / text-ink / border-line / bg-brand`）仅作过渡兼容，**新代码禁止使用**（lint R4 会抓）。

---

## 5. 本次已完成的改动

| 改动 | 文件 | 效果 |
| --- | --- | --- |
| 新建语义令牌层 | `src/styles/tokens.css` | 深浅两套 24 个令牌 + 3 组辅助功能回退 |
| 重写全局基底 | `src/index.css` | 滚动条悬停才现、统一焦点环、移除装饰阴影 |
| 扩展 Tailwind 映射 | `tailwind.config.js` | 语义色/字号/圆角/间距/动效全部指向变量 |
| 重写原子控件 | `components/ui.tsx` | 保留旧签名（页面不必同时改）+ 新增 PageHeader/ListGroup/ListRow/Divider/Stat/Badge/TextInput |
| 参考实现 | `pages/Dashboard.tsx` | 12 列卡片堆叠 → 页头 + 身份卡三栏 + 分组列表；删除 `blur-[70px]` 光斑 |
| 入口 | `main.tsx` | 先 tokens.css 后 index.css |
| 收尾修正 | `App.tsx` / `ui.tsx` | 去掉最后一处 `bg-win` 与 `rgba()` 硬编码 |

构建验证（真实输出）：

```
../ui/index.html          0.38 kB
../ui/assets/index.css   33.08 kB │ gzip:  7.27 kB
../ui/assets/app.js     254.17 kB │ gzip: 77.42 kB
✓ built in 2.23s
```

---

## 6. 页面改造配方（给执行者）

对每个页面：

1. 读文件 → 抽出「store 字段 + 文案 + 交互」清单（这是不能丢的东西）。
2. 外层 `mx-auto w-full max-w-[1120px]`，顶部一个 `PageHeader`。
3. 主体分 2–4 个区块：一块 `Card` 或一个 `ListGroup`，一个区块只表达一件事。
4. 列表类信息一律 `ListGroup + ListRow + Divider`，不要每项一张卡。
5. 删除所有装饰：渐变、blur 光斑、彩色外发光、自绘阴影。
6. 补 `aria-label` / 键盘可达；必要时 `-m-1 p-1` 扩命中区。
7. 跑 `npx tsc --noEmit && npm run build` + `node design/tools/lint-tokens.mjs`。

每页的**具体结构建议**见 `05-prompts.md` 的 3.1–3.9 任务包。

---

## 7. 尚未处理（交接清单）

| 页面/组件 | lint 违规 | 状态 |
| --- | ---: | --- |
| `components/Sidebar.tsx` | 44 | 待做（任务包 3.1） |
| `pages/Settings.tsx` | 40 | 待做（3.8-E） |
| `components/ConnectModal.tsx` | 38 | 待做（3.9-1） |
| `pages/Assist.tsx` | 36 | 待做（3.8-B） |
| `pages/Files.tsx` | 35 | 待做（3.8-D） |
| `pages/Workspace.tsx` | 32 | 待做（3.8-C） |
| `pages/Devices.tsx` | 30 | 待做（3.8-A） |
| `components/WindowChrome.tsx` | 29 | 待做（3.2） |
| `components/AcctModal.tsx` | 22 | 待做（3.9-2） |
| `components/CommandPalette.tsx` | 20 | 待做（3.9-3） |
| `components/Toasts.tsx` | 10 | 待做（3.9-4） |
| `pages/Dashboard.tsx` | 0 | ✅ 参考实现 |

> 桌面端合计剩余 397 处中的 336 处（其余在 Flutter 侧）。全部清零后执行 `05-prompts.md` 的「提示词 5 · 收尾：删除兼容层」。
