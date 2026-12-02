# VANTA

安卓手机之间互相远程控制，也支持 **PC 与手机互控**。一个 APK 两种角色（被控端需 root、控制端免 root），外加一个纯 Java 的桌面客户端。支持局域网直连与公网 TLS 中继。

> 两端各自独立发版：**桌面端 0.8.0（macOS Sonoma 风格新界面）** · **安卓端 2.0.2（Flutter 界面）/ 1.11（Java 界面）**，版本号互不要求一致。

**下载**：[桌面端 Tauri 0.8.0](https://github.com/juba-zhang/vanta-remote/releases/tag/tauri-v0.8.0) · [安卓端 2.0.2（Flutter 界面）](https://github.com/juba-zhang/vanta-remote/releases/tag/android-v2.0.2) · [旧版 Java 桌面端 2.4](https://github.com/juba-zhang/vanta-remote/releases/tag/v2.4)

<p align="center">
  <img src="docs/screenshots/30-new-main.png" width="30%" alt="首页">
  <img src="docs/screenshots/32-new-host.png" width="30%" alt="被控端">
  <img src="docs/screenshots/35-immersive.png" width="30%" alt="会话">
  <img src="docs/screenshots/70-pc-uu-assist.png" width="60%" alt="PC 客户端 · 远程协助">
  <img src="docs/screenshots/72-pc-uu-session.png" width="60%" alt="PC 客户端 · 远程控制">
</p>

## 特性

| | |
|---|---|
| 画面 | 被控端硬件编码（H.264 / H.265）→ 控制端解码，画质 6 档实时可调，自动回退 |
| 控制 | 多点触摸、返回/主页/最近、文字输入、中文粘贴 |
| 音频 | 被控端系统声音（REMOTE_SUBMIX）→ AAC → 控制端播放，可随时开关 |
| 文件 | 双向：控制端推送文件到被控端；控制端浏览被控端目录并下载 |
| 连接 | 局域网直连（PIN 鉴权）；公网中继（TLS 1.2 + 设备码，支持多设备与一次性码） |
| 安全 | PIN 可自定义 + 有效期、单控制端、前台常驻通知、中继证书指纹固定、被控端强制 root |
| PC 端 | 内置 ffmpeg 解 H.264/H.265（无 ffmpeg 自动回退 JPEG）；界面按**网易 UU 远程**的桌面端风格重做：自绘标题栏 + 左侧分组导航（我的设备 / 远程协助 / 收藏设备 / 设置），浅色底 `#F0F5F8` + 卡片 `#F8FBFD` + 蓝色主色 `#3384FF`；「开始协助」页一屏搞定本机识别码、允许他人控制开关与对方连接四项；会话页画面 + 悬浮工具条 + 右侧画质/编码/声音/日志；文件页支持浏览下载、拖放上传、剪贴板；也可作为被控端被手机控制。安装包按 `Windows-Tauri` / `Windows-Java` / `Windows 7` / `安卓-Flutter` / `安卓-Java` 分类归档到 `D:\deepseek\VANTA-安装包` |
| 界面 | 手机端按《VANTA 安卓端 UI 设计稿》：近黑底 `#0A0B0D` + 面板 `#121418` + 蓝色强调 `#6EA8FF` + 在线绿，系统字体、等宽数字、触控目标 ≥48dp |

### 手机端界面（手机端设计）

- **首页**：两张大卡片二选一 —— 主控端（免 root）/ 被控端（标「需 root」）；最近连接在下方，**点一下回填参数、长按删除**
- **被控端**：顶部状态 → 大号等宽 PIN（点按复制）→ 剩余有效期 → 「本机信息」卡（地址 / 传输方式 / root 状态 + 声音转发开关）→ 设置与日志 → 最底部「启动被控服务」（运行中变为红色描边的「停止被控服务」）
- **主控会话**：沿用原版布局（`≡` 菜单、顶部帧率码率、底部五个按钮），连上自动全屏

设计稿文字版见 `docs/android-ui-spec.txt`，截图在 `docs/screenshots/`（`60`–`63`）。
**不依赖 Gradle / AndroidX / Material**，`build.ps1` 直接调 aapt2、javac、d8、apksigner 打包。

## 安装包分类归档

构建成功后，新安装包会自动归档至 `D:\deepseek\VANTA-安装包`，按 `Windows-Tauri`、`Windows-Java`、`Windows 7`、`安卓-Flutter`、`安卓-Java` 分目录保存。原始构建产物保留在 `out/` 或各构建输出目录；归档会校验 SHA-256，同名不同内容时会加 hash 后缀保存。

- Android Java：`build.ps1` 签名成功后自动归档；Flutter：Gradle `assembleRelease` 后自动归档。
- Tauri：从 `pc-tauri/` 运行 `npm run build:archive`；普通 `npm run build` 只构建。
- Java PC 安装器：`tools/pc-installer/build-installer.ps1` 构建后自动归档；Win7 包在完整/Lite 两个 ZIP 生成后运行 `tools/archive-win7.ps1`。
- 手动补扫：`tools/archive-all-installers.ps1`。
- 可设置 `VANTA_INSTALLERS_DIR` 覆盖默认归档根目录。
- 改过 `tools/*.ps1` 后跑一次 `tools/check-ps1-bom.ps1`：Windows PowerShell 5.1 读无 BOM 的 UTF-8 中文脚本会按 GBK 解析而报「字符串缺少终止符」，很多编辑器保存时会丢 BOM。

## 快速开始

1. 下载 APK：[**Releases → 最新版 APK**](https://github.com/juba-zhang/vanta-remote/releases/latest)（或仓库内 `dist/`），两台手机都安装（Android 7.0+）。
2. **被控端**：打开 App → 点「被控端」大卡片 → 允许 root 授权（KernelSU / Magisk）→ 点底部「启动被控服务」，记下屏幕上的大号 PIN。
3. **控制端**：点「主控端」大卡片 → 填被控端局域网 IP + PIN → 点「连接」。

跨网时把被控端切到「公网中继」：填中继地址、端口、设备码；控制端填同样的三项 + PIN。

### PC 端（可选）

两种方式任选：

- **安装包（推荐）**：双击 `out/VANTA-PC-2.4-Setup.exe`，按提示安装。会装到 `%LOCALAPPDATA%\Programs\VANTA PC`，自动创建桌面与开始菜单快捷方式，可从「应用和功能」卸载（也可用安装目录里的 `uninstall.cmd`）。无需单独装 JDK。
- **便携版**：`java -jar dist/vanta-pc.jar`（需 JDK 17+）；也可命令行直连：`java -jar vanta-pc.jar 192.168.1.23 8899 123456`。

- **控制手机**：左侧「开始协助」页填对方地址 / 端口 / 识别码，点「连接」；鼠标点击拖拽即触摸，键盘直接输入。
- **被手机控制**：同一个「开始协助」页，右上「允许他人远程协助」打开即可，屏幕上的本机识别码与「复制并分享」给手机端；手机连过来就能看到电脑画面并操作鼠标键盘。

**画面解码**：安装包内置 `ffmpeg.exe`，PC 端直接解手机发来的 H.264/H.265（4–8 Mbps、30 fps 级），比 JPEG 直传省带宽、帧率更高；便携版需要自备 ffmpeg（放在 `vanta-pc.jar` 同目录，或加入 PATH）。设置页可在「自动 / ffmpeg / JPEG」间切换，找不到 ffmpeg 时自动回退 JPEG（约 8–10 fps、100–200 KB/帧）。


## 桌面端（Tauri 版，推荐）

`pc-tauri/` 是用 Tauri（Rust + Web 前端）重写的桌面客户端，界面沿用网易 UU 远程的设计语言：

| 项 | 说明 |
|---|---|
| 技术栈 | Rust 负责协议/解码/中继，HTML+CSS 负责界面；WebView2 渲染 |
| 安装包 | `VANTA_0.1.0_x64-setup.exe`（NSIS，约 30 MB，内嵌 ffmpeg） |
| 主程序 | `vanta-desktop.exe`（约 6.4 MB，无需安装 JDK） |
| 页面 | 我的设备 / 开始协助 / 收藏设备 / 文件传输 / 设置 / 远程会话 |
| 连接 | 局域网直连 + 公网中继（TLS 1.2、证书指纹 TOFU、FYR1 设备码配对） |
| 画面 | ffmpeg 解 H.264/H.265（找不到 ffmpeg 自动回退 JPEG 直传） |
| 文件 | 浏览被控端目录、下载到 `%USERPROFILE%\Downloads\VANTA`、推送本机文件 |
| 其它 | 触摸/键盘注入、剪贴板读写、画质 6 档、编码切换、心跳保活 |
| 被控端 | PC 也能被手机控制：`允许他人远程协助` 开启后监听端口并生成 6 位识别码，ffmpeg gdigrab 采集桌面推 JPEG 帧，手机端的触摸/按键映射为 Windows 鼠标键盘（SendInput） |

构建（需要 Rust 1.77+ 与 VS Build Tools）：

```powershell
cd pc-tauri
npm install
npx tauri build      # 产物在 src-tauri/target/release/
```

调试：`VANTA_DEBUG=1` 打印解码帧统计；`VANTA_AUTOCONNECT=host:port:pin` 或 `VANTA_AUTOCONNECT=relay:host:port:pin:device:1` 可直接连。

旧版纯 Java 客户端仍在 `pc/`，功能等价，保留用于对照。
## Windows 7 兼容版

Tauri 版需要 Windows 10+（Rust 1.78 起不再支持 Win7，WebView2 也已停止支持 Win7）。
跑 Win7 请用纯 Java 桌面端：解压 `VANTA-PC-2.5-win7-full.zip`（自带 Java 8 运行时和 ffmpeg）
或 `-lite.zip`（不带 ffmpeg，回退 JPEG），双击 `VANTA PC.bat` 启动，不用装 Java。
2.5 起该版本也接了账号体系（登录 / 账号设备列表 / lookup 校验 / 连接）。

构建方法与已验证项见 `docs/win7.md`。

## 账号体系

桌面端（Tauri 0.5.0）接的是统一账号服务，服务器地址写死在常量 `API_BASE`（`pc-tauri/src-tauri/src/api.rs`），
界面里不提供自定义地址：

- 启动自动检查本地 token（有效期 7 天），没登录直接进登录页
- 注册 / 登录后「全部设备」列出账号下的设备（名字、在线状态、设备 ID、验证码）
- 点设备先调 `lookup` 校验（同账号免验证码），通过后用 `device_id` 当设备码、验证码当 PIN 走原有连接流程
- 「设为被控」会自动 `report` 拿 6 位 verify_code 并每 25 秒心跳，被控服务 PIN 始终等于该验证码
- 设备支持重命名 / 删除

接口清单与本地文件位置见 `docs/account-api.md`。

> 旧版自研账号服务（`vanta-account.jar`）的说明保留在 `docs/account-design.md`，客户端已不再使用。

## 安卓端界面（Flutter · iOS 风格）

安卓端界面按 `VANTA_Flutter_Android_仿iOS.zip` 的设计实现（深/浅主题、底部胶囊标签栏、圆角分组卡片、
渐变 Hero 卡），界面在 Flutter，远控/被控/账号仍走现有 Java Activity。

- 工程：`flutter_app/`（独立 Gradle 工程，applicationId `com.vanta.remote`，复用仓库 `src/` 与 `res/`）
- 桥接：MethodChannel `vanta/native` → `ControllerActivity` / `HostActivity` / `AccountActivity`
- 构建环境与踩坑记录见 `docs/flutter-ui.md`
- 旧的纯 Java 界面 APK 仍可用 `build.ps1` 构建

## 桌面端界面（macOS Sonoma 风格 · 0.8.0）

整块界面按 macOS Sonoma 视觉重写：246px 毛玻璃侧栏（`backdrop-filter: blur(28px) saturate(1.6)`）、
14px 圆角无边框窗口 + 可拖拽标题栏、右上三色窗口圆点、渐变 Hero 卡、胶囊标签与底部弹出层，
内置石墨黑与冷白两套主题。原型里的模拟数据已全部换成真实后端调用，控制台零报错。

- **窗口**：三色圆点接原生最小化/最大化/关闭，标题栏与侧栏可拖拽，最大化自动切直角
- **账号/设备**：登录注册、设备增删改查、在线心跳、每台设备真实 ping（lookup 往返毫秒），空列表有引导文案
- **画面**：`#remoteDesktopCanvas` 渲染真实远程帧，鼠标移动/点击/键盘回传被控端，实时 fps / kbps / RTT
- **文件**：左右双栏浏览本机与远程目录，分片真实传输，进度条与速度来自 `transfer_status`
- **隐私黑屏**：下发 `T_PRIVACY` 指令，被控端物理屏幕亮度归零（断开自动恢复）
- **外观**：顶部太阳/月亮按钮或设置页一键切换深浅色，选择存 `localStorage`

<p align="center">
  <img src="docs/screenshots/90-tauri-dashboard.png" width="60%" alt="桌面端 · 首页仪表盘">
  <img src="docs/screenshots/91-tauri-devices.png" width="60%" alt="桌面端 · 我的设备">
</p>

细节与调试脚本见 `docs/desktop-ui.md`。

## 桌面端设置

设置页是一整页三张卡片，所有开关都是真生效的：

<p align="center">
  <img src="docs/screenshots/94-tauri-settings.png" width="46%" alt="设置页 · 石墨黑">
  <img src="docs/screenshots/95-tauri-light.png" width="46%" alt="界面 · 冷白主题">
</p>

| 卡片 | 项 | 实际行为 |
|---|---|---|
| 连接与账号 | 中继服务器 / 本机直连监听端口 | 存入 `settings.json`，账号设备连接时用这套中继与端口 |
| 连接与账号 | 开机自启 / 防止休眠 | 写注册表 Run 键、`SetThreadExecutionState` 挡休眠 |
| 连接与账号 | 本机被控服务 / 当前账号 | 一键开关被控服务；登录、切换、退出账号 |
| 外观与界面质感 | 窗口主题外观 | 石墨黑 / 冷白即时切换，重开沿用 |
| 视频编码与安全协议 | 首选视频编码器 | 下发 `set_codec`，H.265 省带宽或 H.264 低延迟 |
| 视频编码与安全协议 | 端到端零知识加密 | 协议内置 ChaCha20-Poly1305 + 证书指纹，固定开启 |

设置在 `%APPDATA%\VANTA\settings.json`。

## 部署中继（可选）

单文件 Java 服务，只需 JDK 8+（Release 里也附了 `vanta-relay.jar`）：

```bash
java -jar dist/vanta-relay.jar --port 9000 --tls-auto   # 首次自动生成自签证书
```

建议参数：`--one-time`（默认，设备码用一次即作废）、`--max-hosts 64`、`--allow-list`（允许查询在线设备）。

## 构建

需要 JDK 17+ 与 Android SDK（build-tools 35 / platform 35）；脚本用 PowerShell：

```powershell
.\build.ps1                 # → out\vanta-v1.7.apk
.\build.ps1 -Relay -Probe    # 另外产出中继 jar 与 root 探针 jar
```

SDK 与 JDK 路径可用 `-SdkRoot` / `-JdkHome` 指定。签名默认使用自动生成的调试证书，正式分发请换成自己的。

## 发版（一条命令）

版本号改完之后跑一条命令，自动完成：构建 → 归档安装包 → 提交 → 打 tag → 推送 → 建 GitHub Release → 上传安装包。

```powershell
.\tools\publish.ps1                     # 四端全发（各端版本号各读各的）
.\tools\publish.ps1 -Target tauri       # 只发桌面 Tauri 端
.\tools\publish.ps1 -Target flutter     # 只发安卓 Flutter 端
.\tools\publish.ps1 -Target tauri -NoBuild   # 不重新构建，用现有产物补发
.\tools\publish.ps1 -DryRun             # 只打印计划，什么都不改
```

版本号从哪读、对应什么 tag：

| 端 | 版本号文件 | tag |
|---|---|---|
| 桌面 Tauri | `pc-tauri/src-tauri/tauri.conf.json` | `tauri-v*` |
| 安卓 Flutter | `flutter_app/android/app/build.gradle`（versionName） | `android-v*` |
| 安卓 Java | `AndroidManifest.xml`（android:versionName） | `android-v*` |
| 桌面 Java（Win7） | `pc/src/com/vanta/pc/VantaPc.java`（`VERSION`） | `pc-v*` |

- **重复执行是安全的**：tag / release 已存在就复用，同名同大小资产跳过，同名不同大小先删后传。
- 工作区有未提交改动时**默认拒绝发版**（发出去的包必须和仓库对得上）；加 `-Commit` 让脚本自动提交，或 `-AllowDirty` 强行继续。
- 发版说明默认自动生成：上一个同前缀 tag 到 HEAD 的提交列表；要手写就 `-NotesFile notes.md`。
- 只补传资产、不建 tag 用 `tools/release.ps1 -Tag <tag> -Assets <文件>`。
- 令牌来源：`$env:VANTA_GH_TOKEN`，否则读 git 凭据管理器里存过的 GitHub token。
- 本机 `git push` 走 https 与 `Invoke-RestMethod`（schannel）都不通，脚本统一用 `curl.exe` 调 REST + SSH over 443 临时 deploy key 推送，用完立刻删除远端 key 与本地私钥。细节见 [docs/publish.md](docs/publish.md)。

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
src/com/vanta/remote/
  net/    协议、帧读写、中继客户端、文件发送
  host/   被控端服务、会话、采集、注入、文件接收
  root/   根代理：注入 / 虚拟屏编码 / 音频 / 文件（以 app_process 运行）
  ui/     三个界面 + 设计系统 + 视频解码 + 音频播放
tools/    中继服务器、桌面冒烟测试
probe/    root 侧探针（含假被控端）
res/ docs/ dist/
```

## 说明

- 仅供**控制自己的设备**使用；远程控制他人设备需取得对方明确同意，并遵守当地法律。
- 手机端已改用系统字体（Roboto / Noto Sans SC），不再打包第三方字体；桌面端仍内嵌苹方（版权归苹果，公开分发建议替换）。
- 详细设计、协议细节与踩坑记录见提交历史与源码注释。
