# VANTA 交接文档

> 这份文档是「换个人 / 换个会话也能接着干」的唯一入口。
> 每次会话备份时由 `tools/backup-session.ps1` 自动重写下面的状态块，正文由维护者手改。

<!-- AUTO:BEGIN -->
<!-- AUTO:END -->

---

## 1. 这是什么

VANTA 是一套**完全自建、不依赖任何第三方远控服务**的跨端远程控制系统，三块拼图：

| 角色 | 实现 | 说明 |
|---|---|---|
| 控制端 | Windows 桌面程序（Tauri / Rust + 原生 JS） | 用鼠标键盘操作远端设备 |
| 被控端 | 安卓手机（Flutter 界面 + Kotlin 原生层） | 提供屏幕画面、音频与输入注入 |
| 账号 / 中继 | 自建 Go 服务（跑在路由器上） | 登录、设备发现、跨网中继 |

被控端需要 root（`su`）：用 `ScreenRecord` 虚拟屏采集、`InputManager.injectInputEvent` 注入、`SurfaceControl` 截图，没有任何无障碍服务的性能损失。

## 2. 当前状态

- **主线两端**：桌面端 Tauri `0.11.0`、安卓端 Flutter `2.4.11`。0.11.0 桌面端 mac 化：实色窗口底（深 `#1e1e1e` / 浅 `#f2f2f7`，不再毛玻璃透壁纸）、三色圆点移到标题栏左侧并改成 mac 顺序（红黄绿）、去渐变装饰（详见 `docs/desktop-ui.md` 第 5 节）。
- **停止维护**：安卓端 Java `1.11`、桌面端 Java `2.5`（仅存档；Win7 只能用 Java 版，因为 Rust 1.78+ 与 WebView2 都不支持 Win7）
- **发布渠道**：GitHub Releases `juba-zhang/vanta-remote`
  - `tauri-v*` 桌面端安装包（NSIS，30 MB 左右）
  - `android-v*` 安卓 APK（47 MB 左右）
- **近期安卓端走向**（详见 `docs/flutter-ui.md` 各版本小节）：2.4.8 删原生经典诊断入口与 `src/.../ui/MainActivity.kt`；2.4.9「高级被控」入口从首页挪进设置页顶部；2.4.10 删 Dock 玻璃镜面反光；2.4.11 传输方式（自动/局域网/中继）选择器挪到首页「允许控制本机」卡内，高级被控页该卡改名「网络与端口」。

## 3. 仓库结构

```
src/            Kotlin 原生层（被控端核心：采集/编码/注入/中继/文件传输）
res/            安卓资源
AndroidManifest.xml
build.ps1       Java 存档版的构建脚本（aapt2 → javac → d8 → apksigner）
flutter_app/    Flutter 界面层（lib/）+ 安卓壳工程（android/）
pc-tauri/       桌面端 Tauri（src-tauri/ Rust，ui/ 原生 JS + CSS）
pc/             Java 存档版桌面端
server/         账号 + 中继服务（Go）
tools/          构建、发版、备份、调试脚本
docs/           文档与截图
```

`flutter_app/android/app/build.gradle` 用 `sourceSets` 直接引用仓库顶层的 `src/` 与 `res/`，所以 Flutter 端和 Java 端**共用同一份原生代码**，不需要同步两份。

## 4. 构建与发版

### 4.1 安卓端（Flutter）

```powershell
$env:JAVA_HOME='D:\1ruanjian\vanta-dev\jdk17\jdk-17.0.2'
$env:ANDROID_HOME='D:\deepseek\Feiyu\tools\sdk'
$env:GRADLE_USER_HOME='D:\1ruanjian\vanta-dev\gradle-home'
$env:PUB_CACHE='D:\1ruanjian\vanta-dev\pub-cache'
$env:FLUTTER_STORAGE_BASE_URL='https://storage.flutter-io.cn'
$env:PUB_HOSTED_URL='https://pub.flutter-io.cn'
cd flutter_app
& 'D:\1ruanjian\vanta-dev\flutter324\flutter\bin\flutter.bat' build apk --release --no-pub
```

约 35–45 秒。`flutter analyze --no-pub` 必须干净再发版。

### 4.2 桌面端（Tauri）

```powershell
cd pc-tauri
npx --yes @tauri-apps/cli@^2 build
```

需要 `RUSTUP_HOME=D:\1ruanjian\vanta-dev\rustup`、`CARGO_HOME=D:\1ruanjian\vanta-dev\cargo`，PATH 加 `...\cargo\bin`。构建前先 `Stop-Process vanta-desktop*`，否则链接器删不掉旧 exe。`src-tauri/ffmpeg.exe`（105 MB，不入库）必须在位，`tauri.conf.json` 的 `resources` 依赖它。

### 4.3 一条命令发版

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools\publish.ps1 -Target flutter -Commit
powershell -NoProfile -ExecutionPolicy Bypass -File tools\publish.ps1 -Target tauri   -Commit
```

流程：构建 → 归档到 `D:\deepseek\VANTA\VANTA-安装包` → 源码快照到 `D:\deepseek\VANTA\VANTA-源码\<端>\<版本>` → 提交 → 打 tag → 推 main → 建 Release → 传资产。`-Target` 省略时只发两头（`tauri` + `flutter`），`android` / `pc` 需要显式指定（存档补发）。

**版本号是唯一事实源**：改 `tauri.conf.json` 的 `version`、`flutter_app/android/app/build.gradle` 的 `versionName`/`versionCode`、`pubspec.yaml` 的 `version`，脚本从这些文件读，不要再手改 tag。

### 4.4 会话备份

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools\backup-session.ps1
```

约定：**每 2 轮对话备份一次**（脚本自己判断轮数间隔，重复调用无害，`-Force` 立刻备份）。产物在 `D:\deepseek\VANTA\会话记忆备份\<日期>\<时分>\`：会话正文 `session.v4.jsonl.zstd`、`memory\*.md`、`clean.md`（去噪对话）、`handoff.md`（本文件，状态块已刷新）、`说明.txt`。

## 5. 关键设计决策

- **界面走 Flutter，能力留 Kotlin**：界面用 Flutter 是为了 iOS 观感与动画；采集/编码/注入/中继全在 Kotlin（`MethodChannel('vanta/native')` 只传状态与控制指令，**绝不跨通道传视频帧**），这样热路径不经过引擎边界。
- **账号网络只做一份**：登录态、token、设备上报全在 Kotlin 的 `AccountClient` / `AccountStore`，Flutter 只负责画。两套 token 会立刻不同步。
- **底部 Dock 用真玻璃**：`flutter_app/lib/glass/` 下自绘模糊 + 弹簧动画（照 Kyant0/AndroidLiquidGlass）。外投影必须画在胶囊裁剪**外面**（`GlassBarShadowPainter` + even-odd 路径），否则模糊渗进玻璃里，浅色主题会变成一坨脏灰。
- **背景纯色**：深 `#000000` / 浅 `#F2F2F7`，不用渐变柔光（已按用户要求去掉）。
- **桌面端单窗口六页**：macOS 应用式，圆角无边框 + 标题栏左侧三色圆点（0.11.0 起红黄绿 mac 顺序）+ 实色侧栏（比窗口底亮一档）；`disconnect`、`set_quality` 等命令的参数名必须与 Rust 侧一致，改 UI 时先对照 `main.rs` 的命令表。
- **中继**：`API_BASES` 第一个是 `http://192.168.1.1:9100`（路由器），第二个 `http://10.133.122.188:9100` 兜底；客户端按顺序试。

## 6. 踩过的坑（省下重新踩的时间）

- **PowerShell 脚本必须带 UTF-8 BOM**：`edit` / `Set-Content` 会剥掉 BOM，PS 5.1 随后按 GBK 解析直接语法错误。改完跑 `tools\check-ps1-bom.ps1`。
- **写 JSON / Cargo.toml 用无 BOM**：`Set-Content -Encoding UTF8` 会加 BOM，导致 GitHub API 400 "Problems parsing JSON"。用 `[System.IO.File]::WriteAllText($p,$t,(New-Object System.Text.UTF8Encoding($false)))`。
- **`Compress-Archive` 会丢 `.git`**（dot 目录不匹配通配符）→ 备份仓库要用 `[System.IO.Compression.ZipFile]::CreateFromDirectory`。
- **`git push` over HTTPS 在这台机器上不通**（schannel `SEC_E_MESSAGE_ALTERED`）；REST 走 `curl.exe`，git 走 SSH over 443 + 临时 deploy key（`tools/lib/github.ps1` 已封装）。
- **Flutter Gradle 拉引擎 AAR 必须走镜像**：不设 `FLUTTER_STORAGE_BASE_URL=https://storage.flutter-io.cn` 时 Gradle 去 storage.googleapis.com 拉 `io.flutter:*_release:1.0.0-<hash>`，报 `Connection reset` 且卡在 `:app:checkReleaseAarMetadata`。`tools/publish.ps1` 已内置，手动构建要自己设。
- **`adb exec-out` 过 pwsh 重定向必坏**：`adb exec-out screencap -p > x.png` 得到 UTF-16 破损文件（开头 `FF FE 50 00 4E 00`）。一律 `adb shell screencap -p /sdcard/v.png` 再 `adb pull`。
- **`Invoke-WebRequest` 走 schannel 会失败**，`curl.exe` 正常。
- **pwsh 控制台显示 UTF-8 中文是乱码**（GBK 误解），文件本身没问题，读文件用 `read` 工具。
- **Flutter 3.24 的 Cupertino 差异**：没有 `CupertinoButton.minimumSize`；`CupertinoSwitch` 用 `activeColor` 不是 `activeTrackColor`；`FontFeature` 由 cupertino 导出，别 `import 'dart:ui'`。
- **`$args` 是自动变量**，脚本里不能赋值（robocopy 参数请用别的变量名）。
- **主题切换调试**：改 `FlutterSharedPreferences.xml` 里的 `>dark<` / `>light<`，`su -c cp` 回去再重启进程。
- **真机截图/点击**：`76d20fd8`（红米 K20 Pro / Android 11 / 1080×2340 @2.75）；先 `input keyevent 224` + `wm dismiss-keyguard` 再 `monkey` 启动。
- **火绒按目录拦 unsigned exe 拉起 WebView2**：`target\release` 里直接跑新 exe 一律在 `app.rs:1534` panic（os error 5 / 0x800700AA / 0x8000FFFF，host 活着但 webview 拉不起来）；NSIS 安装器从构建目录跑会被无声杀掉。复制/安装到 `D:\1ruanjian\VANTA\` 就正常——本机验证一律走受信目录。

## 7. 待办 / 已知缺口

- ~~桌面端 Tauri 首页背景仍是渐变~~（0.11.0 已 mac 化：实色底 + 圆点左上角 + 去渐变）。
- `docs/screenshots/` 里缺 Flutter 版界面截图（30–35 是上一代 Java 界面）。
- Win7 只有 Java 包，未在真 Win7 实机上验证过。
- 安卓端只在局域网内连过自建账号服务，未验证公网 / 跨网场景。
- `src/` 里 Kotlin 与 `pc/`、`build.ps1` 的 Java 存档版共存，改原生逻辑时注意别只改一边。

## 8. 常用命令

```powershell
# 装 / 重启 / 截屏
adb -s 76d20fd8 install -r flutter_app\build\app\outputs\flutter-apk\app-release.apk
adb -s 76d20fd8 shell am force-stop com.vanta.remote
adb -s 76d20fd8 shell monkey -p com.vanta.remote -c android.intent.category.LAUNCHER 1
adb -s 76d20fd8 shell screencap -p /sdcard/v.png
adb -s 76d20fd8 pull /sdcard/v.png out\shot.png

# 读图（系统 python 无 PIL，必须用这个）
& 'C:\Users\张天淼\.dsh\dsh-runtimes\dsh-primary-runtime\dependencies\python\python.exe' out\xx.py

# 检查 ps1 BOM
powershell -NoProfile -ExecutionPolicy Bypass -File tools\check-ps1-bom.ps1
```
