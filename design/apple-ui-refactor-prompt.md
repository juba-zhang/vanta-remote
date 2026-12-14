# Apple Design 风格 UI 重构 · 提示词（可直接粘贴给任意 AI）

> 用途：把「飞鱼 Feiyu」远程协助软件的桌面端 / 移动端界面，按 Apple（macOS / iOS）设计语言重构。
> 方法论来源：https://github.com/dickwu/apple-design-skill
> 本文件是**自包含**的：下面已把该仓库里可落地的精确值全部摘录，别的 AI 无需再抓取仓库即可直接开工。
>
> **窗口外壳例外（已定）**：窗口控制键按**原生 Windows**做——右上角「最小化 / 最大化-还原 / 关闭」三键，关闭悬停变 `#c42b1c`；**标题靠左**，普通字重。**不要**做 macOS 红黄绿三色圆点，不要标题居中。除这条外，界面内容全部按 Apple 语义令牌。

---

## 一、角色与目标

你是资深 Apple 平台 UI 工程师，擅长把「安卓后台 / 石墨蓝」观感的界面重构成真正像 macOS / iOS 的界面。
目标不是「加一点圆角和磨砂」，而是**根因级对齐 Apple 的设计系统**：底色阶、文字语义色、字重、圆角、阴影策略全部按 Apple 语义令牌重写。

输出要求：
1. 直接改源码，交付可运行的界面（不要只给建议、不要给 TODO 空壳）。
2. 每个改动都有明确理由，理由必须能对应到下面的令牌或纪律。

---

## 二、核心心法（先读这个，再动手）

Apple 的「高级感」不来自装饰，而来自**克制与精确**。五条铁律：

1. **两阶底色**：Apple 深色只有两种底色——分组底 `#000000`（纯黑）与单元格 `#1c1c1e`。卡片靠「底色差值」浮起来，**不靠阴影、不靠描边、不靠内高光**。凡是把背景分成四级灰阶、每块卡片都加投影/描边的做法，就是「丑」的根源。
2. **暖白文字**：次要文字是 `rgba(235,235,245,.6)`（暖白），三级是 `rgba(235,235,245,.3)`。用冷灰（`#9aa`、`#8e8e93` 那种偏蓝的灰）会瞬间变成「安卓后台」观感。
3. **显示字重用 Regular**：大标题（Title 1 / 28px、Large Title / 22px）一律 `font-weight: 400`（Regular），**不要加粗**。只有 Headline 17px 这一档用 Semibold。苹果的大数字是不加粗的，加粗就显得笨重。
4. **圆角对齐 Apple**：按钮 14px、卡片 / 分组列表 22px、小件 8–10px。按钮不要做成 22px 胶囊。
5. **阴影克制**：分组底是平的，卡片投影归零；阴影只留给「真正悬浮」的弹层（popover / modal / 菜单）。

---

## 三、精确令牌值（直接照抄，不要改）

### 深色（默认主题）

```
/* 底色：只有两阶 */
bg-window   : #000000                       /* 窗口底 / 页面主底 */
bg-sidebar  : #1c1c1e                       /* 侧栏 */
bg-content  : #1c1c1e                       /* 单元格 / 卡片 / 分组列表 */

/* 填充（Apple 的 fill 灰，统一 rgba(120,120,128,x)） */
fill-1 : rgba(120, 120, 128, 0.36)          /* 输入框、凹陷块、次级按钮 */
fill-2 : rgba(120, 120, 128, 0.24)          /* 悬停、行内填充 */
fill-3 : rgba(120, 120, 128, 0.48)          /* 按下 / 选中 */

/* 分隔线 */
separator        : rgba(84, 84, 88, 0.6)
separator-strong : rgba(84, 84, 88, 0.78)

/* 文字（暖白，非冷灰） */
label   : #ffffff
label-2 : rgba(235, 235, 245, 0.6)
label-3 : rgba(235, 235, 245, 0.3)

/* 品牌蓝与状态色 */
accent       : #0a84ff    /* systemBlue */
accent-fill  : #0974df    /* 实心主按钮底，配白字 ≥4.5:1 */
accent-text  : #3f9eff    /* 深底上的着色文字，≥4.5:1 */
accent-soft  : rgba(10, 132, 255, 0.24)
ok    : #30d158  /* systemGreen */
warn  : #ff9f0a  /* systemOrange */
danger: #ff453a  /* systemRed */
ok-soft    : rgba(48, 209, 88, 0.16)
warn-soft  : rgba(255, 159, 10, 0.16)
danger-soft: rgba(255, 69, 58, 0.16)

/* 开关 */
switch-off  : #39393d
switch-knob : #ffffff

/* 材质（只用于功能层：侧栏 / 标题栏 / 浮层；内容层一律实色） */
mat-sidebar  : rgba(28, 28, 30, 0.72)
mat-bar      : rgba(28, 28, 30, 0.78)
mat-popover  : rgba(44, 44, 46, 0.9)
mat-blur     : saturate(180%) blur(24px)

/* 阴影（卡片无阴影） */
shadow-card  : none
shadow-pop   : 0 16px 40px -8px rgba(0, 0, 0, 0.55)
shadow-modal : 0 32px 80px -16px rgba(0, 0, 0, 0.6)
focus-ring   : 0 0 0 3px rgba(10, 132, 255, 0.5)
```

### 浅色（`html.light-theme`）

```
bg-window  : #f2f2f7    /* systemGroupedBackground */
bg-sidebar : #f2f2f7
bg-content : #ffffff    /* 白格 */
fill-1 : rgba(120, 120, 128, 0.2)
fill-2 : rgba(120, 120, 128, 0.12)
fill-3 : rgba(120, 120, 128, 0.28)
separator        : rgba(60, 60, 67, 0.29)
separator-strong : rgba(60, 60, 67, 0.45)
label   : #000000
label-2 : rgba(60, 60, 67, 0.73)   /* 已从 60% 提到 73% 以过 4.5:1 */
label-3 : rgba(60, 60, 67, 0.3)
accent       : #007aff
accent-fill  : #0071ec   /* 配白字 ≥4.5:1；#007aff 只有 4.02:1 不可作按钮底 */
accent-text  : #0062ce
accent-soft  : rgba(0, 122, 255, 0.16)
ok    : #34c759
warn  : #ff9500
danger: #ff3b30
switch-off  : #e9e9eb
switch-knob : #ffffff
mat-sidebar : rgba(242, 242, 247, 0.72)
mat-bar     : rgba(242, 242, 247, 0.78)
mat-popover : rgba(255, 255, 255, 0.9)
shadow-pop   : 0 16px 40px -8px rgba(0, 0, 0, 0.18)
shadow-modal : 0 32px 80px -16px rgba(0, 0, 0, 0.24)
```

### 字号 / 字重 / 行高（macOS 阶梯）

| 档位 | px / 行高 | 字重 | 用途 |
|---|---|---|---|
| Title 1 (windowtitle) | 28 / 34 | **Regular 400** | 页面大标题 |
| Title 2 (largetitle) | 22 / 28 | **Regular 400** | 大数字 / 卡片主值 |
| Headline (title) | 17 / 22 | **Semibold 600** | 区块标题 |
| Subhead (headline) | 15 / 20 | Regular 400 | 列表标题 |
| Body | 13 / 18 | Regular 400 | 正文 |
| Caption 1 (callout) | 12 / 17 | Regular 400 | 辅助文字 |
| Caption 2 (footnote) | 11 / 15 | Regular 400 | 时间戳 / 角标 |

### 圆角 / 间距 / 控件高度

```
圆角：xs 8 · sm 10 · md 14（按钮/输入框）· lg 14（大按钮）· xl 22（卡片/分组列表）· 2xl 22（弹层）
间距：4 的倍数（4 / 8 / 12 / 16 / 20 / 24 / 32 / 40 / 48）
控件高度：sm 28 · md 32 · lg 40（命中区 macOS ≥ 28）
行高：row 44 · row-sm 36 · row-lg 56
动效：fast 120ms · base 200ms · slow 320ms；ease-standard cubic-bezier(0.32,0.72,0,1)
```

---

## 四、组件纪律（改哪些文件、怎么改）

本项目桌面端是 **Tauri + Vite + React + Tailwind**，界面层在 `pc-tauri/ui-src/`：

- `src/styles/tokens.css` —— **令牌单一事实来源**（已按上面重写，别的 AI 先读它）
- `tailwind.config.js` —— 把令牌挂到 Tailwind（`bg-content` / `text-label` / `rounded-xl` / `shadow-card` 等）
- `src/components/ui.tsx` —— 基础组件（Button / Card / ListGroup / ListRow / Switch 等）
- `src/pages/*` —— 各页面（总览 / 设备 / 远程桌面 / 文件 / 设置 / 远程协助）
- `src/components/WindowChrome.tsx` / `Sidebar.tsx` —— 标题栏 / 侧栏

规则：
1. **内容层用实色**（`bg-content`），**只有侧栏 / 标题栏 / 浮层**用材质（`mat-*` + `mat-blur`）。不要整页磨砂。
2. **卡片/列表无阴影无描边**（`shadow-card: none`），用底色差值区分。
3. **分组列表**：白色/深色单元格 + `separator` 细分隔线，列表用 `ListGroup`/`ListRow`（52px 行高），不要用表格或大卡片网格。
4. **主按钮**：`accent-fill` 底 + 白字，圆角 14px；**次级按钮**：`fill-1` 底 + `label` 字。
5. **大数字不加粗**（Regular），标题 28px Regular 左上对齐。

### 窗口标题栏（Windows 原生，已定稿）

- 标题栏高 52px，背景 `bg-matBar` + `backdrop-blur-mat`，底部 1px `border-sep`。
- 左侧：当前页标题（`text-body`，`text-label2`，普通字重），可拖动窗口。
- 右上角贴边：`WindowsControls` —— 最小化 `—`、最大化 `□` / 还原 `❐`、关闭 `✕`，每个 **46px 宽 × 满标题栏高**，无圆角；悬停灰底，关闭悬停 `#c42b1c` 红底白叉。
- 右侧操作区（搜索 / 发起连接 / 主题 / 账号）在窗口键左侧，留出约 146px 让位。
- 不要出现 `TrafficLights`、红黄绿圆点、`bg-trafficClose` 之类的 macOS 元素。

---

## 五、自检清单（交付前必须逐项过）

- [ ] 背景只有两阶：窗口 `#000000`，单元格 `#1c1c1e`；没有第三、第四阶灰。
- [ ] 次要文字是暖白 `rgba(235,235,245,.6)`，不是冷灰。
- [ ] 页面大标题 28px **Regular**（未加粗）。
- [ ] 卡片 / 分组列表圆角 22px，按钮圆角 14px。
- [ ] 卡片没有投影、没有描边、没有内高光（`box-shadow: none`）。
- [ ] 材质只出现在侧栏 / 标题栏 / 弹层，内容层是实色。
- [ ] 行高 44–56px，文字无 <11px 的小字。
- [ ] 三处辅助功能回退都在：`prefers-reduced-motion`、`prefers-reduced-transparency`、`prefers-contrast`。
- [ ] 浅色主题（`html.light-theme`）用浅色令牌，对比度 ≥4.5:1。

---

## 六、给「别的 AI」的一行开工指令

把上面整份贴给它，再加一句：

> 按这份 Apple 设计规范，重构 `pc-tauri/ui-src/` 下的界面：先读 `src/styles/tokens.css` 作为唯一令牌来源，再改 `tailwind.config.js`、`src/components/ui.tsx` 和 `src/pages/*`。目标是把「石墨蓝 / 安卓后台」观感彻底改成 Apple 语义令牌；**窗口标题栏按 Windows 原生**（标题靠左、右上角最小化/最大化/关闭三键，不要 macOS 三色圆点）。交付后跑 `npx tsc --noEmit` 和 `npm run build` 确认 0 报错。
