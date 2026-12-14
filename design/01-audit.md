# 01 · 界面评审（重构前基线）

> 评审对象：VANTA 2.5.0（git `465943d`）
> 方法：按 Apple HIG 的五个视角逐层看，每条结论必须能落到「文件:行 + 可测量值」。
> 行号均为**重构前**版本（重构后 `flutter_app/lib/main.dart` 已缩减约 570 行，页面主体迁到 `flutter_app/lib/dashboard_screen.dart`）。

---

## 视角 1 · 层级：一屏里有几个"第一"?

**结论：没有第一。所有东西都在抢注意力。**

证据：

- 控制中心顶部同时存在 36×36 渐变品牌块 + 17px 标题 + 11px 副标题 + 次级说明（重构前 `main.dart:641-672`）。品牌块是渐变（`LinearGradient(0xFF397EFF→0xFF0055D4)`），比页面里任何操作元素都亮。
- 主卡片标题 15.5px、卡片内按钮文案 14.5px、分段控件 12.5px、元信息 11.5px（`main.dart:810/922/617/768`）。**15.5 / 14.5 / 12.5 / 11.5 四档挤在 4px 区间内**，人眼分辨不出层级，只能靠字重硬撑。
- 桌面端同一屏出现 10.5 / 11 / 11.5 / 12 / 12.5 / 13 / 13.5 / 14 / 15 / 17 / 19 / 22 / 26 共 13 档字号（`pages/Dashboard.tsx:1-324`），其中 10.5 与 11 相差 0.5px —— 这种差值不构成设计信号，只构成维护噪音。

**改法**：字号收敛为 6 档（桌面 11/12/13/15/17/22，移动 12/13/15/17/20/22/34），页面只允许一个 22pt+ 标题；品牌块由渐变改实色并缩小到 32×32；强调色全屏出现 ≤2 次。

---

## 视角 2 · 颜色：令牌存在，但没有被使用

**结论：不是没有色板，是色板之外还有 399 处自由取值。**

`node design/tools/lint-tokens.mjs` 重构前统计：

| 规则 | 违规 | 典型 |
| --- | ---: | --- |
| R1 硬编码颜色 | 16 | `#397EFF`、`rgba(0,0,0,0.35)` |
| R2 半档字号 | 100 | `13.5`、`12.5` |
| R3 随意圆角 | 11 | `circular(11/13/16/18/20)` |
| R4 废弃类名 | 272 | `bg-card`、`text-ink3`、`border-line` |

分布（前 8）：

```
 44  pc-tauri/ui-src/src/components/Sidebar.tsx
 40  pc-tauri/ui-src/src/pages/Settings.tsx
 38  pc-tauri/ui-src/src/components/ConnectModal.tsx
 36  pc-tauri/ui-src/src/pages/Assist.tsx
 35  pc-tauri/ui-src/src/pages/Files.tsx
 32  pc-tauri/ui-src/src/pages/Workspace.tsx
 30  pc-tauri/ui-src/src/pages/Devices.tsx
 29  pc-tauri/ui-src/src/components/WindowChrome.tsx
```

另一个可测缺陷：对比度。
- 浅色模式三级文字 `#6c7380` 在窗口底 `#f2f2f7` 上只有 **4.28:1**（低于 4.5），而它正是 11–11.5px 元信息用的颜色。
- 浅色成功色 `#1e8e3e` 在白底仅 **4.21:1**。
- 深色"被控运行中"状态文字直接用了 `p.success`（`#34C759`）配 12px，在白字与绿字之间摇摆。

**改法**：语义令牌 + 兼容别名过渡（详见 `02-tokens.md`），两个不达标色值改为 `#666d7a`（4.67:1）与 `#17803a`（5.02:1），并把全部对比度固化成 `contrast.mjs` 的 52 项断言。

---

## 视角 3 · 间距与密度：卡片套卡片

**结论：用"卡片"表达层级，导致同一信息被画了 3 层边框。**

证据（移动端控制中心）：

```
卡片（radius 20 + border）
└─ 内层块（radius 14 + border）        识别码输入框      main.dart:835-866
   └─ 又一层（radius 14 + border）     验证码输入框      main.dart:870-900
└─ 又一层（radius 14，无边框）         识别码栏 / 验证码栏 main.dart:986-1020 / 1022-1073
```

- 圆角同时存在 10 / 11 / 14 / 16 / 20 五种（`main.dart:650/749/780/739/799`）。
- 移动端页面水平边距 16，但卡片内 padding 18，内层块再 14 —— 实际内容距屏幕边缘 48px，在 390pt 宽的机器上浪费 12% 水平空间。
- 桌面端 Dashboard 用 12 列栅格同时塞 6 个卡片（`pages/Dashboard.tsx`），其中"本机身份卡"里再套 3 张小卡，小卡再套图标块。

**改法**：改为 iOS grouped list —— 一屏只有「窗口底 + 分组内容面」两级，分组内靠 0.5px 分隔线切分；分组容器圆角固定 14，内部元素圆角固定 10 或 0；页面边距 16，分组内 padding 16。

---

## 视角 4 · 一致性：同一个东西有三种画法

| 元素 | 现状 | 位置 |
| --- | --- | --- |
| 开关 | `CupertinoSwitch(activeColor)` 两处 + 桌面自绘 `Switch` | `main.dart:974`、`host_screen.dart`、`components/ui.tsx:333-346` |
| 分段控件 | `CupertinoSlidingSegmentedControl`（移动）+ 自绘 `Segmented`（桌面） | `main.dart:1098`、`ui.tsx` |
| 图标按钮 | `IconButton` / `TextButton.icon` / `GestureDetector+Icon` / `CupertinoButton` 四种并存 | `main.dart:855/1049/1014/816` |
| 状态点 | 8px 圆点（桌面 `Dot`）vs 彩色文字（移动 `success` 色文字） | `ui.tsx` / `main.dart:968` |
| 行高 | 桌面侧栏 34、桌面列表 40、移动列表 52、移动设置行 48 | 多处 |

**改法**：每类元素只保留一个实现，收进原子控件文件（桌面 `components/ui.tsx`，移动 `design/vanta_ui.dart`）。新增控件必须先改这两处，不允许页面内自绘。

---

## 视角 5 · 交互与无障碍

**结论：能点，但点不准、看不见、说不清。**

- 命中区：桌面 `Button size=sm` 高 28、`icon` 32×32；自绘 `Switch` 视觉 42×24 而命中区只有 42×24（`ui.tsx:333-346`）。移动端 `GestureDetector` 包 12px 文字的"收起验证码""全部设备 →"（`main.dart:816-828 / 723-729`），实测命中高度约 17px，远低于 44。
- 焦点环：桌面全局 `:focus-visible` 用 `--accent`，但自绘 `Switch`/`Segmented` 是 `<span>`+`onClick`，键盘无法到达。
- 动效：`vanta_liquid_dock.dart` 弹簧参数与页面 `AnimatedContainer` 时长混用 180/220/260/300ms，无统一曲线；`prefers-reduced-motion` 只有 CSS 侧接了一半。
- 语义：`Switch` 没有 `role="switch"`；图标按钮多数无 `aria-label`；移动端 `IconButton` 有 `tooltip` 但 `GestureDetector` 没有。
- 状态表达：连接状态同时用「彩色文字 + 圆点 + 开关」三套语言，且颜色含义不一致（绿=运行中，但绿也用于"成功"toast）。

**改法**：
1. 所有可点元素外包一层 ≥44pt（移动）/ 28px（桌面）的命中区；整行可点优于小图标可点。
2. 自绘控件补 `role` / `tabIndex` / `aria-label`；移动端用 `Semantics`。
3. 动效统一走 `VantaMotion`（120/200/320ms，`cubic-bezier(0.32,0.72,0,1)`），并接 `disableAnimations`。
4. 状态只用一种语言：`VantaBadge` / `Dot` + 文字，颜色仅作辅助。

---

## 汇总：本次重构的判定标准

| 维度 | 重构前 | 重构后（已验证） |
| --- | --- | --- |
| 字号档数 | 桌面 13 档 / 移动 14 档（含 5 个半档） | 桌面 6 档 / 移动 8 档（0 个半档） |
| 圆角档数 | 5 种自由值 | 5 档固定令牌（6/8/10/12/14/16/20/22） |
| 硬编码颜色 | 组件里 16 处 | 集中在 2 个令牌文件，组件内 15 处待清 |
| 对比度 | 2 项实测不达标 | 52 项全通过 |
| 卡片嵌套 | 3 层 | 2 层（窗口底 + 分组） |
| 纪律检查违规 | 399 | 397 → 逐页清零 |
| 构建 | — | `tsc --noEmit` 绿，`vite build` 绿（254.17 kB / 77.42 kB gzip） |

> 注意：**重构尚未全部完成**。本仓库当前的定位是「设计系统 + 两个参考实现（桌面 Dashboard、移动控制中心）+ 可执行的门禁」。剩余页面按 `05-prompts.md` 的任务包逐页替换。
