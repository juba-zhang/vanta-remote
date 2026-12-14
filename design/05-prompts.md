# 05 · 交给其他 AI 执行的提示词

> 用法：先粘「提示词 0（系统）」建立规则，再按顺序粘「任务包」。**一次只做一页**，做完跑验收命令，绿了再下一包。
> 所有任务包都假定工作目录是 `D:\deepseek\Feiyu`。

---

## 提示词 0 · 系统提示词（每个新会话都先粘这段）

```text
你是 VANTA Remote 项目的 UI 实现工程师。项目已有成熟的设计系统，你的任务不是"重新设计"，
而是把指定页面严格迁移到既有设计系统上。

【项目结构】
- 桌面端：pc-tauri/ui-src（React 18 + TS + Tailwind 3.4 + zustand + lucide-react），构建产物直接写进 pc-tauri/ui/
- 安卓端：flutter_app/lib（Flutter，单文件 main.dart 约 1500 行 + 若干 screen）
- 设计系统（唯一事实来源，不要修改其数值）：
  - pc-tauri/ui-src/src/styles/tokens.css        语义色/字号/圆角/间距/动效 CSS 变量
  - pc-tauri/ui-src/tailwind.config.js           上述变量的 Tailwind 映射
  - pc-tauri/ui-src/src/components/ui.tsx        桌面端原子控件（Button/Card/Modal/Segmented/ListGroup/ListRow/PageHeader/Stat/Badge/TextInput…）
  - flutter_app/lib/design/vanta_tokens.dart     移动端令牌（VantaTokens/VantaType/VantaRadius/VantaSpace/VantaControl/VantaMotion）
  - flutter_app/lib/design/vanta_ui.dart         移动端原子控件（VantaPageTitle/VantaSectionHeader/VantaGroup/VantaRow/VantaInfoRow/VantaButton/VantaInputField…）
  - design/*.md                                  评审、令牌表、双端规范、任务包

【硬约束】
1. 不改业务逻辑：store、网络、Tauri/平台桥、路由、协议、状态字段一律不动。
2. 不改文案：所有用户可见文字保持原文，除任务包明确要求。
3. 不新增依赖：不允许引入 UI 组件库、图标库、动画库、CSS-in-JS。
4. 不写自由值：
   - 颜色只能用语义令牌/Tailwind 语义类（bg-content/text-label2/border-sep…），禁止 #hex、rgb()、rgba()。
   - 字号只用档位，禁止 11.5/12.5/13.5/14.5/15.5 这类半档。
   - 圆角只用令牌档位（6/8/10/12/14/16/20/22/999），禁止 rounded-[9px] 这种。
   - 间距用 4 的倍数。
5. 不嵌套卡片：一屏只有「窗口底 + 内容面」两级。分组用 ListGroup 表达，内部用分隔线切分。
6. 强调色一屏出现 ≤2 次。不铺装饰性渐变、光斑、彩色外发光。
7. 材质（半透明 + backdrop-blur）只允许三处：侧栏 `bg-matSidebar`、标题栏 `bg-matBar`、弹层 `bg-matPopover`，且必须配 `shadow-hl`/`shadow-hlStrong`。内容区（Card/ListGroup/表单）永远实色。用了材质的那一层，文字最低 `text-label2`。
8. 尺度按 v0.14：页面唯一标题 `text-windowtitle`(28px)；列表行高 52（`ListRow` 已内置）；区块间距 `space-y-6`/`space-y-7`；页内不要出现 34px 及更矮的行。
9. 色调按 v0.14：底色阶梯是 window→sidebar→content→fill1→fill2→fill3，相邻两档亮度差 ≥7；不要用 `bg-fill1` 代替内容面，也不要在同一块里混用两档填充表达同一件事。
10. 每个可点元素命中区 ≥28px（桌面）/ ≥44pt（移动）；自绘控件必须补 role/tabIndex/aria-label 或 Semantics。
11. 动效只用 LDBASE 令牌：120/200/320ms + cubic-bezier(0.32,0.72,0,1)，任何动效 ≤400ms。
12. 深色与浅色都要正常（两套令牌都要过对比度）。
13. 改完必须让我看到验收命令的真实输出，不许说"应该没问题"。

【每次交付格式】
- 改动文件清单（路径 + 一句话说明）
- 关键结构决策（为什么这样分组，<=5 条）
- 验收命令输出（原样贴）
- 剩余未处理项（如果有）
```

---

## 提示词 1 · 开工前自检（做任何页面前先跑，确认基线）

```text
在 D:\deepseek\Feiyu 下依次执行并把输出贴给我：

1) node design\tools\contrast.mjs
2) node design\tools\lint-tokens.mjs
3) cd pc-tauri\ui-src; npx tsc --noEmit
4) cd pc-tauri\ui-src; npm run build

期望：
- (1) 结论是「总计：全部通过」
- (2) 记录当前违规总数（R1/R2/R3/R4 分项），这是本轮的下降基线
- (3)(4) 无报错

然后读这三个文件，用 5 行以内总结「当前设计系统允许我用什么」：
- pc-tauri/ui-src/src/styles/tokens.css
- pc-tauri/ui-src/src/components/ui.tsx
- design/02-tokens.md
```

---

## 提示词 2 · 通用页面重做配方（桌面端，每个页面复用）

```text
把 pc-tauri/ui-src/src/pages/<PAGE>.tsx 重做为设计系统版本。严格按下面 6 步，不要跳步：

第 1 步 读现状
- 完整读该文件，列出：用到的 store 字段与函数、所有用户可见文案、所有交互（onClick/onSubmit/快捷键）。
- 这些是"必须保留清单"，改完后逐项核对。

第 2 步 定结构
- 外层：<div className="mx-auto w-full max-w-[1120px]">
- 顶部：<PageHeader title="…" subtitle="…" actions={…} />（每页只有一个标题）
- 主体：按语义分 2–4 个区块，每块一个 <Card> 或 <ListGroup>
- 规则：一个区块只表达一件事；如果一块里出现"卡片里套卡片"，改为 ListGroup + ListRow + Divider。

第 3 步 换控件
- 按钮：<Button variant="primary|glass|ghost|danger|plain" size="sm|md|lg|icon">
- 分组：<ListGroup title="…" footer="…"> 内放 <ListRow icon title subtitle trailing onClick danger />
- 输入：<TextInput> / <FieldLabel>
- 数值：<Stat label value unit tone />
- 状态：<Badge tone="neutral|accent|ok|warn|danger"> 或 <Dot tone pulse />
- 空态：<Empty icon title hint action />
- 弹层：<Modal open onClose title subtitle width>

第 4 步 收敛视觉
- 删掉所有装饰性渐变 / blur 光斑 / 彩色外发光 / 自绘阴影（阴影只用 shadow-card / shadow-pop / shadow-modal / shadow-hl / shadow-hlStrong）。
- 字号只用 text-windowtitle/largetitle/title/headline/body/callout/footnote 七档（windowtitle 每页仅一次，就是 PageHeader）。
- 圆角只用 rounded-xs/sm/md/lg/xl/2xl。
- 强调色（bg-accent / text-accentText）整页出现 ≤2 次。

第 5 步 无障碍
- 图标按钮必须有 aria-label；自绘可点元素补 role/tabIndex/onKeyDown（Enter/Space）。
- 命中区：小按钮 ≥28px，密集行加 -m-1 p-1 扩展而不改变视觉。

第 6 步 验收（必须贴真实输出）
  cd pc-tauri\ui-src
  npx tsc --noEmit
  npm run build
  cd ..\..
  node design\tools\lint-tokens.mjs
要求：tsc 无错、build 成功、lint 里该文件的违规数 = 0，且总数比开工前下降。
若某个违规无法消除，说明原因，不许用 // eslint-disable 或注释糊过去。
```

---

## 提示词 3 · 桌面端任务包（按依赖顺序做）

### 3.1 `components/Sidebar.tsx`（✅ 已清零，当样板读，不要重做）

```text
pc-tauri/ui-src/src/components/Sidebar.tsx 已经完成改造，违规 = 0。它是「侧栏类组件」的样板，
请先读它，再按同样的手感改造别的组件；不要重写这一页。

它定下的四条规矩：
- 宽度 w-[228px]、底色 bg-bgside、右边框 border-r border-sep；不用卡片描边给侧栏内部再分层。
- 导航行 32px、rounded-md、text-body（13px）、gap-2.5；选中 = bg-fill2 + text-label + font-medium，
  图标只在选中时着 accentText，未选中一律 text-label2。
- 计数徽标用中性灰 bg-fill3 + font-mono text-footnote，不要用强调色填充（HIG：侧栏徽标不抢注意力）。
- 「本机被控服务」块用 bg-fill1 填充块，非描边卡；PIN 用 bg-fill2 + font-mono tracking-[0.2em]。
```

### 3.2 `components/WindowChrome.tsx`（✅ 已清零，当样板读，不要重做）

```text
pc-tauri/ui-src/src/components/WindowChrome.tsx 已经完成改造，违规 = 0。

它定下的规矩：
- 标题栏 52px，与侧栏品牌区同高；bg-bgside + 底部 1px border-sep，全程不描边、不加渐变。
- 三色圆点 12px、间距 8px，颜色走 --traffic-close / --traffic-min / --traffic-max
  （令牌里唯一允许多彩的三处），hover 才显图标，图标用 9px lucide 而不是字符，避免 8px 字号。
- 账号胶囊 h-8 + bg-fill1 + rounded-full，头像 24px 用 bg-fill3；下拉圆角 16 + shadow-pop。
- 整条标题栏只有一个主按钮（发起连接 / 新会话），其余都是图标按钮。
```

### 3.3 `pages/Dashboard.tsx`（已重做，只做收尾校验）

```text
pc-tauri/ui-src/src/pages/Dashboard.tsx 已经是设计系统参考实现（PageHeader + 身份卡 + 三栏 Stat + 在线设备 + 账号卡 + 快捷操作 + 活动日志）。

请只做校验与微调，不要重写：
1) 读文件，核对是否仍有 bg-brand/blur 光斑、半档字号、非令牌圆角 —— 有则改。
2) 核对 store 调用与文案与 git HEAD 一致（git diff HEAD -- pc-tauri/ui-src/src/pages/Dashboard.tsx 查看），
   确认没有丢功能（连接、复制识别码、开关被控、快捷操作、活动日志刷新）。
3) 在小窗口（<1100px）与 1440px 下各截图一次（用浏览器开发者工具），确认栅格不塌、文字不重叠。
4) 输出：还剩哪些视觉问题 + 你改了哪几行。
```

### 3.4–3.8 其余页面（同一配方，各页的结构建议）

```text
按提示词 2 的配方，逐页处理（一次一页，一页一交付）：

A) pages/Devices.tsx —— 设备列表
   形态：PageHeader（"设备" + 在线数量说明）→ ListGroup("在线") → ListGroup("离线")。
   每行 <ListRow icon title={设备名} subtitle={ID 前 12 位 + 系统} trailing={<Badge>延迟</Badge> 或 <Button size="sm">连接</Button>} />。
   空态用 <Empty icon="monitor" title="还没有配对设备" hint="在另一台设备上开启被控服务，输入本机识别码即可配对" />。
   不要每台设备一张卡片；不要彩色边框表示在线状态，用 <Dot tone="ok">。

B) pages/Assist.tsx —— 远程协助（先读文件确认它实际承载什么，再套分组结构）
   形态：PageHeader → 状态组（服务开关 / 识别码 / 验证码，全部 ListRow）→ 操作组（按钮排一行，主操作只留一个 primary）。
   验证码用等宽 + tabular-nums + text-title，点击整行复制（aria-label="复制验证码"）。

C) pages/Workspace.tsx —— 工作区
   形态：左侧列表 + 右侧详情用 grid-cols-[280px_1fr] gap-4；两侧都是内容面，不用双层卡片。
   列表项高度 44，选中用 bg-fill3，hover 用 bg-fill2。

D) pages/Files.tsx —— 文件
   形态：顶部路径面包屑（text-callout text-label3 + 当前段 text-label）→ 文件列表 ListGroup。
   每行：图标 16px + 名称（text-body）+ 大小/时间（text-footnote text-label3）+ 尾随操作。
   表头如果保留，用 text-footnote text-label3，不要加粗放大。

E) pages/Settings.tsx —— 设置（40 处违规）
   形态：这是最典型的 iOS 设置页，直接用 ListGroup 分 4–6 组：外观 / 连接 / 被控 / 存储 / 关于。
   每行：<ListRow title subtitle trailing={<Switch> 或值>} />。
   危险操作单独一组，标题用 text-danger，行内按钮 variant="danger"。
   版本号、构建号用 text-footnote text-label3，右对齐。
```

### 3.9 弹层与浮层（统一一批）

```text
按提示词 2 的配方处理这 4 个文件，共同要求：遮罩 var(--sys-scrim)、面板 bg-content + rounded-xl + shadow-modal、
标题 17px/15px、正文 13px、按钮区右对齐且主操作用 primary。

1) components/ConnectModal.tsx（38 处）：表单三行（识别码/验证码/备注），FieldLabel + TextInput；
   错误提示用 text-danger text-callout，不要弹 toast 代替行内错误。
2) components/AcctModal.tsx（22 处）：登录/注册分段用 <Segmented>，表单间距 12，主按钮整宽 40px。
3) components/CommandPalette.tsx（20 处）：面板宽 560，输入行高 44，结果行 36，选中 bg-fill3，
   快捷键提示用 <Kbd>；完全键盘可达（↑↓ Enter Esc）。
4) components/Toasts.tsx（10 处）：宽 320，圆角 lg，bg-content + border-sep + shadow-pop，
   左侧 8px 语义色竖条表示 ok/warn/danger，不要整块染色。

验收：每个文件 lint 违规 = 0；弹层打开时焦点进入面板并可 Esc 关闭。
```

---

## 提示词 4 · 安卓端任务包

### 4.1 已完成部分（只校验，不重写）

```text
flutter_app/lib/dashboard_screen.dart（VantaDashboardTab）与 flutter_app/lib/design/{vanta_tokens,vanta_ui}.dart 已完成。
请只做校验：
1) 读这三个文件 + flutter_app/lib/main.dart 的 VantaPalette 兼容层，确认 import 与类型引用一致（main.dart 里 _DashboardTabState 只做转发）。
2) 检查是否还有硬编码色值（应为 0；唯一允许的白色是品牌图标内的 Color(0xFFFFFFFF)，可保留）。
3) 检查所有可点元素命中区 ≥44：VantaRow 的 onTap 已整行可点；确认没有只包 12px 文字的 GestureDetector。
4) 输出问题清单；如果本机没有 Flutter SDK，明确写「未执行编译，需在有 SDK 的机器上跑 flutter analyze flutter_app」。
```

### 4.2 `_DevicesTab`（main.dart 内）

```text
把 main.dart 里的 _DevicesTab 重做成 iOS 分组列表，做法与 dashboard_screen.dart 一致（可照抄其结构，但不要复制粘贴 CSS 式魔法数）：

- 新建 flutter_app/lib/devices_screen.dart，导出 VantaDevicesTab({isDark, ctrl, onToast, onOpenAccount})。
- main.dart 的 _DevicesTab 改为转发（与 _DashboardTabState 同款写法）。
- 结构：VantaPageTitle("设备") → VantaGroup(在线设备行) → VantaGroup(离线设备行) → 空态用 VantaGroup 内单行说明 + VantaButton。
- 行：VantaRow(title: 设备名, subtitle: "ID 前 12 位 · 系统 · 延迟", leading: 34×34 fill2 圆角图标块, trailing: VantaBadge("在线"/"离线"), onTap: 连接)。
- 严禁：卡片套卡片、11.5/12.5/13.5 字号、circular(11/13/16/18/20)。
- 验收：node design\tools\lint-tokens.mjs 中 flutter_app/lib 违规数下降；新增文件违规 = 0。
```

### 4.3 `_SettingsTab` / `_ProfileTab`（main.dart 内）

```text
按 4.2 同样方式拆成 flutter_app/lib/settings_screen.dart（含设置与"我的"两组页面，或拆两个文件均可）：

- 每个开关行用 VantaSwitchRow；每个只读值用 VantaInfoRow；每个跳转行用 VantaRow + trailing chevron。
- 分组标题用 VantaSectionHeader，组间距 VantaSpace.s7，页面边距 VantaSpace.gutter。
- 危险操作（退出登录 / 解绑 / 清空）单独一组，标题与文字用 t.danger，按钮用 VantaButtonVariant.danger。
- 账号信息区：头像位用 44×44 fill2 圆角 12 的占位块，不要引入新图片资源。
- 验收同 4.2。
```

### 4.4 `account_screen.dart`（12 处）与 `host_screen.dart`（24 处）

```text
这两个是独立页面，按 4.2 的令牌规则原地改造（不拆文件）：

account_screen.dart：
- _segLabel 的 fontSize 收档（只用 VantaType.footnoteText / secondary）。
- 输入框统一用 VantaInputField + vantaMono 样式；错误文本用 t.danger + VantaType.footnoteText。
- 主按钮换 VantaButton(large)；次按钮 VantaButton(secondary)。

host_screen.dart：
- 这是被控端全屏界面，信息密度高，允许 3 档字号：VantaType.pageTitle / cardTitle / footnoteText。
- 大号验证码用 vantaMono(t.label, size: 34, spacing: 6) 居中，是整屏唯一视觉焦点。
- 顶栏与底栏按钮命中区 ≥48；半透明浮层用 t.card + t.separator 边框，禁止 blur 装饰。
- 验收：lint 中这两个文件违规 = 0。
```

### 4.5 `vanta_liquid_dock.dart`

```text
只做参数对齐，不改交互模型：
- 动效时长与曲线改用 VantaMotion（不要自留 180/220/260/300 混用）。
- 玻璃层透明度/模糊半径若与 tokens 冲突，保持现有观感但把颜色改为读取 VantaTokens（深色 fill2 / 浅色 card 半透明）。
- 读 MediaQuery.disableAnimations，为 true 时关闭弹簧并直接跳转。
- 验收：node design\tools\lint-tokens.mjs 中该文件违规 = 0。
```

---

## 提示词 5 · 收尾：删除兼容层

```text
当 lint-tokens.mjs 的总违规降到 0 之后，执行收尾（这是最后一步，不要提前做）：

1) 桌面端：删除 tokens.css 末尾的「旧变量别名」段（--window-bg/--surface-1/--text-primary 等），
   删除 tailwind.config.js 里旧的 win/side/card/raised/hover/line/ink/ink2/ink3/brand/brandSoft 色板。
   然后 npx tsc --noEmit && npm run build；若报错，说明还有页面在用旧类名，逐个改成语义类。
2) 移动端：删除 main.dart 里 VantaPalette 的旧 getter（bg/card/cardElevated/border/textPrimary/textSecondary/textMuted/accent/accentSoft/success/danger），
   全部调用点改为 VantaTokens 的新名字。注意 VantaPalette 本身可保留为 isDark→tokens 的便捷转换。
3) 全量复跑：contrast.mjs / lint-tokens.mjs / tsc / build，四条全绿。
4) 更新 design/02-tokens.md 的「兼容层」章节，标注已完成删除。
```

---

## 每包完成定义（DoD）

一页算做完，必须同时满足：

1. `npx tsc --noEmit` 无错、`npm run build` 成功（移动端为「新增文件违规 = 0」，无 SDK 时说明未编译）。
2. `node design\tools\lint-tokens.mjs`：该文件违规 = 0，且总数下降。
3. `node design\tools\contrast.mjs`：仍然「全部通过」。
4. 原有功能逐项点过：所有 onClick / 快捷键 / store 调用与改造前一致（用 `git diff` 自查，确认没有删掉行为）。
5. 深色 + 浅色各看一遍；窗口 1024px 与 1440px 各看一遍（移动端 320pt 与 iPad 横屏各一遍）。
6. 提交说明写清：改了哪页、删了什么装饰、消除了多少处违规。

---

## 常见退化模式（发现即打回）

| 退化 | 表现 | 为什么不行 |
| --- | --- | --- |
| 令牌回潮 | 新代码里出现 `#3a3d46`、`rgba(255,255,255,.06)` | 下次换主题就漏改 |
| 半档字号 | 为了"看起来刚好"写 13.5 | 六档就是为了消灭这种微调 |
| 卡片套卡片 | 内容面里再放 `rounded-lg bg-fill1` 当"子卡片" | 层级靠底差+分隔线，不靠再画一层 |
| 颜色泛滥 | 每张卡一个主题色、图标块全彩 | 强调色一屏 ≤2 次 |
| 装饰优先 | 渐变、光斑、彩色发光、无意义阴影 | 装饰不得压过信息 |
| 行为丢失 | 重写时顺手删了快捷键 / 刷新 / 复制 | DoD 第 4 条就是为了抓这个 |
| 假验收 | "应该能跑" / 不贴命令输出 | 只认真实输出 |
