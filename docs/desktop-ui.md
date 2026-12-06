# 桌面端新版界面（macOS 应用式 · 0.11.0）

0.8.0 起界面换成 macOS Sonoma 视觉：毛玻璃侧栏、14px 圆角无边框窗口、三色窗口圆点、
胶囊标签与底部弹出层，并内置石墨黑 / 冷白两套主题。**0.9.0 换成第二版设计稿**
（新的 `index.html` / `app.js` 整体替换，`app.css` 追加多会话标签样式）；**0.11.0 起去掉
「毛玻璃透壁纸」这种 Windows 混搭，窗口像真正的 mac 应用**（实色底、圆点移左上角、红黄绿
顺序、去渐变装饰，见文末第 5 节）。文件在 `pc-tauri/ui/`：

```
ui/index.html        页面结构（六个 page-view + 账号弹层 + 连接弹层）
ui/tailwind.css      Tailwind CLI 预编译产物，离线可用
ui/tailwind.src.css  Tailwind 源（改完样式用 npm run css 重新编译）
ui/tailwind.config.js
ui/app.css           设计系统：CSS 变量、卡片、按钮、主题（0.11.0 起窗口实色，无毛玻璃）
ui/app.js            全部接线逻辑
```

历史备份：0.7.0 的旧界面在 `out/ui-v0.7.0-backup/`（不入库）。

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
