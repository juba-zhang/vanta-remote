# 桌面端新版界面（macOS 应用式 · 0.12.0 React 重写）

0.8.0 起界面换成 macOS Sonoma 视觉：毛玻璃侧栏、14px 圆角无边框窗口、三色窗口圆点、
胶囊标签与底部弹出层，并内置石墨黑 / 冷白两套主题。**0.9.0 换成第二版设计稿**
（新的 `index.html` / `app.js` 整体替换）；**0.11.0 起去掉「毛玻璃透壁纸」这种 Windows
混搭，窗口像真正的 mac 应用**（实色底、圆点移左上角、红黄绿顺序、去渐变装饰，见第 5 节）；
**0.12.0 前端整体重写为 React + TypeScript + Tailwind**（见第 6 节），Rust 后端与 42 个命令
一个没动。源码在 `pc-tauri/ui-src/`，构建产物仍是 `pc-tauri/ui/`：

```
ui-src/index.html              Vite 入口（#root + /src/main.tsx）
ui-src/src/main.tsx            React 挂载
ui-src/src/App.tsx             窗口骨架：Sidebar + WindowChrome + 路由 + 弹层 + Toasts
ui-src/src/index.css           设计令牌（深/浅两套 CSS 变量）+ 基础样式
ui-src/src/lib/tauri.ts        window.__TAURI__ 封装（invoke / listen / 当前窗口）
ui-src/src/lib/store.ts        zustand 全局 store：账号/设备/会话/文件/设置/被控全部业务
ui-src/src/lib/types.ts        Rust 命令的结构类型
ui-src/src/pages/*.tsx         六个页面：总览 / 设备 / 远程协助 / 远程桌面 / 文件 / 设置
ui-src/src/components/*.tsx    窗口条 / 侧栏 / 命令面板 / 账号弹窗 / 连接弹窗 / 基础控件
ui-src/vite.config.ts          产物输出到 ../ui（fixed 文件名，file:// 直接可用）
```

历史备份：0.7.0 的旧界面在 `out/ui-v0.7.0-backup/`（不入库）；0.11.0 的 `ui/index.html` /
`ui/app.js` / `ui/app.css` 已被 0.12.0 构建产物覆盖，需要时从 tag `tauri-v0.11.0` 取。

## 0. 接线修正记录

新版界面由前端生成，最初有参数名与 Rust 命令签名不符，会静默失败，已修：

| 位置 | 问题 | 修正 |
|---|---|---|
| `ui/app.js`（0.8.0） | `invoke('disconnect')` 漏传必填 `reason`，被 `.catch(() => {})` 吞掉，Rust 侧实际没断 | `invoke('disconnect', { reason: '控制端主动断开' })` |
| `ui/app.js`（0.8.0） | `set_quality` 传 `{ bitrate, divisor }` | `{ bitrate: 24000000, drop: 1 }` / `{ bitrate: 8000000, drop: 2 }` |
| `ui/app.js`（0.9.0） | 第二版设计稿调用 `invoke('send_clip')`，后端没有这个命令 | 改成 `invoke('clip_set', { text })`（Rust：`clip_set(state, text)`，受 `allow_clipboard` 保护） |

`#wsSessionTabs`（多会话标签条）是 `#page-workspace` 这个 flex column 的直接子元素，样式里只加
`display:flex; gap:8px; overflow-x:auto; flex:0 0 auto`。若误加 `order` / `flex-basis:100%`，
它会被撑成整屏高（曾实测 982×720、把工具条和画布挤下去）。

## 0.1 主题

`applyTheme(light)` 切 `html.light-theme`，`toggleTheme()`（顶栏太阳/月亮按钮）与
`setTheme('dark'|'light')`（设置页两个按钮）都写 `localStorage['vanta.theme']`，启动时恢复。

## 1. 窗口控制接管

- 标题栏左侧三个圆点（0.11.0 起 mac 化：顺序 红/黄/绿，即 `btnClose`/`btnMin`/`btnMax`）：
  红 `close()`、黄 `minimize()`、绿 `toggle maximize/unmaximize`，走 `@tauri-apps/api` 的
  `getCurrentWindow()`（`data-tauri-drag-region` 负责拖拽标题栏与侧栏）
- 最大化后自动切换圆角（`html.window-max` 类），窗口尺寸 1280×820、最小 1120×720、无边框透明
- 权限在 `src-tauri/capabilities/default.json`：`allow-minimize` / `allow-maximize` /
  `allow-unmaximize` / `allow-is-maximized` / `allow-close` / `allow-start-dragging`

## 2. 账号与设备列表

| 界面位置 | 真实数据源 |
|---|---|
| 侧栏账号卡 / 顶栏头像 / 账号弹层 | `api_status`（用户名、UID、生效服务地址、剩余有效期） |
| 登录 / 注册弹窗 | `api_login` / `api_register`，成功后立刻拉设备 |
| 我的设备（含筛选、在线数） | `api_devices`，`online` 由服务端 90 秒心跳判定 |
| 设备卡上的延迟 | `device_ping`：真实发起一次 lookup 并测往返毫秒数（15 秒刷新一次） |
| 改名 / 删除 | `api_rename` / `api_delete` |
| 添加设备 | 弹窗输入设备码 → `api_lookup` 校验后直接连（同一账号免验证码，否则要求 6 位验证码） |
| 断线重连/在线判定 | 20 秒轮询设备列表，变化才重绘 |

「连接桌面」：`api_lookup` → 用设置里的中继地址 + 设备码 + 验证码调 `connect` → 切到工作区。

## 3. Canvas 接入真实画面

- `frame_seq` / `frame_data` / `frame_dims` 轮询，JPEG 帧 `createImageBitmap` 后等比绘制到
  `#remoteDesktopCanvas`（黑边居中，支持窗口缩放）
- 鼠标：`mousedown/mousemove/mouseup` → `send_touch(x,y,action)`，坐标按画布缩放换算回远端分辨率
- 键盘：可打印字符走 `send_text`，Enter/Esc/方向键/F1-F12 等走 `send_key`（Android keycode 表）
- 画质按钮：`set_quality`（高清 24Mbps/1 倍压缩 vs 流畅 8Mbps/2 倍）
- 高清截屏：画布 `toDataURL` → Rust `save_screenshot` 解码存到 `图片\VANTA\vanta-<ts>.png`
- 实时遥测：`net_stats` 返回 RTT（T_PING/T_PONG 4 秒一次）、fps、kbps

## 4. 文件传输与隐私黑屏

- 本地面板：`local_list`（真实列目录，双击进目录，发送按钮 → `file_push`）
- 远程面板：`file_list` → `vanta:files` 事件渲染，下载 → `file_pull`（保存到 `下载\VANTA`）
- 进度条：`transfer_status` 每 2 秒轮询，上传/下载各自的 `done/total` 字节数，实时算速度
- 隐私黑屏：按钮 → `privacy_set(on)` → 协议 `T_PRIVACY`(0x54, 1 字节) → 被控端把
  **物理屏幕亮度置 0**（画面照常采集传输）；断开连接时自动复位。
  Android 端实现在 `src/com/vanta/remote/host/PrivacyCurtain.java`（root 写 `settings`，
  记住原亮度并恢复），会话结束、服务停止都会还原。

## 已知限制

1. **中继一次性设备码**：服务端 `vanta.config` 里 `relay_otp '1'` 时，设备码用一次就作废，
   于是「我的设备 → 连接桌面」第一次能连、之后会提示「还没在中继登记」。
   要让设备列表随时可点，需要把服务端 `relay_otp` 改成 `0`（或在客户端提示时手动填被控端屏幕上的新码）。
2. 被控端版本要 ≥ 1.11（Java）/ 2.0.2（Flutter）才支持隐私黑屏指令；老版本会忽略该指令。
3. 旧 `vanta-pc.jar`（Java Swing 版）不在此次改造范围内，仍是老界面。

## 冒烟脚本

```
tools/account/ui-check.js        刷新后收集控制台错误 + 逐页截图 + 账号/文件/设置/弹窗体检
tools/account/ui-layout.js       样式表加载、计算样式、逐页越界/横向滚动、文字裁切
tools/account/ui-content.js      真实数据渲染（账号、设备、画布、设置回显、非法输入）
tools/account/ui-smoke.js        界面元素 / 账号绑定
tools/account/ui-visual.js       逐页截图 + 窗口最大化验证
tools/account/final-check.js     连接 → 画面 → 文件 → 断开
tools/account/canvas-debug.js    帧数据 / createImageBitmap 诊断
tools/account/privacy-quick.js   隐私黑屏开关（配合 adb 读亮度）
```

启动带调试端口：`$env:WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS='--remote-debugging-port=9250'`

## 5. 0.11.0 macOS 应用式改造（实色窗口）

来源：用户要把 PC 端做成「像 macos 的软件一样」。三件事一次做完：实色窗口底、
三色圆点 mac 化（标题栏左上角、红黄绿顺序）、去掉渐变装饰。

### 改了什么

| 位置 | 之前 | 之后 |
|---|---|---|
| `app.css` `:root` | `--window-bg` 等全是半透明 rgba，窗口靠 `backdrop-filter` 透出壁纸 | 实色——深色 `--window-bg #1e1e1e`、`--sidebar-bg #242428`、`--surface-1 #29292f`、`--surface-2 #333339`、`--surface-hover #3b3b42`；浅色 `#f2f2f7 / #e9e9ee / #ffffff / #ffffff / #ececf1`（侧栏比窗口底亮一档，代替磨砂层次） |
| `app.css` `.macos-window` / `.macos-sidebar` | `backdrop-filter: blur(36px) saturate(180%)`、`blur(28px)` | 全部删除（计算值 backdrop 为 `none`；透明与圆角仍靠窗口 transparent 配置实现） |
| `index.html` 圆点 | 在 `titlebar-right`，顺序 黄/绿/红，前面有条分隔线 | 移到 `titlebar-left`（内容区标题栏最左），mac 顺序 红/黄/绿；分隔线删除。**按钮 id 不变（`btnClose`/`btnMin`/`btnMax`），`app.js` 接线零改动** |
| `app.css` `.brand-logo` | `linear-gradient(135deg,#0a84ff,#0055d4)` | 纯色 `var(--accent-blue)` |
| `app.css` `.avatar-circle(-sm)` | `linear-gradient(135deg,#3b82f6,#6366f1)` | 纯色 `#8e8e93`（mac 系统灰） |
| `app.css` `.account-popover` | `--window-bg` + blur | `--surface-1` 实色 |
| `index.html` 侧栏版本串 | `Desktop · v0.10.1` | `Desktop · v0.11.0` |
| `tauri.conf.json` | 0.10.1 | 0.11.0（窗口配置本身无改动：1280×820 / 最小 1120×720 / decorations false / transparent） |

顺带删掉两个从未被引用的死变量：`--bg-wallpaper`、`--window-shadow`。
`.empty-grid-bg` 的点阵是画布空态装饰，保留。

### 验证（2026-12-06，装进 `D:\1ruanjian\VANTA` 后）

- CDP 断言（`out/_cdp0110.js`，端口 9250）：深色窗口 `rgb(30,30,30)`、backdrop `none`、
  侧栏 `rgb(36,36,40)`；圆点首元素 `btnClose`、红黄绿 `#ff5f57/#febc2e/#28c840`；
  logo `backgroundImage: none`；版本串 `Desktop · v0.11.0`；浅色窗口 `rgb(242,242,247)`；
  最大化后 `html.window-max` 出现、还原正常（id 没变所以绑定还在）
- 像素校验（`out/_v0110px.py`）：标题栏三颗 10px 圆点 x 272–321、y 23–32，间距 20px；
  深色主底整行采样 `(30,30,30)` 纯平无渐变；浅色白卡片 `(255,255,255)`、边框 `(184,185,187)`
- 截图：`out/v0110-{dashboard,devices,assist,workspace,files,settings,account-dark,dashboard-light,settings-light}.png`
  与真实窗口（含圆角投影）`out/v0110-window.png`

### 坑：本机火绒按目录拦 unsigned exe 拉起 WebView2

在 `pc-tauri/src-tauri/target/release/` 里直接跑新 exe 会在 `tauri-2.13.0/src/app.rs:1534`
panic：`Failed to setup app: ... os error 5 / 0x800700AA「请求的资源在使用中」/ 0x8000FFFF`
——host 进程活着但 webview 一个都拉不起来（僵而不死）。同款 exe 复制到 `D:\1ruanjian\VANTA\`
就完全正常（+0s 出标题、6 个 webview、零报错）；**NSIS 安装器同理**：从构建目录跑会被
无声杀掉（进程消失、无报错无落盘），复制到受信目录再 `/S /D=...` 就正常装完（EXIT=0，
注册表 0.9.0→0.11.0）。结论：本机验证一律先复制/安装进受信目录再跑。

## 6. 0.12.0 前端整体重写（React + TypeScript + Tailwind）

来源：用户要求「重构桌面端应用，可以使用任何语言，需要做的非常好看，功能需要齐全」。
后端（Rust 42 个命令、账号/连接/采集/传输全部逻辑）一行没动，只重写 `pc-tauri/ui`。

### 技术选型

| 项 | 选择 | 理由 |
|---|---|---|
| 框架 | React 18 + TypeScript（strict） | 组件化 + 类型约束，页面间状态复用方便 |
| 样式 | Tailwind 3 + CSS 变量令牌 | 设计系统集中在一处，深/浅两套主题只切 `html.light-theme` 一档 |
| 状态 | zustand 4 | 全局单 store，业务逻辑与 v0.11.0 的 `app.js` 一一对应迁移 |
| 图标 | lucide-react | 线性图标，1.6px 笔画，和 macOS 观感一致 |
| 构建 | Vite 5 | 产物仍输出到 `pc-tauri/ui/`，Tauri 的 `frontendDist` 不动 |

源码在 `pc-tauri/ui-src/`，产物在 `pc-tauri/ui/`（被 Tauri 打包）。`vite.config.ts` 把
入口固定成 `assets/app.js`、`base: './'`，Tauri 的 file 协议直接可用；`emptyOutDir` 保证
旧的 `app.js`/`app.css`/`index.html` 被清掉。

### 目录

```
pc-tauri/ui-src/src/
  main.tsx / App.tsx          启动、路由、全局快捷键、窗口样式同步
  index.css                   设计令牌（深/浅）、滚动条、圆角窗口、拖动区
  lib/tauri.ts                window.__TAURI__ 封装：invoke / listen / 窗口控制
  lib/types.ts                后端返回结构的 TS 类型
  lib/store.ts                zustand：全部业务动作（连接、文件、传输、设置、事件、轮询）
  components/WindowChrome.tsx 三色圆点、页面标题、⌘K、发起连接、主题、账号弹层
  components/Sidebar.tsx      导航、设备在线数、本机被控状态、设置入口
  components/CommandPalette.tsx  ⌘K 命令面板
  components/AcctModal.tsx    登录 / 注册
  components/ConnectModal.tsx 连接弹窗（我的设备 / 验证码直连）
  components/Toasts.tsx       右下角提示队列 + 隐私黑屏覆盖层
  components/ui.tsx           按钮、卡片、开关、分段控件、弹窗等基础件
  pages/                      Dashboard / Devices / Assist / Workspace / Files / Settings
```

### 功能对照（旧 → 新）

- **首页**：本机识别码与邀请码、被控服务开关与验证码、实时 fps、账号与配额、在线设备一键连接、
  快捷操作、最近活动日志（`vanta:log` 事件）
- **我的设备**：搜索 + 全部/在线/macOS/Linux 筛选；连接 / 改名 / 删除；LAN 地址与 ping 延时显示
- **远程协助**：对方控制本机（识别码 + 验证码 + 复制邀请）与控制对方（识别码 + 6 位验证码直连）
- **工作区**：多会话标签、canvas letterbox 帧循环、鼠标 33ms 节流、键位表（Enter/Backspace/Esc/
  Tab/Del/方向/Home/End/PgUp/PgDn/Ins/F1-F12）、Ctrl+Alt+Del、画质切换、截图、隐私黑屏、
  声音、全屏、fps/kbps/时长 HUD
- **文件**：本地面板 `local_list` 与远程面板 `file_list` 双栏，发文件 `file_push`、收文件
  `file_pull`，2 秒轮询 `transfer_status` 算速度与进度
- **设置**：被控服务（开关/固定验证码/自定义 PIN/剪贴板/键鼠注入/整段文本/端口）、网络与中继
  （relayHost/relayPort/relayTls）、体验（画质/快捷键/防休眠）、启动与登录（autoStart/autoHost）、
  关于（版本/配置路径/项目主页）

### 新增能力

1. **⌘K / Ctrl+K 命令面板**：跳页、连在线设备、切主题、开关被控、复制 UID、退出登录
2. **活动日志**：`vanta:log` 实时入列（最多 60 条），首页可回看
3. **设置页补全**：v0.11.0 只暴露了 5 项，现在把 `Settings` 的 13 个字段全部可改
4. **会话内快捷键**：Ctrl+Alt+1/2 切画质、Ctrl+Alt+D 断开（受 `settings.hotkeys` 控制）
5. **修掉旧版快速连接 bug**：`index.html` 的「立即连接」引用了不存在的 `handleQuickConnect()`，
   现在走 `ConnectModal` 统一入口

### 接口兼容性

- 命令名与参数键不变（camelCase 映射 `deviceId`/`relayCode`/`settings` 等），事件同 9 路；
  `window.__TAURI__`（`withGlobalTauri`）继续使用，不引入 `@tauri-apps/api` 依赖
- 后端 `api_lookup` 失败时旧版用 `window.prompt` 重试验证码——WebView2 不支持 `prompt`，
  新版改为回到连接弹窗提示「校验未通过，请向对方确认最新的 6 位验证码」

### 构建

```powershell
cd pc-tauri/ui-src; npm install          # 首次
npm run build                            # tsc --noEmit + vite build → ../ui
cd ..; $env:PATH='D:\1ruanjian\vanta-dev\cargo\bin;'+$env:PATH
$env:RUSTUP_HOME='D:\1ruanjian\vanta-dev\rustup'; $env:CARGO_HOME='D:\1ruanjian\vanta-dev\cargo'
npx @tauri-apps/cli@^2 build             # → target/release + bundle/nsis
```

### 验证（2026-12-06）

- `tsc --noEmit` 零错误；`vite build` 1594 modules，`assets/app.js` 251.57 KB（gzip 76.35 KB）、
  `assets/index.css` 26.99 KB
- CDP 冒烟（`tools/account/ui-smoke.js`，端口 9251）：逐页截图 dashboard / devices / assist /
  workspace / files / settings / palette / connect-modal / acct-modal / light，读取
  `window.__VANTA_STORE__` 状态断言页面、登录态、设备数、设置回显，并收集控制台异常
- 深/浅主题、窗口最大化去圆角、拖动区、toast 在真窗口里逐项过

### 坑

1. **PowerShell 写 JSON 会带 BOM**：`Set-Content -Encoding UTF8`（PS 5.1）写入 BOM，Rust 的
   serde 解析 `tauri.conf.json` 直接报 `expected value at line 1 column 1`。改配置一律用
   `[System.IO.File]::WriteAllText($p, $t, (New-Object System.Text.UTF8Encoding($false)))`。
2. **cargo 必须在 PATH**：`npx @tauri-apps/cli build` 找不到 `cargo metadata` 时先
   `$env:PATH='D:\1ruanjian\vanta-dev\cargo\bin;'+$env:PATH`，并设 `RUSTUP_HOME`/`CARGO_HOME`。
3. **本机火绒仍按目录拦 unsigned exe**（同 0.11.0 第 5 节）：验证必须安装/复制进
   `D:\1ruanjian\VANTA` 再跑。

## 0.12.3 主题切换圆形扩散动效

点侧栏账号菜单里的「切换到浅色/深色外观」时，新主题从鼠标位置向外扩散成一个圆，800ms 铺满全屏。

| 文件 | 改动 |
| --- | --- |
| `pc-tauri/ui-src/src/lib/theme-transition.ts`（新增） | 零依赖；`supportsViewTransition()`、`prefersReducedMotion()`、`revealAtOrigin(x, y, applyTheme, options)`：不支持 `startViewTransition` 或 `prefers-reduced-motion: reduce` 时直接 `applyTheme()`；否则 `document.startViewTransition(applyTheme)` → `await transition.ready` → `document.documentElement.animate` 设 `clipPath` 从 `circle(14px at x y)` 到 `circle(radius at x y)`（`radius = hypot(max(x, innerWidth-x), max(y, innerHeight-y)) * 1.08`），800ms、`cubic-bezier(0.25,1,0.4,1)`、`fill: 'both'`、`pseudoElement: '::view-transition-new(root)'` |
| `pc-tauri/ui-src/src/index.css` | 末尾追加 `::view-transition-old/new(root)` 关掉默认交叉淡入（animation none / mix-blend-mode normal）、old z-index 1、new z-index 2 + will-change clip-path，以及 `.vanta-theme-toggle:active` 90ms scale(0.965) 按下反馈 |
| `pc-tauri/ui-src/src/lib/store.ts` | import `revealAtOrigin`；`Store` 接口加 `toggleThemeAt: (x, y) => Promise<void>`；实现里写 localStorage、`await revealAtOrigin(x, y, () => { classList.toggle('light-theme', ...); set({theme: next}) })`、结束后 toast；原 `toggleTheme` 保留给命令面板 |
| `pc-tauri/ui-src/src/components/Sidebar.tsx` | 账号菜单主题项改用 `toggleThemeAt(e.clientX, e.clientY)` 并加 `vanta-theme-toggle` 类名 |
| 版本 | `pc-tauri/package.json` / `ui-src/package.json` / `src-tauri/tauri.conf.json` / `src-tauri/Cargo.toml` → 0.12.3 |

验证：`npx tsc --noEmit` 无输出 exit 0；`npm run build` 成功（`assets/index.css` 42.76 kB、`assets/app.js` 279.53 kB）；`node design/tools/lint-tokens.mjs` 0 违规、`node design/tools/contrast.mjs` 全通过。WebView2 < 111 无该 API 时自动退回瞬时切换。

## 0.12.4 主题切换按钮移到顶栏右上角

与安卓端对齐：主题切换从侧栏底部账号菜单挪到顶部工具栏右侧（通知铃铛与「发起连接」之间），图标按钮 32×32（太阳=当前深色、月亮=当前浅色），点击仍用 0.12.3 的 `toggleThemeAt(e.clientX, e.clientY)` 做圆形扩散。

| 文件 | 改动 |
| --- | --- |
| `pc-tauri/ui-src/src/components/Toolbar.tsx` | 引入 `Moon`/`Sun`，取 `theme`/`toggleThemeAt`，在通知按钮后、分隔线前加主题按钮（`title`/`aria-label` 为「切换到浅色/深色外观」，`vanta-theme-toggle` 类） |
| `pc-tauri/ui-src/src/components/Sidebar.tsx` | 账号菜单里的「切换到浅色/深色外观」整项删除；去掉 `Moon`/`Sun` 导入与 `theme`/`toggleThemeAt` 取值 |
| 版本 | `pc-tauri/package.json`、`ui-src/package.json`、`src-tauri/tauri.conf.json`、`src-tauri/Cargo.toml` → 0.12.4 |

验证：`npx tsc --noEmit` 无输出、`npm run build` 成功（`assets/app.js` 279.61 kB、`assets/index.css` 42.76 kB）；`node design/tools/lint-tokens.mjs` 0 违规；发版后 `tools/publish.ps1 -Target tauri` 自动静默安装，本机 `D:\1ruanjian\VANTA\vanta-desktop.exe` ProductVersion 变为 0.12.4。

## 0.12.5 顶栏用主题按钮替换搜索框

0.12.4 把主题按钮插在铃铛与发起连接之间，用户要求「移除搜索设备与命令，换成切换颜色」：删掉顶栏的「搜索设备与命令 ⌘ K」大搜索框，主题切换按钮放到原搜索框的位置（顶栏右侧第一个图标按钮，顺序：主题 → 刷新 → 活动记录 → | → 发起连接）。命令面板本身与 `⌘K` 快捷键保留。

| 文件 | 改动 |
| --- | --- |
| `pc-tauri/ui-src/src/components/Toolbar.tsx` | 删除搜索结果按钮（`setPalette(true)`、`Search` 图标、`data-testid="tb-search"`、232px 搜索框与 ⌘K 提示），原位置换成 `vanta-theme-toggle` 主题按钮；去掉 `setPalette`/`Search` 引用 |
| 版本 | `pc-tauri/package.json`、`ui-src/package.json`、`src-tauri/tauri.conf.json`、`src-tauri/Cargo.toml` → 0.12.5 |

验证：`npx tsc --noEmit` 无输出、`npm run build` 成功（`assets/app.js` 279.09 kB、`assets/index.css` 42.68 kB）；`lint-tokens` 0 违规。

## 0.12.6 标题栏主题按钮、去鼠标焦点框、窄窗口 Hero 不溢出

按 `D:\deepseek\VANTA\VANTA-UI\交接文档.md` 一次改三项：

| 编号 | 问题 | 文件 | 改动 |
| --- | --- | --- | --- |
| A | 主题按钮在工具栏，标题栏留着 ⌘ K | `components/WindowChrome.tsx`、`components/Toolbar.tsx` | 标题栏删掉 ⌘ K 按钮（连同 `setPalette` 引用），原 `pr-[146px]` 容器内放主题按钮（28×28、`rounded-[8px]`、`hover:bg-fill1`、`vanta-theme-toggle`、`data-testid="titlebar-theme-toggle"`、`toggleThemeAt(e.clientX,e.clientY)`、浅色 Moon 深色 Sun 16px）；容器加 `onMouseDown` 阻止冒泡（点按钮不拖窗口）。Toolbar 删掉主题按钮及 theme/toggleThemeAt 取值、Moon/Sun import，右侧变为 刷新 → 活动记录 → 分隔线 → 发起连接。命令面板、Ctrl/Cmd+K、Dashboard「命令面板」行保留 |
| B | 鼠标点过按钮后留一圈蓝色焦点框 | `index.css`、`main.tsx` | 原 `:focus-visible` + light-theme 规则替换为 `:focus { outline:none }` + `html.kbd-nav :focus-visible { outline:2px solid var(--sys-accent); outline-offset:2px }`；`main.tsx` 增加全局捕获监听：keydown Tab 时给 `html` 加 `kbd-nav`，pointerdown 时移除 |
| C | 设备页选中设备大卡底部按钮在窄窗口被挤出卡片 | `pages/Devices.tsx` | 左侧预览 `w-[492px]` → `w-[320px] shrink-0 lg:w-[380px] xl:w-[492px]`；底部动作行加 `flex-wrap`；状态文字加 `hidden lg:inline` |
| 版本 | 四处版本号 0.12.6 | `pc-tauri/package.json`、`ui-src/package.json`、`src-tauri/tauri.conf.json`、`src-tauri/Cargo.toml` | `Read-VersionFrom` 取自 `tauri.conf.json` |

验证：`npx tsc --noEmit` exit 0 无输出；`npm run build` 成功（`assets/app.js` 279.08 kB、`assets/index.css` 42.67 kB、`assets/app.js` gzip 83.94 kB）；`lint-tokens` 0 违规；`contrast` 全部通过。



## 0.12.7 PC 端卡顿优化（解码延迟 / 取帧 IPC / 被控端 H.264）

用户反馈「优化pc端性能，为什么那么卡」。定位到三条卡顿来源并逐个修掉：

| 来源 | 问题 | 改动 |
| --- | --- | --- |
| 控制端解码延迟 | 控制端用 ffmpeg 子进程把 H.264/H.265 解成 JPEG，ffmpeg 默认按 CPU 核数开帧级解码线程，实测 1080p30 流平均延迟 485ms、p50 500ms | `pc-tauri/src-tauri/src/ffmpeg.rs`：解码命令在 `-i` 之前加输入选项 `-threads 1`（必须在输入侧，放输出侧无效）。实测 p50 2.3ms / p90 35.8ms，单线程吞吐仍 351fps；`-fflags +nobuffer` 反而更差（1467ms），未采用 |
| 控制端取帧与绘制 | 每帧两次 IPC（`frame_seq` + `frame_data`）+ 每帧 `getBoundingClientRect`/`getContext` 强制同步布局 + `imageSmoothingQuality='high'` 缩放 + 视频上叠三处 `backdrop-filter` 毛玻璃 | `src/session.rs` 新增 `frame_poll(since) -> [seq u64 LE][jpeg]`，`src/main.rs` 注册 `frame_poll` 命令；`pc-tauri/ui-src/src/pages/Workspace.tsx` 改为单次 `invoke('frame_poll')`，rAF 里 `await` 完后才排下一帧（自带背压）；改 `ResizeObserver` 缓存画布尺寸与 ctx、`imageSmoothingQuality='medium'`；三处叠层去掉 `backdrop-blur-mat` |
| 控制端每帧 syscall | `link.rs` 的 `Out::frame` 每帧 `try_clone()` 复制一次 socket 句柄再写 | 去掉 `try_clone()`，直接 `write_all` + `flush` |
| PC 被控端画质 | PC 当被控端时 gdigrab 采集后直传 JPEG（12fps ~19Mbps），画面糊、流量大 | `pc-tauri/src-tauri/src/host.rs`：`capture_once` 先走 `capture_h264`（gdigrab 30fps → libx264 `-preset ultrafast -tune zerolatency -pix_fmt yuv420p`、`-g 30 -keyint_min 30 -sc_threshold 0`、`-x264-params repeat-headers=1:aud=1`、码率 0.5–30Mbps），`read_h264` 按 AUD（NAL 9）切 AU、先发一次 `T_VIDEO_CONFIG`（SPS/PPS 均带 4 字节起始码）再发 `T_VIDEO_DATA`（`pts i64 + key i32 + AU`）；一帧都没推出才回退原 `capture_jpeg`。`-tune zerolatency` 会把每帧切成 4 个 slice NAL，所以必须按 AUD 切 AU 而不是遇 VCL 结束 |

验证：`cargo check --release` 通过；新增单元测试 `host::tests::read_h264_splits_access_units_by_aud`（用 `out/cap_test.h264` 2s 实测样本，本地 TCP 收帧断言 `configs=1 frames=60 keys=2`）`cargo test --release` 通过；`npm run typecheck` 通过；`npm run build` 成功（`assets/app.js` 279.35 kB、`assets/index.css` 42.67 kB）；`lint-tokens` 0 违规、`contrast` 全部通过。

## 0.12.8 修复启动后界面无响应（阻塞命令占用主线程）

用户反馈「刚启动软件就会无响应，操作不了软件」。根因：Tauri 同步 `#[tauri::command]` 在 WebView 主线程上执行，而启动时前端会同步调用 `api_status` / `refreshAccount`（`api_devices`）/ `refreshDevicesIfIdle`（`host_status`）等会走网络的命令；账号服务不可达时每个 HTTP 请求要等 30 秒以上（默认 15 秒超时 × 两个 base），期间整个窗口消息循环被卡死，Windows 显示「未响应」。

| 改动 | 位置 |
| --- | --- |
| 35 个会做网络/磁盘/等待的 Tauri 命令改为 `#[tauri::command(async)]`（在 tokio 线程池执行，不阻塞主线程）：connect、probe_lan、disconnect、send_touch、send_key、send_text、set_quality、set_codec、set_audio、frame_seq、frame_dims、frame_data、frame_poll、decode_info、clip_set、clip_get、file_list、file_pull、host_toggle、host_disconnect_all、host_status、is_connected、全部 `api_*`、privacy_set、net_stats、transfer_status、device_ping、save_screenshot、local_list；仅保留 `vanta_version`、`pick_file`、`settings_get`、`settings_save`、`open_url` 等极快命令为同步 | `pc-tauri/src-tauri/src/main.rs` |
| HTTP 客户端连接超时 2 秒、总超时 15→5 秒，账号服务不可达时最多卡 10 秒且不再阻塞 UI | `pc-tauri/src-tauri/src/api.rs`（`TIMEOUT_SECS = 5`、`connect_timeout(2s)`） |
| async 命令并发执行不保证到达顺序，新增 `sessionInvoke` 串行队列，所有会话操作按调用顺序串行（触摸按下/抬起、按键、文本、连接/断开、画质/声音设置） | `pc-tauri/ui-src/src/lib/tauri.ts`、`store.ts`、`pages/Workspace.tsx` |
| `refreshAccount` 不再 `await refreshDevices()` 阻塞启动，改为后台跑设备刷新后接延迟探测 | `pc-tauri/ui-src/src/lib/store.ts` |

验证：release 构建（`vanta-desktop.exe`）启动后 0–38 秒每 2 秒采样 `Responding=True`、主窗口 `IsHungAppWindow=0`；UI Automation 读 WebView2 树确认页面已完整渲染（侧栏 6 项 + 设备页 78 个节点）；`npm run typecheck` / `npm run build` 通过；`cargo check --release` 通过；`lint-tokens` 0 违规、`contrast` 全部通过。

## 0.12.9 修复窗口控制三按钮没反应（最小化 / 最大化 / 关闭）

用户反馈标题栏右上角三个窗口控制按钮都没反应。根因：标题栏 `<header onMouseDown={startDrag}>` 在 mousedown 时调用 `startDragging()` 进入 Windows 系统移动循环（`WM_NCLBUTTONDOWN` + `HTCAPTION`），鼠标释放被该循环吞掉，按钮的 `click` 事件从不触发；主题按钮因为有外层 `onMouseDown={stopPropagation}` 所以不受影响，三个窗口按钮没有阻止冒泡。

改动（`pc-tauri/ui-src/src/components/WindowChrome.tsx`）：
- `WindowsControls` 外层容器与每个按钮都 `onMouseDown={(e) => e.stopPropagation()}`，并给按钮补 `type="button"`；
- `startDrag` 内再加保护 `if ((e.target as HTMLElement).closest('button')) return;`，点击任何按钮都不再触发窗口拖动。

验证：release 构建用真实鼠标消息逐一点击三个按钮——最小化后 `IsIconic=True`；还原后点最大化窗口 `IsZoomed=True`、rect 从 (320,130,1616,959) 变为 (-8,-8,1928,1088)；点关闭后进程退出。`npm run typecheck` / `npm run build`、`lint-tokens`、`contrast` 通过。

## 0.13.0 关闭窗口先询问是否隐藏到系统托盘

用户要求：PC 端点击关闭不要直接退出，先询问是否隐藏到系统托盘。

| 改动 | 位置 |
| --- | --- |
| 拦截窗口关闭：`CloseRequested` 若未处于真正退出流程（`QUITTING` 原子标志），`api.prevent_close()` 并向前端 `emit("vanta:close-requested")` | `pc-tauri/src-tauri/src/main.rs` |
| 系统托盘：Cargo 启用 tauri `tray-icon` feature；setup 里 `TrayIconBuilder`（图标取 `default_window_icon`，tooltip「VANTA 远程」），菜单「显示主界面 / 退出 VANTA」，左键单击托盘图标恢复主窗口（show + unminimize + set_focus）；托盘菜单退出置 `QUITTING=true` 后 `app.exit(0)` | `pc-tauri/src-tauri/src/main.rs`、`pc-tauri/src-tauri/Cargo.toml` |
| 新命令 `hide_to_tray`（`get_webview_window("main").hide()`）与 `quit_app`（置 `QUITTING` 后 `app.exit(0)`） | `pc-tauri/src-tauri/src/main.rs` |
| 前端关闭询问弹窗：标题「隐藏到系统托盘？」，三个按钮「隐藏到系统托盘」（调 `hide_to_tray`）/「退出程序」（调 `quit_app`）/「取消」（关闭弹窗） | 新建 `pc-tauri/ui-src/src/components/ClosePrompt.tsx` |
| App.tsx 监听 `vanta:close-requested` 事件打开询问弹窗 | `pc-tauri/ui-src/src/App.tsx` |

验证：release 构建后真实鼠标点击标题栏「关闭」→ 进程存活且弹窗出现「隐藏到系统托盘？」；点「隐藏到系统托盘」→ 主窗口 `IsWindowVisible=0`、进程存活；点任务栏溢出面板里的托盘图标「VANTA 远程」→ 主窗口恢复可见；再次关闭 → 点「退出程序」→ 进程退出。前端 `npm run build`、`cargo build --release`、`lint-tokens`、`contrast` 均通过。
