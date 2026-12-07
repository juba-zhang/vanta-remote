# VANTA

安卓手机之间互相远程控制，也支持 **PC 与手机互控**。一个 APK 两种角色（被控端需 root、控制端免 root），外加一个 Tauri 桌面客户端。支持局域网直连与公网 TLS 中继。

> 目前维护的只有两端：**桌面端 0.12.0（Tauri，React 前端）** 与 **安卓端 2.4.11（Flutter 界面 + Kotlin 原生层）**，版本号互不要求一致。
> 安卓端原生层（会话、编解码、root 注入、账号、UI Activity）已从 Java 整体迁移到 **Kotlin**：`src/` 下 0 个 `.java`、39 个 `.kt`。
> 纯 Java 的安卓界面版（`android-v1.11`）与纯 Java 桌面版（`pc-v2.5`，含 Win7 包）**已停止维护**，只保留历史安装包与源码作存档，不再发新版本。

**下载**：[桌面端 Tauri 0.12.0](https://github.com/juba-zhang/vanta-remote/releases/tag/tauri-v0.12.0) · [安卓端 2.4.11（Flutter + Kotlin）](https://github.com/juba-zhang/vanta-remote/releases/tag/android-v2.4.11)

<sub>存档（不再更新）：[Java 安卓版 1.11](https://github.com/juba-zhang/vanta-remote/releases/tag/android-v1.11) · [Java 桌面版 / Win7 2.5](https://github.com/juba-zhang/vanta-remote/releases/tag/pc-v2.5)</sub>

<p align="center">
  <img src="docs/screenshots/106-tauri0120-dashboard.png" width="49%" alt="桌面端 · 首页（0.12.0 React 重写）">
  <img src="docs/screenshots/107-tauri0120-devices.png" width="49%" alt="桌面端 · 我的设备">
  <img src="docs/screenshots/108-tauri0120-workspace.png" width="49%" alt="桌面端 · 多会话工作区">
  <img src="docs/screenshots/109-tauri0120-assist.png" width="49%" alt="桌面端 · 远程协助">
  <img src="docs/screenshots/110-tauri0120-settings.png" width="49%" alt="桌面端 · 设置">
  <img src="docs/screenshots/111-tauri0120-light.png" width="49%" alt="桌面端 · 浅色主题">
</p>

<p align="center">
  <img src="docs/screenshots/21-flutter-dock-home.png" width="24%" alt="安卓端 · 首页 + 液态玻璃导航">
  <img src="docs/screenshots/23-flutter-dock-devices.png" width="24%" alt="安卓端 · 我的设备">
  <img src="docs/screenshots/24-flutter-dock-profile.png" width="24%" alt="安卓端 · 我的">
  <img src="docs/screenshots/22-flutter-dock-settings.png" width="24%" alt="安卓端 · 偏好设置">
</p>

<sub>安卓端 2.3.8 起底部导航为单层液态玻璃 Dock（按住拖动时镜片把那一格放大，松手吸附），2.4.0 收敛成三格（控制 / 设备 / 我的），设置搬到了「我的」页右上角的齿轮按钮里；2.4.1 起设置页不再重复显示账号卡；2.4.2 起切 Tab、进设置页、开原生界面都有过场动画（Tab 交叉淡入 + 侧滑，原生界面淡入淡出）；2.4.3 起「我的 → 管理」不再是原生 Activity，账号页也搬进 Flutter（`lib/account_screen.dart`），登录注册、设备列表、改名删除、被控开关全在一个页面里完成；2.4.5 起背景改成 iOS 那种纯色（深色纯黑、浅色 `#F2F2F7`），原来铺在页面底下的蓝紫柔光层已去掉；2.4.6 去掉了 Dock 上跟随手指位置的白色径向高光（按下仍有胶囊缩放反馈，只是不再在按点打光）；2.4.7 重做 Dock 玻璃的高光边与内阴影权重、底色收成中性灰（不再泛蓝）；2.4.8 删掉了设置页最后一个「切换至原生经典诊断界面 (v1.11)」按钮，Java 时代的原生首页 `MainActivity` 随之整文件删除（控制/被控/账号三个原生页仍保留）；2.4.9 把首页遥测条里的「高级被控 → 配置」那格挪进了设置页顶部（首页只剩在线节点与硬件解码两格，设置页入口卡会显示被控服务是否在跑）；2.4.10 取消了 Dock 玻璃那层镜面反光（栏体上半部那条横贯的亮弧、选中块顶部的亮带都删了），只留竖向明暗与 1px 描边；2.4.11 把「高级被控」页里的传输方式选择器（自动/局域网/中继）挪到了首页「允许控制本机」卡片里，高级被控页只剩端口、中继地址、TLS、设备码（卡片改名「网络与端口」）；2.4.4 起首页「高级被控 → 配置」也不再跳原生 `HostActivity`，被控端整页用 Flutter 重写（`lib/host_screen.dart`），root 检测、PIN/有效期、传输方式、中继与 TLS、日志、接收文件都在同一页；`uiautomator` 抓不到 Flutter 控件树，故直接截图存档；`docs/screenshots/30`–`35` 是上一代 Java 界面，仅存档。</sub>

<sub>桌面端 0.9.0 按 macOS Sonoma 风格重做，0.10.x 补齐局域网/中继自动选路与账号服务；0.11.0 起窗口像真正的 mac 应用：整窗换成实色底（深 `#1e1e1e` / 浅 `#f2f2f7`，不再透出桌面壁纸），三色圆点移到左上角并改成 macOS 顺序（红=关闭、黄=最小化、绿=缩放），logo 与头像上的蓝紫渐变装饰全部去掉、头像换成系统灰纯色；侧栏比窗口底亮一档、右缘发丝线分隔，代替原来的磨砂层次。0.12.0 把前端从手写 HTML/CSS/JS 整体重写成 React + TypeScript + Tailwind：新增 ⌘K 命令面板、活动日志、会话内画质与断开快捷键，设置页把后端 13 项配置全部暴露，视觉重做一套更克制的中性色设计系统（深石墨 / 冷白两套令牌），Rust 后端 42 个命令与全部协议逻辑零改动。</sub>

## 特性

| | |
|---|---|
| 画面 | 被控端硬件编码（H.264 / H.265）→ 控制端解码，画质 6 档实时可调，自动回退 |
| 控制 | 多点触摸、返回/主页/最近、文字输入、中文粘贴 |
| 音频 | 被控端系统声音（REMOTE_SUBMIX）→ AAC → 控制端播放，可随时开关 |
| 文件 | 双向：控制端推送文件到被控端；控制端浏览被控端目录并下载 |
| 连接 | **自动选路**：被控端局域网监听与中继登记同时常开，控制端逐个股探 `lan_ips`（1.5 秒），通就直连、不通自动切中继；局域网直连 PIN 鉴权，公网中继 TLS 1.2 + 设备码 |
| 安全 | PIN 可自定义 + 有效期、单控制端、前台常驻通知、中继证书指纹固定、被控端强制 root |
| PC 端 | 内置 ffmpeg 解 H.264/H.265（无 ffmpeg 自动回退 JPEG）；界面 0.12.0 起为 **React + TypeScript + Tailwind** 重写，实色 mac 应用式窗口（左上角红黄绿圆点、可拖拽标题栏）+ 深石墨/冷白两套主题 + ⌘K 命令面板；安装包按 `Windows-Tauri`、`安卓-Flutter` 分类归档到 `D:\deepseek\VANTA\VANTA-安装包`（`Windows-Java`、`Windows 7`、`安卓-Java` 为历史存档） |
| 界面 | 手机端按《VANTA Flutter Android 仿 iOS》设计：深/浅双主题（`#000` 底 + `#222` 卡片 / `#F4F5F8` 底 + 白卡）、底部胶囊标签栏、圆角分组卡片、渐变 Hero 卡、底部弹出连接面板，系统字体、等宽数字、触控目标 ≥48dp |

### 手机端界面（Flutter · iOS 风格）

- **底部胶囊标签栏**：首页 / 设备 / 传输 / 设置，深色与浅色两套主题可切换
- **首页**：渐变 Hero 卡 + 两张入口卡（开始远程控制 / 被控模式，后者标「需 root」）+「设备状态」指标卡 + 最近连接
- **设备**：添加设备（IP / 设备码）、开启被控模式、账号设备列表
- **传输**：发送文件、浏览远程文件、传输任务列表
- **设置**：账号与设备同步入口 + 偏好设置

界面全部在 `flutter_app/lib/main.dart`；被控端与主控会话是**原生 Activity**（视频帧不跨 MethodChannel 传），点入口后经 `vanta/native` 拉起，那部分是 `src/com/vanta/remote/` 的 **Kotlin** 代码（`ui/ControllerActivity.kt`、`host/HostService.kt` 等，40 个文件）。
构建与踩坑记录见 `docs/flutter-ui.md`；`docs/screenshots/` 的 `30`–`35` 是上一代纯 Java 界面，仅作存档。

## 安装包分类归档

构建成功后，新安装包会自动归档至 `D:\deepseek\VANTA\VANTA-安装包`，当前维护的只有 `Windows-Tauri` 与 `安卓-Flutter` 两个目录；`Windows-Java`、`Windows 7`、`安卓-Java` 是历史存档目录，不会再新增文件。原始构建产物保留在 `out/` 或各构建输出目录；归档会校验 SHA-256，同名不同内容时会加 hash 后缀保存。

- Android Flutter：Gradle `assembleRelease` 后自动归档。
- Tauri：从 `pc-tauri/` 运行 `npm run build:archive`；普通 `npm run build` 只构建。
- 手动补扫：`tools/archive-all-installers.ps1`。
- 可设置 `VANTA_INSTALLERS_DIR` 覆盖默认归档根目录。
- 改过 `tools/*.ps1` 后跑一次 `tools/check-ps1-bom.ps1`：Windows PowerShell 5.1 读无 BOM 的 UTF-8 中文脚本会按 GBK 解析而报「字符串缺少终止符」，很多编辑器保存时会丢 BOM。

## 快速开始

1. 下载 APK：[**Releases → 安卓端 2.4.11**](https://github.com/juba-zhang/vanta-remote/releases/tag/android-v2.4.11)，两台手机都安装（Android 7.0+）。
2. **被控端**：打开 App → 底部「设备」→ 开启被控模式 → 允许 root 授权（KernelSU / Magisk）→ 点「启动被控服务」，记下屏幕上的大号 PIN。
3. **控制端**：在「首页」点「开始远程控制」→ 填被控端局域网 IP / 端口 / PIN → 点「连接」。

跨网时把被控端切到「公网中继」：填中继地址、端口、设备码；控制端填同样的三项 + PIN。

### 桌面端（可选）

装 Tauri 版即可（需要 Windows 10+ 与 WebView2）：

- 下载 [`VANTA-Tauri-0.12.0-Setup.exe`](https://github.com/juba-zhang/vanta-remote/releases/tag/tauri-v0.12.0) 双击安装；`/S` 可静默安装。
- 控制手机：「我的设备」里点账号设备直接连，或在「远程协助」页填对方 24 位设备识别码 + 6 位验证码。
- 被手机控制：「远程协助」页点「开启本机被控服务」，把本机识别码与 6 位验证码发给手机端即可。

> 旧的纯 Java 桌面端（含 Win7 包）**已停止维护**：安装包在 [`pc-v2.5`](https://github.com/juba-zhang/vanta-remote/releases/tag/pc-v2.5)，源码在 `pc/`，仅作存档，不再修 bug 也不再发版。


## 桌面端（Tauri 版，推荐）

`pc-tauri/` 是用 Tauri（Rust + Web 前端）写的桌面客户端，0.9.0 起界面按 macOS Sonoma 风格重做，0.10.0 接入局域网/中继自动选路，0.10.1 把选路改成「lookup 实时地址 + 800ms 探测 + 顶栏通道标签」，0.11.0 把窗口做成实色 mac 应用观感（实色底、左上角红黄绿圆点、去渐变装饰），0.12.0 前端整体重写为 React + TypeScript + Tailwind（Rust 后端未动）：

| 项 | 说明 |
|---|---|
| 技术栈 | Rust 负责协议/解码/中继，React 18 + TypeScript + Tailwind 负责界面；WebView2 渲染 |
| 安装包 | `VANTA-Tauri-0.12.0-Setup.exe`（NSIS，约 30 MB，内嵌 ffmpeg） |
| 主程序 | `vanta-desktop.exe`（无需安装 JDK） |
| 页面 | 首页仪表盘 / 我的设备 / 远程协助 / 远程控制工作区 / 文件传输 / 设置 |
| 连接 | 局域网直连 + 公网中继（TLS 1.2、证书指纹 TOFU、设备码配对） |
| 画面 | ffmpeg 解 H.264/H.265（找不到 ffmpeg 自动回退 JPEG 直传） |
| 文件 | 浏览被控端目录、下载到 `%USERPROFILE%\Downloads\VANTA`、推送本机文件 |
| 其它 | ⌘K 命令面板、活动日志、触摸/键盘注入、剪贴板读写、画质切换、编码切换、隐私黑屏、心跳保活 |
| 被控端 | PC 也能被手机控制：「远程协助」页开启本机被控服务后监听端口并生成 6 位验证码，ffmpeg gdigrab 采集桌面推 JPEG 帧，手机端的触摸/按键映射为 Windows 鼠标键盘（SendInput） |

构建与调试命令见下面的[构建](#构建)一节。

## 已停止维护的版本

纯 Java 的两端自 2026-12 起停止维护：代码留在仓库里作存档，不再修 bug、不再发版。

| 版本 | 最后发布 | 说明 |
|---|---|---|
| 安卓 Java 界面版 | [`android-v1.11`](https://github.com/juba-zhang/vanta-remote/releases/tag/android-v1.11) | 自绘 UI + 手工 `build.ps1`（无 Gradle / AndroidX）；**`main` 分支的 `src/` 已在 2.2.0 迁移成 Kotlin**，Java 源码请从该 tag 检出 |
| 桌面 Java 版 | [`pc-v2.5`](https://github.com/juba-zhang/vanta-remote/releases/tag/pc-v2.5) | `pc/`，JDK 8 即可运行 |
| Windows 7 包 | [`pc-v2.5`](https://github.com/juba-zhang/vanta-remote/releases/tag/pc-v2.5) | `VANTA-PC-2.5-win7-{full,lite}.zip`，内含 JRE 8，解压双击 `VANTA PC.bat` |

Win7 只能用 Java 版：Tauri 需要 Windows 10+（Rust 1.78 起不支持 Win7，WebView2 也已停止支持 Win7）。
存档文档：`docs/win7.md`（Win7 构建与实测）、`docs/android-ui-spec.txt`（Java 界面设计稿）。

## 账号体系

桌面端（Tauri ≥ 0.10.1）接的是统一账号服务，服务器地址写死在常量 `API_BASES`（`pc-tauri/src-tauri/src/api.rs`，局域网 `http://192.168.1.1:9100` 优先、不可达自动切 `http://10.133.122.188:9100`），
界面里不提供自定义地址：

- 启动自动检查本地 token（有效期 7 天），没登录直接进登录页
- 注册 / 登录后「全部设备」列出账号下的设备（名字、在线状态、设备 ID、验证码）
- 点设备先调 `lookup` 校验（同账号免验证码），通过后用 `device_id` 当设备码、验证码当 PIN 走原有连接流程
- 「设为被控」会自动 `report` 拿 6 位 verify_code 并每 25 秒心跳，被控服务 PIN 始终等于该验证码
- 设备支持重命名 / 删除

接口清单与本地文件位置见 `docs/account-api.md`。

> **测试账号**：`测试账号` / `123456`（uid `e65558e4968b59fa4b`）。2026-12-03 已清空服务端全部历史账号，库里只有这一个，后续联调统一用它。账号名支持中文，长度 1–32 个字符。

> 旧版自研账号服务（`vanta-account.jar`）的说明保留在 `docs/account-design.md`，客户端已不再使用。

## 局域网 / 中继自动选路（桌面 0.10.1 · 安卓 2.3.4）

被控端不再二选一：**局域网监听（8899）与中继登记同时常开**，控制端自己挑路。

1. 被控端每 25 秒心跳时把本机私网 IPv4 列表（`lan_ips`）与监听端口（`lan_port`）一起上报，服务端存进设备记录，`/api/devices`、`/api/lookup` 原样返回
2. 控制端点设备时先 `api_lookup` 拿**实时**地址（列表快照可能是 20 秒前的，只作兜底），再调 `probe_lan` 按上报顺序逐个 TCP 探测 `ip:lan_port`（**800ms 超时**），第一个连得上的就直连
3. 全部候选都不可达（比如手机在 4G、或换了网段）→ 立刻切中继；工作区顶栏会显示蓝色「直连 192.168.x.x」或橙色「中继 192.168.1.1」，断开会话自动复位成灰色「未连接」
4. 一次连接只选一次路，会话期间不再重探，断开后下次连接重新判断
5. 老用户升级自动迁移：`host_mode` 默认值改 `auto`（用 `host_mode_ver` 一次性迁移，只影响默认值不覆盖手改）、`relay_host` 为空时由账号服务地址推导、中继端口缺省 9000

细节与排障见 `docs/lan-relay.md`。

## 安卓端界面（Flutter · iOS 风格）

安卓端界面按 `VANTA_Flutter_Android_仿iOS.zip` 的设计实现（深/浅主题、底部胶囊标签栏、圆角分组卡片、
渐变 Hero 卡），界面在 Flutter，远控/被控/账号走 **Kotlin** 原生 Activity（2.2.0 起）。

- 工程：`flutter_app/`（独立 Gradle 工程，applicationId `com.vanta.remote`，复用仓库 `src/` 与 `res/`）
- 桥接：MethodChannel `vanta/native` → `FlutterMainActivity.kt` → `ControllerActivity` / `HostActivity` / `AccountActivity`
- 原生层：`src/com/vanta/remote/` 共 40 个 `.kt`（ui / host / net / root / util），Gradle 里由 Kotlin 插件与 Java 共用同一 `srcDir`
- 构建环境与踩坑记录见 `docs/flutter-ui.md`
- 旧的纯 Java 界面 APK **已停止维护**，最后版本在 `android-v1.11` 存档；`build.ps1` 已改为直接提示停止维护

## 桌面端界面（React 重写 · 0.12.0）

0.9.0 起按 macOS Sonoma 视觉重写，0.11.0 把窗口做成实色 mac 应用；**0.12.0 前端整体重写**
为 React + TypeScript + Tailwind：保留实色窗口底（深 `#141519` / 浅 `#f5f6f8`）、左上角红黄绿圆点、
14px 圆角无边框 + 可拖拽标题栏，重新设计了一套更克制的中性色令牌与排版层级，深/浅两套主题
即时切换、重开沿用，控制台零报错。

- **窗口**：三色圆点接原生最小化/最大化/关闭（悬停显形），标题栏与侧栏可拖拽，最大化自动切直角
- **⌘K 命令面板**：跳页、连在线设备、切主题、开关被控、复制 UID，全键盘操作
- **首页**：本机识别码/邀请码、被控服务开关与验证码、实时 fps、账号配额、在线设备一键连、活动日志
- **账号/设备**：登录注册、设备增删改查、在线心跳、每台设备真实 ping，搜索与系统筛选
- **画面**：canvas letterbox 渲染真实远程帧，鼠标/键盘回传被控端，实时 fps / kbps / RTT，
  会话内 Ctrl+Alt+1/2 切画质、Ctrl+Alt+D 断开
- **文件**：左右双栏浏览本机与远程目录，分片真实传输，进度条与速度来自 `transfer_status`
- **隐私黑屏**：下发 `T_PRIVACY` 指令，被控端物理屏幕亮度归零（断开自动恢复）
- **设置**：被控端口/固定验证码/剪贴板/键鼠注入/中继地址/TLS/画质/自启/防休眠，后端 13 项配置全部可改

<p align="center">
  <img src="docs/screenshots/106-tauri0120-dashboard.png" width="60%" alt="桌面端 · 首页仪表盘">
  <img src="docs/screenshots/107-tauri0120-devices.png" width="60%" alt="桌面端 · 我的设备">
</p>

细节与调试脚本见 `docs/desktop-ui.md`（第 6 节是 0.12.0 重写记录）。

## 桌面端设置

0.12.0 的设置页按功能分成五张卡片，所有开关都是真生效的：

<p align="center">
  <img src="docs/screenshots/110-tauri0120-settings.png" width="46%" alt="设置页 · 被控服务与网络">
  <img src="docs/screenshots/111-tauri0120-light.png" width="46%" alt="界面 · 浅色主题">
</p>

| 卡片 | 项 | 实际行为 |
|---|---|---|
| 被控服务 | 被控开关 / 固定验证码 / 自定义 PIN / 剪贴板 / 键鼠注入 / 整段文本 / 被控端口 | 对应 `host_toggle`、`allow_clipboard`、`allow_input`、`text_whole`、`host_port`，改完即生效 |
| 网络与中继 | 中继服务器 / 中继端口 / TLS | 写入 `settings.json`，连接时按此选路并回落中继 |
| 体验 | 默认画质 / 会话快捷键 / 防休眠 | 画质预选、Ctrl+Alt 快捷键开关、`SetThreadExecutionState` 挡休眠 |
| 启动与登录 | 开机自启 / 登录并启动被控 | 写注册表 Run 键；登录后自动开被控 |
| 关于 | 版本号 / 配置路径 / 项目主页 | `vanta_version`、`settingsPath`，项目主页 `open_url` |

入口：总览页右下角齿轮、侧栏底部「设置」或 `⌘K` 输入「设置」。配置存 `%APPDATA%\VANTA\settings.json`。

## 部署中继（可选）

单文件 Java 服务，只需 JDK 8+（Release 里也附了 `vanta-relay.jar`）：

```bash
java -jar dist/vanta-relay.jar --port 9000 --tls-auto   # 首次自动生成自签证书
```

建议参数：`--one-time`（默认，设备码用一次即作废）、`--max-hosts 64`、`--allow-list`（允许查询在线设备）。

## 构建

**安卓端（Flutter + Kotlin 原生层，当前版本）**：需要 Flutter 3.24.x + JDK 17 + Gradle 8.12（工程自带 wrapper），缓存路径必须纯英文，细节见 `docs/flutter-ui.md`：

```powershell
cd flutter_app
$env:ANDROID_HOME = 'D:\deepseek\Feiyu\tools\sdk'   # flutter CLI 必须能找到 SDK
flutter build apk --release      # → build/app/outputs/flutter-apk/app-release.apk
```

**桌面端（Tauri）**：需要 Rust 1.77+ 与 VS Build Tools：

```powershell
cd pc-tauri
npm install
npx tauri build                  # 产物在 src-tauri/target/release/
```

调试：`VANTA_DEBUG=1` 打印解码帧统计；`VANTA_AUTOCONNECT=host:port:pin` 或 `VANTA_AUTOCONNECT=relay:host:port:pin:device:1` 可直接连。

**存档版本（不再维护）**：Java 安卓版源码在 tag `android-v1.11`（`main` 的 `src/` 已迁 Kotlin，`build.ps1` 现在只会提示停止维护）；Java 桌面端与 Win7 包见 `docs/win7.md`。

## Kotlin 原生层（安卓端 2.2.0 起）

`src/com/vanta/remote/` 40 个文件全部是 Kotlin（约 11,000 行），按职责分包：

| 包 | 文件数 | 内容 |
|---|---|---|
| `ui/` | 8 | `ControllerActivity`（远控页：解码显示、触摸/键盘回传、文件、截屏、隐私黑屏）、`HostActivity`、`AccountActivity`、`Ui`（自绘设计系统）、`VideoPlayer`、`AudioPlayer`、`HistorySheet`、`BackTwice` |
| `host/` | 13 | `Session`（会话状态机）、`HostService`（前台服务 + 25s 心跳）、`HostCore`/`HostServer`/`RelayHost`、`Capturer`/`ScreenEncoder` 相关、`SpsParser`/`NalParser`、`RootShell`、`PrivacyCurtain`、`FileReceiver`、`PinGate` |
| `net/` | 6 | `AccountClient`、`RelayClient`、`Link`、`Proto`、`MiniJson`、`FileSender` |
| `root/` | 8 | `RootAgent`、`ScreenEncoder`、`AudioEncoder`、`JpegCapturer`、`InputInject`、`FileOps`、`ActivityThreadHolder`、`InjectorMain` |
| `util/` | 4 | `Util`、`History`（`when()` 因是 Kotlin 关键字改名 `whenText()`）、`FileHistory`、`AccountStore` |

迁移约定写在 `docs/kotlin-migration-rules.md`；Gradle 侧由 `flutter_app/android/settings.gradle` 声明 Kotlin 插件 2.1.10、`app/build.gradle` 加 `main.kotlin.srcDirs += ["../../../src"]`，Java 与 Kotlin 共用同一源码目录。

## 发版（一条命令）

版本号改完之后跑一条命令，自动完成：构建 → 归档安装包 → 提交 → 打 tag → 推送 → 建 GitHub Release → 上传安装包。

```powershell
.\tools\publish.ps1                     # 发两端（桌面 Tauri + 安卓 Flutter，各读各的版本号）
.\tools\publish.ps1 -Target tauri       # 只发桌面 Tauri 端
.\tools\publish.ps1 -Target flutter     # 只发安卓 Flutter 端
.\tools\publish.ps1 -Target tauri -NoBuild   # 不重新构建，用现有产物补发
.\tools\publish.ps1 -DryRun             # 只打印计划，什么都不改
```

版本号从哪读、对应什么 tag：

| 端 | 版本号文件 | tag | 状态 |
|---|---|---|---|
| 桌面 Tauri | `pc-tauri/src-tauri/tauri.conf.json` | `tauri-v*` | 维护中 |
| 安卓 Flutter | `flutter_app/android/app/build.gradle`（versionName） | `android-v*` | 维护中 |
| 安卓 Java | `AndroidManifest.xml`（android:versionName） | `android-v*` | 已停止维护 |
| 桌面 Java（Win7） | `pc/src/com/vanta/pc/VantaPc.java`（`VERSION`） | `pc-v*` | 已停止维护 |

- 默认的 `all` 只包含 **tauri + flutter**；`-Target android` / `-Target pc` 仍可用（发历史存档版本），但不再主动发。
- **重复执行是安全的**：tag / release 已存在就复用，同名同大小资产跳过，同名不同大小先删后传。
- 工作区有未提交改动时**默认拒绝发版**（发出去的包必须和仓库对得上）；加 `-Commit` 让脚本自动提交，或 `-AllowDirty` 强行继续。
- 发版说明默认自动生成：上一个同前缀 tag 到 HEAD 的提交列表；要手写就 `-NotesFile notes.md`。
- 只补传资产、不建 tag 用 `tools/release.ps1 -Tag <tag> -Assets <文件>`。
- **每次发版都会自动备份源码**到 `D:\deepseek\VANTA\VANTA-源码\<客户端>\<版本>\`、**界面代码**到 `D:\deepseek\VANTA\VANTA-UI\<客户端>\<版本>\`（已存在则跳过）；不想备份加 `-NoBackup` / `-NoUiBackup`。
- 令牌来源：`$env:VANTA_GH_TOKEN`，否则读 git 凭据管理器里存过的 GitHub token。
- 本机 `git push` 走 https 与 `Invoke-RestMethod`（schannel）都不通，脚本统一用 `curl.exe` 调 REST + SSH over 443 临时 deploy key 推送，用完立刻删除远端 key 与本地私钥。细节见 [docs/publish.md](docs/publish.md)。

## 备份目录

所有产出都放在 `D:\deepseek\VANTA\` 下，与代码工作区 `D:\deepseek\Feiyu` 分开，工作区始终保持干净：

| 内容 | 目录 | 维护脚本 |
|---|---|---|
| 安装包 | `D:\deepseek\VANTA\VANTA-安装包\` | 发版/构建自动归档（`tools/archive-installers.ps1`） |
| 源码 | `D:\deepseek\VANTA\VANTA-源码\<客户端>\<版本>\` | `tools/backup-source.ps1` |
| UI 代码 | `D:\deepseek\VANTA\VANTA-UI\<客户端>\<版本>\` | `tools/backup-ui.ps1` |
| 会话记忆 | `D:\deepseek\VANTA\会话记忆备份\<日期>\<时分>\` | `tools/backup-session.ps1` |

四个根目录都可用环境变量覆盖（`VANTA_BACKUP_HOME` 一次性改全部，或分别用 `VANTA_INSTALLERS_DIR` / `VANTA_SOURCE_BACKUP` / `VANTA_UI_BACKUP`）。

## 源码备份

按「客户端 / 版本」存放，一个客户端一个目录，版本号就是子目录名（不带日期）：

```
D:\deepseek\VANTA\VANTA-源码\
  桌面端-Tauri\     0.1.0  0.2.0  0.3.0  0.4.0  0.5.0  0.6.0  0.7.0  0.8.0  0.9.0  0.10.0  0.10.1  0.11.0  0.12.0
  安卓端-Flutter\   2.0.0  2.0.1  2.0.2  2.1.0  2.2.0  2.2.1  2.3.0  2.3.1  2.3.2  2.3.3  2.3.4  2.3.8  2.3.9  2.4.0  2.4.1  2.4.2  2.4.3  2.4.4  2.4.5  2.4.6  2.4.7  2.4.8  2.4.9  2.4.10  2.4.11
  安卓端-Java\      1.4 … 1.11  2.0 … 2.4
  桌面端-Java\      1.0  1.6  2.0 … 2.5
```

```powershell
.\tools\backup-source.ps1              # 备份当前工作区的全部四端
.\tools\backup-source.ps1 -History     # 顺便把历史版本从 git 补齐（tag + 版本号变更点）
.\tools\backup-source.ps1 -Client tauri # 只备某一端
```

- 位置：`D:\deepseek\VANTA\VANTA-源码\<客户端>\<版本>\`（`VANTA_SOURCE_BACKUP` 可改根目录）。
- 自动：`tools/publish.ps1` 发版时按被发的那几端写入对应版本目录，已存在则跳过（`-NoBackup` 跳过整个备份）。
- 目录内：当时的源码树 + `版本信息.txt`（来源是工作区/tag/commit、文件数、构建入口）。
- 各端带的文件：Tauri 只带 `pc-tauri/`；Flutter 带 `flutter_app/` + 顶层 `src/`（40 个 `.kt`）` res/ AndroidManifest.xml build.gradle build.ps1`；Java 安卓带 `src/ res/ AndroidManifest.xml build.ps1 probe/`；Java 桌面带 `pc/ src/com/vanta/remote/net tools/pc-installer docs/win7.md`。
- 不含：`target/ node_modules/ gen/ build/ .dart_tool/ .gradle/`、`ffmpeg.exe *.apk *.zip *.exe`、`.git`。
- 全部历史合计约 30 MB；D 盘不足 2 GB 时脚本直接拒绝。

## UI 代码备份

只备「界面」本身（不含网络 / 被控 / root / Rust 后端），每版一个文件夹，方便对比或回滚某一版的 UI：

```
D:\deepseek\VANTA\VANTA-UI\
  桌面端-Tauri\     0.1.0 … 0.12.0     （0.12.0 起含 ui/ 构建产物 + ui-src/ React 源码）
  安卓端-Flutter\   2.0.0 … 2.4.11     （lib/ + FlutterMainActivity.kt + 原生 ui/ + res/）
  安卓端-Java\      1.4 … 2.4
  桌面端-Java\      1.0 … 2.5
```

```powershell
.\tools\backup-ui.ps1 -History              # 按 tag 补齐所有缺失版本
.\tools\backup-ui.ps1 -Client tauri -Force  # 只重写当前版本
```

- 位置：`D:\deepseek\VANTA\VANTA-UI\<客户端>\<版本>\`（`VANTA_UI_BACKUP` 可改根目录），每版有 `README.txt` 说明来源与文件清单，根目录 `清单.md` 自动汇总文件数与体积。
- 自动：`tools/publish.ps1` 发版后自动写入本次发布的版本（`-NoUiBackup` 跳过）。
- 0.12.0 前的 Tauri 版本只有 `pc-tauri/ui/`（原生 HTML/JS）；0.12.0 起重写为 React，同时保留 `ui-src/` 源码。

## 已知限制

- **被控端必须 root**：注入、虚拟屏采集、音频、读文件全部依赖 root，未授权时首页会直接拦下。
- H.265 需要两端都有对应硬件编解码器，缺失时自动回退 H.264（模拟器常无 HEVC 编码器）。
- 同一被控端一次只接受一个控制端。
- 反向拉文件只读，不能远程删除或写入任意路径。
- Windows 安装包没有数字签名，首次运行可能被 SmartScreen 拦一下（点「更多信息 → 仍要运行」）；如需正式分发请自行签名。
- PC 端没装/没找到 ffmpeg 时才会退回 JPEG 直传（100–200 KB/帧、8–10 fps）；被手机控制时，安卓的「返回 / 主页」在 PC 上映射为 Esc / Home。
- 中继是字节转发，不解析业务协议；安全边界由 TLS + 设备码 + PIN 保证。

## 目录结构

```
flutter_app/     安卓端 Flutter UI（当前版本：独立 Gradle 工程，复用下面的 src/ 与 res/）
src/com/vanta/remote/
  net/    协议、帧读写、中继客户端、文件发送（Kotlin）
  host/   被控端服务、会话、采集、注入、文件接收（Kotlin）
  root/   根代理：注入 / 虚拟屏编码 / 音频 / 文件（Kotlin，以 app_process 运行）
  ui/     原生 Activity：控制端会话、被控端、账号（Kotlin）
  util/   工具、连接历史、账号存储（Kotlin）
pc-tauri/        桌面端 Tauri（当前版本：src-tauri/ 后端 + ui/ 构建产物 + ui-src/ React 源码）
pc/              桌面端 Java 版（已停止维护，存档）
tools/           发版 publish.ps1、源码备份 backup-source.ps1、UI 备份 backup-ui.ps1、安装包归档、中继与账号联调脚本
probe/           root 侧探针（含假被控端）
res/ docs/ dist/
```

## 说明

- 仅供**控制自己的设备**使用；远程控制他人设备需取得对方明确同意，并遵守当地法律。
- 手机端已改用系统字体（Roboto / Noto Sans SC），不再打包第三方字体；桌面端仍内嵌苹方（版权归苹果，公开分发建议替换）。
- 详细设计、协议细节与踩坑记录见提交历史与源码注释。
