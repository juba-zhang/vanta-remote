# 02 · 设计令牌（双端单一事实来源）

> 版本 2.6.0 · 更新 2026-12-14
> 本文是令牌的**唯一说明文档**。代码里的值以这两个文件为准：
> - 桌面端：`pc-tauri/ui-src/src/styles/tokens.css`（CSS 变量）+ `pc-tauri/ui-src/tailwind.config.js`（语法糖映射）
> - 安卓端：`flutter_app/lib/design/vanta_tokens.dart`（`VantaTokens` / `VantaType` / `VantaRadius` / `VantaSpace` / `VantaControl` / `VantaMotion`）

---

## 1. 为什么先做令牌

`node design/tools/lint-tokens.mjs` 在重构前的统计：

| 规则 | 违规 | 说明 |
| --- | ---: | --- |
| R1 硬编码颜色 | 16 | 组件里直接写 `#397EFF`、`rgba(0,0,0,…)` |
| R2 半档字号 | 100 | 11.5 / 12.5 / 13.5 / 14.5 / 15.5 与整数档混用 |
| R3 随意圆角 | 11 | `BorderRadius.circular(11/13/16/18/20)` 五种混排 |
| R4 废弃类名 | 272 | `bg-card` / `text-ink` / `border-line` 等旧色板工具类 |
| **合计** | **399** | 全部集中在页面与外壳组件 |

数字本身就是结论：**问题不在配色好不好看，而在没有约束**。399 处自由取值 = 任何"整体重做"都会在两周内退化成新的 399 处。因此重构顺序是：先令牌 → 再原子控件 → 最后逐页替换。

---

## 2. 色彩令牌

命名遵循 Apple 语义层（HIG）：`label / separator / fill / background`，不按"用途+色相"随便起名（`blueText`、`grayCard` 这类名字会诱导误用）。

| 语义 | CSS 变量 | Tailwind | Flutter | 深色 | 浅色 |
| --- | --- | --- | --- | --- | --- |
| 窗口底 | `--sys-bg-window` | `bg-bgwin` | `bg` | `#0e0f12` | `#eceef3` |
| 侧栏底（不透明备用值） | `--sys-bg-sidebar` | `bg-bgside` | — | `#15171c` | `#f4f5f8` |
| 内容面 | `--sys-bg-content` | `bg-content` | `card` | `#1c1f25` | `#ffffff` |
| 填充 1 | `--sys-fill-1` | `bg-fill1` | `fill1` | `#24272f` | `#f2f4f7` |
| 填充 2 | `--sys-fill-2` | `bg-fill2` | `fill2` | `#2b2f39` | `#e9ecf1` |
| 填充 3（选中） | `--sys-fill-3` | `bg-fill3` | `fill3` | `#343945` | `#dee2e9` |
| 分隔线 | `--sys-separator` | `border-sep` | `separator` | `rgba(255,255,255,.09)` | `rgba(60,60,67,.12)` |
| 强描边 | `--sys-separator-strong` | `border-sepstrong` | `separatorStrong` | `rgba(255,255,255,.16)` | `#c2c7d0` |
| 主文字 | `--sys-label` | `text-label` | `label` | `#f6f7f9` | `#14161b` |
| 次要文字 | `--sys-label-2` | `text-label2` | `label2` | `#bcc1cc` | `#4c525c` |
| 三级文字 | `--sys-label-3` | `text-label3` | `label3` | `#939aa6` | `#666d7a` |
| 强调（描边/图标） | `--sys-accent` | `bg-accent` | `accent` | `#0a84ff` | `#007aff` |
| 强调（实心填充） | `--sys-accent-fill` | `bg-accentFill` | `accentFill` | `#0974df` | `#0071ec` |
| 强调（文字） | `--sys-accent-text` | `text-accentText` | `accentText` | `#58acff` | `#0062ce` |
| 强调（淡底） | `--sys-accent-soft` | `bg-accentSoft` | `accentSoft` | `rgba(10,132,255,.16)` | `rgba(0,122,255,.10)` |
| 成功 | `--sys-ok` | `text-ok` | `ok` | `#32d74b` | `#17803a` |
| 警告 | `--sys-warn` | `text-warn` | `warn` | `#ff9f0a` | `#b25000` |
| 危险 | `--sys-danger` | `text-danger` | `danger` | `#ff453a` | `#d70015` |
| 开关关闭 | `--sys-switch-off` | — | `switchOff` | `#3a3d46` | `#d5d8de` |
| 遮罩 | `--sys-scrim` | — | `scrim` | `rgba(0,0,0,.45)` | `rgba(0,0,0,.28)` |
| 红绿灯·关闭 | `--sys-traffic-close` | `bg-trafficClose` | — | `#ff5f57` | 同 |
| 红绿灯·最小化 | `--sys-traffic-min` | `bg-trafficMin` | — | `#febc2e` | 同 |
| 红绿灯·最大化 | `--sys-traffic-max` | `bg-trafficMax` | — | `#28c840` | 同 |

> **v0.14 关键修订**：深色底色阶梯从「相邻差 5-7」拉开到「相邻差 7-9」（`#0e0f12 → #15171c → #1c1f25 → #24272f → #2b2f39 → #343945`）。这是 v0.13 被用户判定「太灰、没层次」的根因 —— 层级差异小于 8 时，在同一块屏幕上被环境光吃掉，肉眼读不出来。**再改配色时先量这个差值，低于 7 的组合不要交。**

### 2.1 三条硬规则

1. **一个屏幕只有两个"面"**：窗口底 + 内容面。第三层（填充 1/2/3）只用来表示"这块可点/选中"，**不允许**在内容面里再画一个内容面（那就是原来的"卡片套卡片"）。
2. **强调色出现 ≤2 次**：主按钮 + 一个关键数字/图标。其余状态一律走 `ok / warn / danger` 语义色，不做"每个卡片一个主题色"。
3. **不铺装饰性渐变与光斑**：品牌标识用实色（`accentFill` 底 + 白图标）。原 Dashboard 的 `bg-brand/20 blur-[70px]` 光斑已删除 —— 它不携带任何信息，只增加 GPU 合成开销。

### 2.2 兼容层（迁移期用，禁止新增依赖）

`tokens.css` 保留旧变量名映射：`--window-bg / --sidebar-bg / --surface-1 / --surface-2 / --surface-hover / --border-color / --text-primary / --text-secondary / --text-muted / --accent-blue / --ok / --warn / --danger`。
`VantaPalette`（`flutter_app/lib/main.dart`）保留旧 getter（`bg / card / cardElevated / border / textPrimary / textSecondary / textMuted / accent / accentSoft / success / danger`），内部全部委托给 `VantaTokens`。

> 目的：让没改到的 1900 行 Flutter 代码和 8 个桌面页面**立刻拿到新配色**，不必一次性重写；同时新代码一律走新名字。迁移完成后这两个兼容层可以整体删除（见 04 文档的收尾清单）。

### 2.3 材质（v0.14 新增，全局只有三处）

Apple 的"质感"来自**半透明 + 背景模糊 + 一道 1px 内高光**，不是渐变发光。所以材质只允许出现在「浮在内容之上的系统层」，且只有三处：

| 语义 | CSS 变量 | Tailwind | 深色 | 浅色 |
| --- | --- | --- | --- | --- |
| 侧栏 | `--sys-mat-sidebar` | `bg-matSidebar` + `backdrop-blur-mat` | `rgba(21,23,28,.72)` | `rgba(244,245,248,.76)` |
| 标题栏 | `--sys-mat-bar` | `bg-matBar` + `backdrop-blur-mat` | `rgba(21,23,28,.78)` | `rgba(244,245,248,.82)` |
| 弹层/浮层 | `--sys-mat-popover` | `bg-matPopover` + `backdrop-blur-mat` | `rgba(30,33,40,.86)` | `rgba(255,255,255,.90)` |
| 模糊强度 | `--sys-mat-blur` | `backdrop-blur-mat` | `saturate(180%) blur(24px)` | 同 |
| 内高光 | `--sys-highlight` | `shadow-hl` | `inset 0 1px 0 rgba(255,255,255,.07)` | `inset 0 1px 0 rgba(255,255,255,.9)` |
| 内高光·强 | `--sys-highlight-strong` | `shadow-hlStrong` | `inset 0 1px 0 rgba(255,255,255,.12)` | 同 |
| 窗口氛围光 | `--sys-ambient` | `.page-ambient` | `radial-gradient(120% 60% at 50% -10%, rgba(10,132,255,.07), transparent 70%)` | 同（更淡） |

四条使用纪律：

1. **材质不许进内容区**。`Card` / `ListGroup` / 表格 / 表单永远是实色内容面（`bg-content`）。在内容面里用半透明 = 回到"假玻璃"，这是上一个版本被否掉的做法。
2. **内高光已经烘进 `--sys-shadow-card / -pop / -modal`**（每条阴影的最后一层是 `inset 0 1px 0`），所以只用 `shadow-card` / `shadow-pop` / `shadow-modal` 一个类就能同时拿到投影和内高光。
   **不要**再叠 `shadow-hl` —— Tailwind 的 `--tw-shadow` 是同一个变量，后定义的类会把前面的整条阴影覆盖掉（v0.14 初版就踩了这个坑：卡片只剩内高光、没有投影）。
3. **材质面上的文字最低 `text-label2`**，`text-label3` 在半透明 + 模糊上会掉到 4.5:1 以下。
4. **辅助功能**：`prefers-reduced-transparency` 下材质退成对应实色、`backdrop-filter: none`；`prefers-contrast: more` 下材质全退实色。三条回退已经在 `tokens.css` 写好，不要删。

---

## 3. 字体阶梯

只保留 6 档（桌面）+ 8 档（移动），取消所有半档。

| 角色 | 桌面 CSS 变量 | 桌面 px | 移动 Flutter | 移动 pt | 字重 | 行高 |
| --- | --- | ---: | --- | ---: | --- | --- |
| 窗口标题 | `--sys-text-windowtitle` | 28 | `VantaType.pageTitle` | 34 | 700 | 1.21 |
| 大标题/关键数值 | `--sys-text-largetitle` | 22 | `VantaType.title2` | 22 | 700 | 1.23 |
| 组标题 | `--sys-text-title` | 17 | `VantaType.sectionTitle` | 20 | 600 | 1.25 |
| 卡标题 | `--sys-text-headline` | 15 | `VantaType.cardTitle` | 17 | 600 | 1.29 |
| 行标题/正文 | `--sys-text-body` | 13 | `VantaType.bodyText` | 17 | 400 | 1.29 |
| 说明 | `--sys-text-callout` | 12 | `VantaType.secondary` | 15 | 400 | 1.33 |
| 脚注/元信息 | `--sys-text-footnote` | 11 | `VantaType.footnoteText` | 13 | 400 | 1.38 |
| 极简标注 | — | — | `VantaType.caption` | 12 | 400 | 1.33 |

说明：
- 桌面端字号整体比移动端小 4–5px，因为桌面观察距离更远但屏幕 DPI 更高；两端的**层级数量一致**（6 层），只是绝对值不同。
- 移动端 34pt 大标题只用于页面级标题，且**一屏只能有一个**。
- `VantaType.mono` = 15pt 等宽 + `tabularFigures`，专供识别码 / 验证码 / 延迟数字，避免数字跳动。
- 旧代码里的 `11.5 / 12.5 / 13.5 / 14.5 / 15.5` 一律**就近取档**（13.5→13 或 15 按语义选，不许新增 13.5 档）。

---

## 4. 圆角 / 间距 / 控件尺寸

### 4.1 圆角

| 令牌 | 桌面 | 移动 | 用在哪 |
| --- | ---: | ---: | --- |
| xs | 6 | 6 | 小徽标、内嵌标签 |
| sm | 8 | 10 | 输入框、小图标块、小按钮 |
| md | 10 | 14 | 分组容器、主按钮 |
| lg | 12 | 20 | 弹层、明细面板 |
| xl | 16 | 22 | 大弹层 / 平板侧栏 |
| 2xl | 20 | — | 窗口外框（`--sys-r-2xl`，仅 `.app-frame`） |

规则：**同一屏最多两级圆角**（容器一级 + 内部元素一级）。11 / 13 / 15 / 18 这类"看着差不多"的数值一律禁用（lint R3 会抓）。

### 4.2 间距（4 的倍数）

`s1=4 s2=8 s3=12 s4=16 s5=20 s6=24 s7=32 s8=40 s9=48`；页面水平边距桌面 32、移动 16（`VantaSpace.gutter`）。
分组之间桌面用 `s6 (24)` 或 `s7 (32)`，分组标题与分组之间 `s2 (8)`，分组内行间距 0（靠分隔线）。
页面标题（大标题）与第一个分组之间 `s7 (28–32)` —— 这个呼吸区是「像 macOS 而不像后台系统」最省力的一个改动。

### 4.3 控件尺寸

| 控件 | 桌面 | 移动 | 门槛 |
| --- | ---: | ---: | --- |
| 小按钮 | 28 | 36 | 桌面命中 ≥28，移动 ≥36 |
| 中按钮 | 32 | 44 | |
| 大按钮 | 36 | 50 | 移动主操作只用大按钮 |
| 行高·紧凑 | 36 | — | 仅面板内小行 |
| 行高·标准 | 44 | 52（设置行） | 桌面列表行不用 32 |
| 行高·宽松 | 52 | 56 | `ListRow` 默认 52 |
| 开关 | 42×24（命中扩到 58×40） | 42×24（整行可点） | |
| 输入框 | 32 | 46 | |

---

## 5. 动效

| 令牌 | 值 | 用途 |
| --- | ---: | --- |
| fast | 120ms | 按压、开关、悬停 |
| base | 200ms | 颜色/透明度过渡 |
| slow | 320ms | 展开折叠 |
| page | 360ms | 页面切换 |

曲线：`standard = cubic-bezier(0.32, 0.72, 0, 1)`（iOS 风格，起手快收尾慢）；`out = cubic-bezier(0.22, 1, 0.36, 1)`。
上限：任何交互动效 **≤400ms**，超过就是"装饰压过信息"。
`prefers-reduced-motion: reduce` 时全部降为 0ms（CSS 已在 `tokens.css` 里接好），Flutter 侧读 `MediaQuery.disableAnimations`。

---

## 6. 对比度实测（WCAG 2.1）

`node design/tools/contrast.mjs` 的输出（当前全部通过，52 项）：

### 6.1 桌面深色

| 用途 | 对比度 | 门槛 |
| --- | ---: | ---: |
| 正文 / 窗口底 | 17.03 | 4.5 |
| 正文 / 内容面 | 15.25 | 4.5 |
| 次要文字 / 内容面 | 8.57 | 4.5 |
| 三级文字 / 内容面 | 5.41 | 4.5 |
| 三级文字 / 填充 1 | 4.96 | 4.5 |
| 着色文字 / 内容面 | 6.44 | 4.5 |
| 成功 / 内容面 | 8.15 | 4.5 |
| 危险 / 内容面 | 4.84 | 4.5 |
| 白字 / 实心主按钮 | 4.59 | 4.5 |

### 6.2 桌面浅色

| 用途 | 对比度 | 门槛 |
| --- | ---: | ---: |
| 正文 / 窗口底 | 16.22 | 4.5 |
| 次要文字 / 窗口底 | 7.05 | 4.5 |
| 三级文字 / 窗口底 | 4.67 | 4.5 |
| 三级文字 / 填充 1 | 4.78 | 4.5 |
| 成功 / 内容面 | 5.02 | 4.5 |
| 危险 / 内容面 | 5.38 | 4.5 |

### 6.3 移动 Flutter（深色 / 浅色）

| 用途 | 深色 | 浅色 |
| --- | ---: | ---: |
| 主文字 / card | 17.01 | 18.10 |
| 次文字 / card | 8.84 | 7.87 |
| 三级文字 / card | 5.22 | 5.21 |
| 三级文字 / bg | 6.44 | 4.67 |
| 着色文字 / card | 6.65 | 5.77 |
| 成功 / card | 8.42 | 5.02 |
| 危险 / card | 4.99 | 5.38 |

### 6.4 改造过程中修掉的两个真实缺陷

| 令牌 | 原值 | 问题 | 现值 |
| --- | --- | --- | --- |
| 浅色三级文字 | `#6c7380` | 在 `#f2f2f7` 上仅 **4.28:1**，脚注不可读 | `#666d7a` → 4.67:1 |
| 浅色成功色 | `#1e8e3e` | 在白底仅 **4.21:1**，绿色小字偏灰 | `#17803a` → 5.02:1 |

> 这两处不是"口味调整"，是原方案在小字号上不达标的硬缺陷 —— 旧代码里 `textMuted` 正被用于 11pt 元信息，属于最容易被忽略的可读性问题。

---

## 7. 校验命令（改任何 UI 前后各跑一次）

```powershell
cd D:\deepseek\Feiyu
node design\tools\contrast.mjs        # 令牌对比度，必须「全部通过」
node design\tools\lint-tokens.mjs     # 纪律检查，违规数只许下降
cd pc-tauri\ui-src; npx tsc --noEmit; npm run build   # 桌面端必须绿
```

`lint-tokens.mjs` 的当前基线（2.6.0）：

| 规则 | 剩余 |
| --- | ---: |
| R1 硬编码颜色 | 15 |
| R2 半档字号 | 100 |
| R3 随意圆角 | 11 |
| R4 废弃类名 | 271 |
| 合计 | 397 |

目标：逐页清零。每清完一页，这个数字必须下降；若上升说明引入了新的自由取值。

---

## 8. 施工中追加的两个令牌（Flutter 侧）

| 令牌 | 深色 | 浅色 | 用途 | 为什么需要 |
| --- | --- | --- | --- | --- |
| `onAccent` | `#FFFFFF` | `#FFFFFF` | 强调色块之上的图标/文字 | 牌子上的白色盾形图标原先写死 `Color(0xFFFFFFFF)`，属于绕过令牌层 |
| `pressOverlay` | `rgba(0,0,0,.10)` | `rgba(0,0,0,.10)` | 按钮按下时叠加到底色上 | `Color.alphaBlend(0x1A000000, bg)` 把色值散落在控件里，按下态的"变暗多少"应当由令牌定义 |

桌面端对应物：`tokens.css` 里的 `--sys-switch-knob` 与 `--sys-knob-shadow`（开关滑块的白与投影），原因相同 —— 控件不允许自己发明颜色。

> 计数含义补充：`R1` 只统计 TS/CSS 里的 `#hex`/`rgba()`；Dart 侧的判断靠 `Color(0x` 模式，`vanta_tokens.dart` 为白名单文件。因此 `design/` 下三个文件在门禁里恒为 0 违规，是设计上的"干净区"，不是漏检。

