# Feiyu · UI 设计规范包（Apple Design 重构）

这一份是**施工交底**，不是设计赏析。目标读者是：接手的 AI、接手的工程师、以及三个月后忘了自己做过什么的你。

- 规范依据：`https://github.com/dickwu/apple-design-skill`（Type 阶梯 / 8pt 间距 / 系统色语义化 / 半透明材质 / 减少动效回退 / 五视角评审）
- 落地范围：`pc-tauri/ui-src/`（桌面端 React）+ `flutter_app/lib/`（安卓端 Flutter）
- 前置事实：本机**无 Flutter SDK**，移动端改动未经编译；桌面端经 `tsc --noEmit` 与生产构建验证

---

## 0. 先跑这四条（10 秒知道当前状态）

```powershell
cd D:\deepseek\Feiyu

# 1) 色彩对比度门禁：52 项 WCAG 2.1 断言，必须全绿
node design/tools/contrast.mjs

# 2) 令牌合规门禁：当前基线 397 处，目标 0
node design/tools/lint-tokens.mjs

# 3) 桌面端类型与构建
cd pc-tauri/ui-src; npx tsc --noEmit; npm run build; cd ../..

# 4) 移动端静态检查（需有 Flutter SDK 的机器）
cd flutter_app; flutter analyze; cd ..
```

门禁脚本是零依赖的纯 Node（`fs` only），不需要 `npm install`。

---

## 1. 文档地图

| 文件 | 什么时候读 | 核心内容 |
| --- | --- | --- |
| [01-audit.md](01-audit.md) | 想知道"为什么改" | 五视角问题清单 + 行号证据 + 前后指标对比 |
| [02-tokens.md](02-tokens.md) | 要查一个颜色/字号/圆角该用哪个 | 双端令牌全表、三条硬规则、52 项对比度实测、缺陷修复记录 |
| [03-desktop.md](03-desktop.md) | 要改桌面端页面 | 文件职责、外壳结构、`ui.tsx` 控件清单、改造配方、待办表 |
| [04-mobile.md](04-mobile.md) | 要改安卓端页面 | 分组列表范式、控件用法、平板适配、手感与无障碍、待办表 |
| [05-prompts.md](05-prompts.md) | **要把活交给别的 AI** | 可直接粘贴的提示词 0–5 + 完成定义 + 退化模式表 |

---

## 2. 三条不可协商的规则

1. **一个屏幕最多两个面**（窗口底 + 内容面）。第五个灰阶背景视为错误。
2. **强调色一屏最多出现两次**（一个主按钮 + 一个焦点信息）。其余状态用中性色 + 文字表达。
3. **禁止装饰性渐变、彩色外发光、模糊光斑**。玻璃质感只允许出现在真正悬浮于内容之上的层（Dock、弹层、顶栏）。

违反任一条，评审直接退回，不需要讨论"好不好看"。

---

## 3. 一眼看懂：改前 vs 改后

| 维度 | 改前 | 改后 |
| --- | --- | --- |
| 字号 | 22 个自由值（11 / 11.5 / 12 / 12.5 / 13 / 13.5 / 14 / 14.5 / 15 / 15.5 / 16 / 17 …） | CSS 6 档 / Flutter 8 档 |
| 圆角 | 5 个自由值（10/12/13/14/16/18/20） | 5 个令牌（10 / 14 / 20 / 22 / 999） |
| 卡片嵌套 | 外层圆角卡 → 内层圆角卡 → 输入框三层 | 分组列表：标题 + 内容面 + 分隔线 |
| 背景 | 4–5 层灰阶 + 两处 70px 模糊光斑 | 2 个面 + 1 个悬停层 |
| 对比度 | 浅色 3 项不达标（4.21–4.28） | 52 项全部达标 |
| 硬编码颜色 | 桌面 15 处 + 移动端数十处 `rgba()` | 0（白名单文件除外） |
| 命中区 | 开关 24px、图标按钮 28–32px | ≥40–44px |
| 列表 | 每项一张卡，滚动起来像仪表盘 | iOS 分组列表，行高 40–52 |

---

## 4. 已落地的东西

**桌面端**
- `src/styles/tokens.css` —— 语义令牌层（24 个 × 深浅两套 + 3 组辅助功能回退）
- `src/index.css` —— 全局基底重写（滚动条悬停才现、统一焦点环、去掉装饰阴影）
- `tailwind.config.js` —— 语义类名映射（`bg-bgwin` / `text-label2` / `border-sep` …）
- `components/ui.tsx` —— 原子控件重写，旧的 `Button/Switch/Modal/Segmented` 签名保留，新增 `PageHeader/ListGroup/ListRow/Divider/Stat/Badge/TextInput`
- `pages/Dashboard.tsx` —— 参考实现（12 列卡片堆叠 → 页头 + 身份卡 + 分组列表）
- `components/Sidebar.tsx` —— 参考实现（228pt 侧栏：无卡片描边、32pt 行高、计数徽标改中性灰）
- `components/WindowChrome.tsx` —— 参考实现（52pt 标题栏：系统三色圆点走令牌、账号胶囊、唯一主操作）
- `src/dev/mock-tauri.ts` —— **空壳预览后端**：在浏览器里注入假 `__TAURI__`，不编译 Rust 也能跑整套界面

**移动端**
- `lib/design/vanta_tokens.dart` —— 令牌（色/字/圆角/间距/控件尺寸/动效）
- `lib/design/vanta_ui.dart` —— 11 个原子控件
- `lib/dashboard_screen.dart` —— 参考实现（控制中心整页重做）
- `lib/main.dart` —— `VantaPalette` 变兼容层，1900 行旧代码零改动吃到新配色；文件 2104 → 1534 行

**门禁**
- `design/tools/contrast.mjs` —— 52 项对比度断言（CSS 16×2 + Flutter 10×2）
- `design/tools/lint-tokens.mjs` —— 4 类规则扫描，当前 397 → 目标 0

---

## 5. 还没做的（把这张表当施工单）

| 端 | 任务包 | 违规数 |
| --- | --- | ---: |
| 桌面 | Devices / Assist / Workspace / Files / Settings | 30+36+32+35+40 |
| 桌面 | ConnectModal / AcctModal / CommandPalette / Toasts | 38+22+20+10 |
| 移动 | 拆 `devices_screen.dart` / `settings_screen.dart` | 25 |
| 移动 | `host_screen.dart` / `account_screen.dart` | 24+12 |
| 移动 | `vanta_liquid_dock.dart` 动效对齐 | 0（手感） |

合计 **324 处**（桌面 263 + 移动 61）。Sidebar / WindowChrome 两个最大包已清零并在 `05-prompts.md` 里降级为「样板参照」。每一包在 `05-prompts.md` 里都有对应的任务提示词，可直接粘给模型。

---

## 6. 空壳预览：不装 Rust 也能看界面

界面与后端只通过 `window.__TAURI__` 通信，所以注入一个假实现就能在浏览器里跑真界面。

```bash
cd pc-tauri/ui-src
npm run preview:ui          # → http://127.0.0.1:5199/
```

地址栏加参数切场景（无需登录、无需连设备）：

| 参数 | 作用 | 例 |
| --- | --- | --- |
| `page` | `dashboard` / `devices` / `assist` / `workspace` / `files` / `settings` | `?page=workspace` |
| `theme` | `dark`（默认）/ `light` | `?theme=light` |
| `guest=1` | 未登录态（空列表、引导页） | `?page=devices&guest=1` |
| `offline=1` | 全部设备离线（空态与错误态） | `?page=dashboard&offline=1` |

假数据在 `pc-tauri/ui-src/src/dev/mock-tauri.ts`：五台设备、本机 PIN `482913`、账号 `张天淼`、单个远程会话、两组文件列表。生产构建时整个文件被摇树掉（`if (!import.meta.env.DEV || window.__TAURI__) return;`）。

静态截图在 `design/preview/`（1440×900，Edge headless 生成）。**注意：截图只是看稿，真实交互请开上面的地址。**

---

## 7. 交给别的 AI 时怎么用

1. 先粘 **提示词 0（系统提示词）** —— 建立项目认知与硬约束。
2. 再粘 **提示词 1（开工自检）** —— 让它自己跑门禁、读令牌文件，避免它凭想象编色值。
3. 然后按任务包粘 **提示词 3.x（桌面）** 或 **提示词 4.x（移动）**。
4. 收尾用 **提示词 5**，把兼容层删掉，恢复单一事实源。

要点：**每次只给一个任务包**。一次给五页，模型必然开始"自由发挥"，回来的是五种不同的圆角。

---

## 8. 判断交付是否合格（DoD）

1. `node design/tools/lint-tokens.mjs` 的计数**下降**，且目标文件归零。
2. `node design/tools/contrast.mjs` 全绿（改动令牌时必跑）。
3. 桌面端 `npx tsc --noEmit` 无输出，`npm run build` 成功。
4. 移动端 `flutter analyze` 无 warning。
5. 功能等价：文案、字段名、事件处理、store 访问与原文件逐项对齐（改造不削功能）。
6. 一屏一个 `PageHeader`、一个主按钮；空态给下一步动作；无键盘陷阱。

七种常见退化（`useEffect` 里改令牌、把卡片换成"更漂亮的卡片"、留半数字号、用 `rgba()` 调温、给按钮加发光、给标题加渐变文字、把列表塞回卡片）见 `05-prompts.md` 末尾表格，交接时一并给。
