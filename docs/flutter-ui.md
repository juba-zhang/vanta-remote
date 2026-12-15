# 安卓端 Flutter UI（iOS 风格）

按 `VANTA_Flutter_Android_仿iOS.zip` 的设计实现：黑/白双主题、底部胶囊标签栏、圆角分组卡片、
渐变 Hero 卡。界面在 Flutter，远控能力仍由现有 Java Activity 提供（MethodChannel 桥接）。

## 目录

```
flutter_app/
  lib/main.dart                         全部 UI（首页/设备/传输/设置/我的 + 连接弹层；2.4.5 起背景是纯色，无柔光层）
  lib/account_screen.dart               账号页（2.4.3：登录注册 / 设备列表 / 改名删除 / 被控开关）
  lib/host_screen.dart                  被控端页（2.4.4：root 检测 / PIN 与有效期 / 传输方式 / 中继与 TLS / 日志 / 接收文件）
  lib/vanta_liquid_dock.dart            兼容入口，只做 export
  lib/glass/glass_tokens.dart           尺寸 / 弹簧 / 配色令牌（对齐 Kyant 源码）
  lib/glass/damped_drag.dart            弹簧积分、拖拽位移、甩动
  lib/glass/glass_painters.dart         高光边、内阴影、色散、环境光（按点高光 2.4.6 已删）
  lib/glass/liquid_dock.dart            Dock 组件装配（2.4.0 三格：控制/设备/我的）
  android/                              独立 Gradle 工程（applicationId com.vanta.remote）
    app/src/main/AndroidManifest.xml    启动页 = FlutterMainActivity，其余 Activity 仍是原生版
    app/src/main/java/.../FlutterMainActivity.kt   MethodChannel "vanta/native"
  sourceSets 引用仓库根目录的 ../src 和 ../res（复用全部 Kotlin 远控代码）
```

桥接方法：

| Flutter 调用 | 原生行为 |
|---|---|
| `openController` | 打开 `ControllerActivity`，可带 host/port/pin/relay/deviceCode/tls |
| `openHost` | 打开 `HostActivity`（内含 root 检查，**2.4.4 起主界面不再用**，改走 `lib/host_screen.dart`） |
| `openAccount` | 打开原生 `AccountActivity`（**2.4.3 起主界面不再用**） |

账号页桥接（2.4.3，返回都是 `Map`，失败为 `{ok:false, err}`）：

| Flutter 调用 | 原生行为 |
|---|---|
| `accountState` | 读 `AccountStore` + `HostService.isRunning()`，回 `{loggedIn, username, uid, deviceId, verifyCode, remainSecs, apiBase, hostRunning, expired}` |
| `accountSubmit {username, password, register}` | `/api/login` 或 `/api/register`，成功后 `saveLogin` + `ensureDeviceId`，回状态 |
| `accountDevices` | `/api/devices`，每行带 `self`（是不是本机） |
| `accountRename {deviceId, name}` / `accountDelete {deviceId}` | `/api/device/rename`、`/api/device/delete` |
| `accountConnect {deviceId, code}` | 先 `lookup` 校验，通过后带 `prefill=true` 打开 `ControllerActivity`（中继参数优先取 `fy` 偏好，没有就退回 Flutter 设置页存的 `vanta.relayHost`） |
| `accountLogout` | `AccountStore.clear` + 停被控服务 |

**为什么界面在 Flutter、网络仍在 Kotlin**：token 和 device_id 只存一份（`AccountStore`），被控服务的心跳线程要用同一个 token 换验证码；如果 Flutter 自己再存一份，就会出现「Flutter 登录了、被控服务还不知道」的状态分裂。

## 构建环境（本机已验证的一整套）

| 组件 | 版本 / 位置 | 说明 |
|---|---|---|
| Flutter | 3.24.5 → `D:\1ruanjian\vanta-dev\flutter324\flutter` | 与设计包 AGP 8.6.1 匹配；3.50 要求 Gradle 9.3+/AGP 9，编不过 |
| JDK | 17.0.2 → `D:\1ruanjian\vanta-dev\jdk17\jdk-17.0.2` | AGP 8.6 需要 JDK 17 |
| Gradle | 8.12（wrapper） | 走腾讯镜像 `mirrors.cloud.tencent.com/gradle/` |
| Android SDK | `D:\deepseek\Feiyu\tools\sdk`（platform 35 / build-tools 35） | 仓库自带 |
| pub 缓存 | `PUB_CACHE=D:\1ruanjian\vanta-dev\pub-cache` | **必须是纯英文路径**，否则 Kotlin 编译插件的源码路径会因 GBK 编码损坏 |
| Gradle 缓存 | `GRADLE_USER_HOME=D:\1ruanjian\vanta-dev\gradle-home` | 含阿里云镜像 init 脚本 |

## 构建命令

```powershell
$env:PATH = 'D:\1ruanjian\vanta-dev\flutter324\flutter\bin;D:\1ruanjian\vanta-dev\jdk17\jdk-17.0.2\bin;' + $env:PATH
$env:JAVA_HOME='D:\1ruanjian\vanta-dev\jdk17\jdk-17.0.2'
$env:ANDROID_HOME='D:\deepseek\Feiyu\tools\sdk'; $env:ANDROID_SDK_ROOT=$env:ANDROID_HOME
$env:PUB_CACHE='D:\1ruanjian\vanta-dev\pub-cache'
$env:PUB_HOSTED_URL='https://pub.flutter-io.cn'
$env:FLUTTER_STORAGE_BASE_URL='https://storage.flutter-io.cn'
$env:GRADLE_USER_HOME='D:\1ruanjian\vanta-dev\gradle-home'

cd D:\deepseek\Feiyu\flutter_app
flutter pub get
flutter build apk --release
# 产物：flutter_app\build\app\outputs\flutter-apk\app-release.apk
# Gradle assembleRelease 会自动归档到 D:\deepseek\VANTA\VANTA-安装包\安卓-Flutter\
```

## 已踩过并修掉的坑

1. **Flutter 3.50 与设计包不兼容**：Flutter 3.50 要求 Gradle ≥ 9.3.1，而设计包是 AGP 8.6.1/Gradle 8.12 → 降级用 Flutter 3.24.5。
2. **v1 embedding 报错**：设计包 manifest 缺 `<meta-data android:name="flutterEmbedding" android:value="2" />`，补上即可。
3. **shrinkResources**：`minifyEnabled false` 时不允许 shrinkResources，显式关掉。
4. **签名**：`storeFile` 相对路径写成 `../../../tools/debug.keystore`（从 app 模块往上 3 级是仓库根），与现有 APK 共用 debug 证书，可覆盖安装。
5. **图标名**：`CupertinoIcons.gearshape_fill` / `paintpalette` 在 Flutter 3.24 不存在，换成 `settings` / `paintbrush_fill`。
6. **中文用户目录**：pub 缓存放在 `C:\Users\张天淼\...` 时 Kotlin 编译器报 `source file not found: C:\Users\u5F20u5929u6DFC\...`，改用 ASCII 的 `D:\1ruanjian\vanta-dev\pub-cache` 解决；同时在 gradle.properties 里指定 `-Dfile.encoding=UTF-8`。
7. **Gradle/Maven 自建镜像**：`D:\1ruanjian\vanta-dev\gradle-home\init.d\mirrors.gradle` 把插件与依赖仓库指向阿里云；wrapper 指向腾讯镜像。
8. **`storage.googleapis.com` 被墙时的假失败**：不设 `FLUTTER_STORAGE_BASE_URL` 就构建，Gradle 会去 `https://storage.googleapis.com/download.flutter.io/io/flutter/*_release/...pom` 取引擎 AAR，国内直连报 `Connection reset`，整条构建挂在 `:app:checkReleaseAarMetadata`（2026-12-04 实测两次，设成 `https://storage.flutter-io.cn` 后 66.8s 通过）。同理漏了 `GRADLE_USER_HOME` 会去 `C:\Users\<中文名>\.gradle` 里重新拉依赖。

## 2.4.3 账号页搬进 Flutter

起因：「我的 → 管理」打开的是原生 `AccountActivity`（`Ui.kt` 旧设计系统：`kicker`/`hero` 大字、12px 灰字直接把 `API_BASE` 地址印在副标题上、改名/删除用系统 `AlertDialog`、反馈全是 `Toast`），和 Flutter 那套 iOS 观感明显不是同一个 App。

做法：**界面全 Flutter，网络与存储仍在 Kotlin**（`lib/account_screen.dart` + `vanta/native` 的 `account*` 方法，见上表）。

页面结构：

```
导航栏 48（返回 / 账号 17 w700 / 刷新）
未登录：26 w800 标题 + 说明 → 卡[分段控件 登录|注册, 用户名, 密码, 错误行, 48 主按钮] → 锁图标小字（含当前 apiBase）
已登录：账号卡（56 渐变头像 / 名字 / UID · 有效期剩 N 天）
        本机（小标题）
        卡[设备识别码(点复制) / 被控验证码(20 w700 tabular + 刷新) / 被控服务 CupertinoSwitch]
        账号设备 N（小标题）
        卡[● 名字 [本机] / 在线 · id · 验证码 xxx / 连接 ›]   ← 点=连，长按=ActionSheet 改名/删除
        退出登录（红字，48）/ token 7 天有效
```

实测（1080×2340 @440dpi，卡片左右各 18dp、x=52–1028）：账号卡 253px、本机卡三段共约 550px、单台设备行 190px、退出按钮 130px，无 overflow 警告；`flutter analyze` 无 issue。

Flutter 3.24 的 Cupertino 差异（写的时候踩的）：`CupertinoButton` 没有 `minimumSize`（用 `padding` 控）、`CupertinoSwitch` 用 `activeColor` 而不是 `activeTrackColor`、`FontFeature` 由 `package:flutter/cupertino.dart` 直接导出（不要 `import 'dart:ui'`）。

截图：`docs/screenshots/26-flutter-profile.png`（我的）、`27-flutter-account.png`（账号）。

## 2.4.4 被控端页搬进 Flutter

首页「高级被控 → 配置」原本跳原生 `HostActivity`（967 行、`Ui.kt` 旧控件），是最后一个格格不入的页面。
2.4.4 用 `lib/host_screen.dart` 整页重写，接口和字段都以原生那套为唯一事实来源，原生 `HostActivity` 保留但不从主界面进入。
（这一格在 2.4.9 已从首页遥测条挪进设置页顶部，见文末。）

被控端桥接（返回都是 `Map`，失败为 `{ok:false, err}`）：

| Flutter 调用 | 原生行为 |
|---|---|
| `hostState` | 汇总 `HostService` / `HostCore` / prefs，首次调用顺带在后台探测一次 root |
| `hostStart {mode,port,relayHost,relayPort,deviceCode,tls,ttlMin,oneTime,useHevc,audioEnabled,customPin}` | 校验自定义 PIN（4–8 位纯数字）→ 存 prefs → `HostService.ACTION_START` |
| `hostStop` | `stopService` + `HostService.stopCurrent()` |
| `hostRenew {ttlMin}` | 重新计有效期（`EXTRA_RENEW`） |
| `hostSave {...}` | 只存表单，不启动服务 |
| `hostRecheckRoot` | 后台 `RootShell.available()` |
| `hostNewPin` | 清 `custom_pin`，写新的 `host_random_pin` |
| `hostClearFingerprint` / `hostClearFiles` | 清 TLS 指纹 / 清接收记录 |

`hostState` 返回的键：

```
rootOk rootChecked running clientConnected pin pinExpired pinExpiresAt pinTtlMin
mode modeText port relayHost relayPort deviceCode tls oneTime useHevc audioEnabled
customPin pinFromAccount lanIp addr fingerprint log files[]
```

### PIN 的来源顺序

1. `custom_pin`（用户手填的自定义 PIN）
2. 账号登录态里的 `verifyCode`（此时 `pinFromAccount=true`，点「随机」只会提示去账号页刷新）
3. 持久化的 `host_random_pin`

### 页面结构

PIN 大卡（38 号等宽、字距 9，点按复制；过期时点按重新生效）→ 状态卡（运行状态 / 本机地址 / 传输方式 / root 权限 / 声音）→ 传输方式卡（自动·局域网·中继分段控件、端口、中继地址端口、设备码、一次性码、TLS、证书指纹）→ 安全卡（自定义 PIN + 随机、有效期 `CupertinoActionSheet`）→ 画面卡（H.265）→ 运行日志卡（150dp 深色等宽）→ 接收文件卡 → 底部固定启动/停止按钮。
未获得 root 时整页盖一层门禁（`_rootGate`），带「重新检测」与「返回」。

### 这版踩的坑

- `hashMapOf<Any?, Any?>(...)` 返回 `HashMap<Any?, Any?>`，不能当 `Map<String, Any?>` 返回，编译报
  `Return type mismatch: expected 'kotlin.collections.Map<kotlin.String, kotlin.Any?>', actual 'java.util.HashMap<kotlin.Any?, kotlin.Any?>'`
  ——改成 `hashMapOf<String, Any?>`。
- Flutter **3.24.5** 没有 `Color.withValues(alpha:)`（3.27+ 才有），只能用 `withOpacity()`。
- `@Volatile` 不能写两遍（`This annotation is not repeatable`）。
- 页面每 1 秒拉一次 `hostState`，所以**表单只在第一次 `_applyForm` 时填**，否则会把正在输的内容冲掉；设备码输入框有焦点时也不覆盖。

### 实测（红米 `76d20fd8`，Android 11）

- `hostState` 原样打印出来：`pin=453639`（账号 `verifyCode`）、`pinFromAccount=true`、`customPin=` 空、`deviceCode=85f6fadb4e9967d5659c7c4a`、`mode=lan` / `modeText=局域网直连`、`port=8899`、`addr=192.168.1.133:8899`、`lanIp=192.168.1.133`、`tls=true`、`relayHost=192.168.1.1` / `relayPort=9000`、`fingerprint=EB:C4:…`、`rootOk=true`。
- 点底部按钮 → `dumpsys activity services` 出现 `com.vanta.remote/.host.HostService`、`isForeground=true`；再点一次服务消失。
- 全程 `logcat` 无 `FATAL` / `RenderFlex overflowed`。
- 卡片左右各 18dp（x 52–1028），PIN 文字 y 400–478、x 280–771，底部按钮 y 2120–2256。
## 2.4.5 背景改纯色（对齐 iOS）

去掉 Shell 上那层 `_AmbientGlowPainter`（深色模式底部两团蓝紫光、顶部一团淡光），背景改成 iOS 的两档纯色：

| 主题 | 之前 | 现在 |
|---|---|---|
| 深色 | `#000000` + 蓝紫柔光 | `#000000` 纯黑 |
| 浅色 | `#F4F5F8` | `#F2F2F7`（iOS `systemGroupedBackground`） |

柔光本来是给液态玻璃 Dock 折射用的，去掉后 Dock 靠自身的高光边、内阴影和选中块维持层次，黑色底上实测就一块中性灰玻璃（均值 RGB 42,42,42），不再泛蓝。

实测：左侧 x=10 整列纯黑（0,0,0），页面四边留白全部 `#000000`。

## 2.4.6 去掉 Dock 的手指按点高光

原实现里 `liquid_dock.dart` 在手势层下面叠了一层 `TouchGlowPainter`：以 `_touchPos` 为圆心、半径 `size.shortestSide * 1.6` 画一个 `BlendMode.plus` 的白色径向渐变，强度由 `_touchPress` 弹簧（`GlassSpringSpec.press`，1.0/1000/0.001）驱动，α 取 `palette.touchGlowAlpha`（深色 0.10 / 浅色 0.22）。效果是手指按下去时按点周围泛一圈白光。

已整层删除：

- `liquid_dock.dart`：删 `_touchPress` 弹簧、`_onTick` 里的 `| _touchPress.step(dt)`、`_onTapDown/_onTapUp/_onTapCancel/_onDragStart` 四处 `animateTo`，以及「手指按点高光」的 `Positioned.fill(CustomPaint(TouchGlowPainter(...)))`。`_touchPos` 保留（`_indexAt` 用）。
- `glass_painters.dart`：删 `TouchGlowPainter` 类与随之无用的 `import 'dart:ui' as ui;`。
- `glass_tokens.dart`：删 `touchGlowAlpha`。

按下反馈保留：`_drag.pressDown()` 仍让选中胶囊放大到 `1.08`、投影与内阴影加深，只是不再在按点打光。

验证（同一页按两处不同 x，比较整条 Dock 的横向亮度剖面）：按住 x=540 与按住 x=850 得到**完全相同**的剖面 `18.4 / 17.5 / 18.2 / 20.4 / 24.3 / 57.x / 23.9 / 25.8 / 25.8 / 24.8 / 21.5 / 17.0 / 11.9 / 9.1 / 8.0 / 9.0`，说明亮的部分不再跟随手指位置，中段那点抬升来自胶囊放大与条体变高（`barPressGrowPx = 16`），不是高光。

## 实测（Redmi K20 Pro / Android 11）

- 启动即深色 iOS 风格首页：VANTA Remote 品牌头、渐变 Hero「跨越距离，触手可及」、两张动作卡（开始远程控制 / 被控模式）、设备状态指标、最近连接空态
- 底部胶囊标签栏四个 tab：首页 / 设备 / 传输 / 设置，选中态蓝底白字
- 点「被控模式」→ 打开原生 `HostActivity` ✓
- 设置 → 账号与设备同步 → 打开原生 `AccountActivity` ✓
- 点 Hero「开始连接」→ 弹出底部连接面板（设备 IP/地址、端口 8899、局域网直连/公网中继分段控件）

## 与旧 Java 界面的关系

- `flutter_app/` 编译出的 APK 从 `FlutterMainActivity` 启动，是新的安卓端界面（2.2.0 起为 Flutter UI + Kotlin 原生层）
- 仓库根的 `AndroidManifest.xml` + `build.ps1` 属于已停止维护的 Java 界面版（最后 1.11），`build.ps1` 现在只会提示停止维护并退出；需要老源码请从 tag `android-v1.11` 检出
- 两套共用同一份 `src/`（协议、被控、注入、解码、账号）与 `res/`

## Kotlin 原生层（2.2.0）

- `src/com/vanta/remote/` 40 个文件已全部由 Java 迁到 Kotlin（约 11,000 行），0 个 `.java`；`probe/` 的空目录与旧 `build.ps1` 一并退役。
- Android 端 Gradle 配置：
  - `flutter_app/android/settings.gradle` 的 `plugins` 里加 `id "org.jetbrains.kotlin.android" version "2.1.10" apply false`
  - `flutter_app/android/app/build.gradle` 里 `plugins { id "org.jetbrains.kotlin.android" }`，`sourceSets` 加 `main.kotlin.srcDirs += ["../../../src"]`，`kotlinOptions { jvmTarget = "11"; freeCompilerArgs += ["-Xjvm-default=all"] }`
- 单独编译 Kotlin（排查语法，不用整包）：`cd flutter_app\android; .\gradlew.bat :app:compileDebugKotlin --console=plain`
- 迁移约定见 `docs/kotlin-migration-rules.md`；Java 原文件备份在 `out/_java-migration-backup/`（不入库）。
- 迁移时踩的坑：Kotlin 不允许行首二元运算符续行（`+ "..."` 会被当成一元加号，报 `Unresolved reference 'unaryPlus'`），必须把 `+` 留在上一行末尾；`getString(...)` 返回值可空；`setLineSpacing` 要 `Float`；`TextView.isTextSelectable` 只有 getter，得调 `setTextIsSelectable()`。

## 2.2.1 修复：点登录闪退（一加 Ace 5 / Android 16）

现象：设置页点「登录」进账号页，App 直接消失、没有任何提示。

栈（`logcat -b crash`）：

```
java.lang.RuntimeException: Unable to start activity ComponentInfo{com.vanta.remote/com.vanta.remote.ui.AccountActivity}: java.lang.ClassCastException: java.lang.Long cannot be cast to java.lang.String
  at android.app.SharedPreferencesImpl.getString(SharedPreferencesImpl.java:370)
  at com.vanta.remote.util.AccountStore.load(AccountStore.kt:57)
  at com.vanta.remote.ui.AccountActivity.render(AccountActivity.kt:105)
  at com.vanta.remote.ui.AccountActivity.onCreate(AccountActivity.kt:93)
```

根因：`vanta_account` 这份 SharedPreferences 里，某个 key（`uid` 那行）在个别机器上被存成了 **Long**（历史版本 / 系统备份恢复留下的同 key 不同型），`SharedPreferences.getString()` 遇到类型不符会直接抛 `ClassCastException`，而 `AccountActivity.onCreate → render → AccountStore.load` 全在启动路径上，于是整页崩掉。

修法（`src/com/vanta/remote/util/AccountStore.kt`）：

- 不再用 `getString/getLong` 直接取，改成 `p.all[key]` 取值后自行转换：`str()` 用 `toString()` 兜底、`lng()` 兼容 `Long/Int/String`；
- `healTypes()` 在发现类型不符时打 `W/VANTA` 日志并把整份状态按正确类型**重写一遍**，下次启动就正常了；
- 顺带把 `FlutterMainActivity` 里临时加的 `debug_open_account` 调试入口删掉。

排查手法：`adb shell dumpsys activity exit-info com.vanta.remote` 能直接看到 `reason=4 (APP CRASH(EXCEPTION))` 和退出时间，`logcat -b crash` 里才有完整栈（`logcat -b main` 常被冲掉）。

## 2.3.8 让开手势导航的小白条

用户反馈：「安卓的小白条会遮挡住 dock 栏」。

Dock 原来固定贴在 `bottom: 0`，只留 `bottomGap`（6dp），而系统手势条本身要占掉底部一块安全区，所以那一截被系统画的横线压住，滑动手势也容易被系统抢走。

修法是读 `MediaQuery.viewPadding.bottom`：

```dart
final double systemInset = MediaQuery.of(context).viewPadding.bottom;
final double gap = widget.bottomGap + systemInset;
```

- 整条 Dock 抬到安全区之上，`SizedBox` 高度同步 + gap
- 本机（Redmi K20 Pro）实测 `viewPadding.bottom = 16dp`：Dock 从 `y 2148..2313` 抬到 `2104..2274`，白色手势条在 `y 2315` 附近，两者不再重叠
- 因为 `SafeArea` 会清掉 `padding` 但保留 `viewPadding`，所以用的是 `viewPadding` —— 页面本身还是边到边铺满，只有 Dock 让位
## 2.3.7 只有一份内容，放大来自镜片

用户原话：「液体需要的是放大效果，不是在液体上再加一层选项」。

2.3.6 的放大是**叠上去的**：基础图标行照常画满整条栏，然后在胶囊里再画一份放大后的行 —— 胶囊是半透明的，两层图标同时可见，看起来就是「液体上加了一层」。

2.3.7 把这件事改成物理上唯一的一份：

- 新增 `ExcludeRRectClipper`（`Path.combine(difference)`），**先把基础行在胶囊范围内的那一段挖掉**
- 胶囊里只剩放大后的那一份，胶囊外只有原尺寸的那一份
- 所以任何位置都只有一份图标，"放大"完全来自镜片本身，而不是多画一层
- 静置时镜片就有 `1.10` 的放大（选中那一格本来就比旁边大），按住时到 `1.34`（`1.10 + 0.24 × press`）
- 胶囊填充透明度降到 `white@0.13 / 0.05`，让放大后的图标透出来，而不是被一层白雾盖住
## 2.3.6 选中项不染色，改成「镜片放大」

用户原话：「长按玻璃滑动时是放大折射 dock 栏的选项，不是再加一层蓝色的选项在液体玻璃上」。

之前 2.3.5 虽然只剩一层背景模糊，但选中项是靠**再画一遍蓝色的整行图标、裁到胶囊里**做出来的 —— 本质上还是「在玻璃上盖一层颜色」。2.3.6 换成物理上更像玻璃的做法：

- 删掉 accent 着色层，选中项不再变蓝（实测整条栏里 `b-r>50` 的像素数为 **0**）
- 改为把选中那一格**放大**：以胶囊中心为原点，`lens = 1 + 0.26 * press`，放大后的内容用胶囊形状裁剪 —— 像一块凸透镜把下面那一格顶起来，拖动时透镜跟着手指走
- 选中项靠「更亮的同色系」（暗色 `white@0.96` / 亮色 `#10131A`）+ 胶囊高亮区分，不用颜色
- 胶囊按下时的放大从 `78/54 = 1.444` 降到 `1.08`（54 → 58.3dp）：原来的值会让胶囊鼓出 60dp 的栏体、被 `CapsuleClipper` 裁掉，看起来像「整条栏突然全亮」；现在始终在栏内

实测（Redmi K20 Pro，1080×2340 @2.75）：

| 状态 | 字号包围盒 | 倍率 |
| --- | --- | --- |
| 静置 | 59 × 102 px | 1.000 |
| 按住 | 77 × 128 px | 1.305 / 1.255 |
| 拖到第 2 格 | 亮列峰值 x=431（第 2 格中心 434） | 跟随手指 |
## 2.3.5 砍成一层玻璃

2.3.4 的 Dock 看起来是「两层」，因为它真的画了两层：

1. **选中块自己又做了一次 `BackdropFilter`**（`blurPill 26`，还带 1.05 的放大）—— 一条栏里出现两个模糊面，视觉上就是「胶囊里套了个胶囊」。
2. **边缘折射带**（`RingClipper` + 第二遍 `BackdropFilter`，放大 1.16）—— 贴着内壁的一圈二次采样，加上 `GlassBarPainter` 里那条 13dp 的内壁亮带，读起来是第二道轮廓。

2.3.5 全部删掉：

- 整条栏只有**一次** `BackdropFilter`（`blurBar 22`）+ 一层薄色
- 选中块退化成同一层里的半透明高亮（`GlassPillPainter`：上亮下暗 + 镜面 + 1px 描边），**不再模糊**
- 删掉 `RingClipper` 折射带、删掉 `GlassBarPainter` 的内壁亮带，只留一圈 0.9px 描边（顶部亮、底部暗）
- 结构变成：`ClipPath(CapsuleClipper)` → Stack[ 模糊+填充 → 选中块高亮 → 描边 → 灰行图标 → accent 行裁到选中块 ]

代码上 `_container()`、`_pill()`、`_lensFilter()` 三个方法整体删除（`liquid_dock.dart` 573 → 513 行），`refraction` 参数保留但不再使用。
## 2.3.4 第四次：四格 Dock + 重做玻璃材质

前一版（2.3.3）的 Dock 在纯黑页面上「不像玻璃」，根因有三个，这一版逐个处理。

### 根因与对策

| 现象 | 根因 | 2.3.4 的做法 |
| --- | --- | --- |
| 栏体像一块灰板 | 页面底色纯黑，`BackdropFilter` 采到全黑，模糊等于没做 | 新增 `_AmbientGlowPainter` 柔光层，底部两团冷色（`#2E6BFF@26%` / `#7B67D8@20%`）常驻在页面和 Dock 之间，玻璃有东西可折射 |
| 竖向白到黑渐变太抢眼 | `barGradientTop white@7.5%` / `barGradientBottom black@16%`，实测栏内亮度 68→13 | 压到 `4.2%` / `10%`，实测 22→12，读起来是「有厚度」而不是「渐变条」 |
| 选中块对比不足、蓝色光晕多余 | 选中填充只有 `white@13%`；`AmbientBloomPainter` 三团蓝色径向光是非 iOS 的做法 | 选中块换成上亮下暗双段填充（`white@24% → @11%`）+ 1px 描边 `white@24%`；删掉 bloom |

### 新增「我的」页

Dock 从三格扩到四格：**控制 / 设备 / 设置 / 我的**（中文两字标签，`fontSize 11`）。第四页 `_ProfileTab`：

- 账号卡：渐变头像（未登录显示 `V`）、用户名、UID、管理/登录按钮、`已同步 N 台设备 · M 台在线`
- 本机卡：设备识别码（点击复制）、连接验证码（点击复制 + 刷新）、本机被控服务开关（`CupertinoSwitch`）
- 关于卡：版本 2.3.4、外观切换（深/浅）、原生诊断界面 v1.11

### 文件

```
lib/glass/glass_tokens.dart    GlassMetrics / GlassSpringSpec / GlassPalette
lib/glass/glass_painters.dart  RingClipper / GlassBarPainter / GlassPillPainter
lib/glass/liquid_dock.dart     四格装配 + L1b 边缘折射带
lib/main.dart                  _ProfileTab / _InfoRow / _LinkRow / _AmbientGlowPainter
```

### 尺寸（`GlassMetrics`）

`barHeight 62` · `pillHeight 54` · `bottomGap 8` · `sideMargin 14` · `blurBar 22` · `blurPill 26` · `refractionBand 13` · `refractionMagnify 1.16` · 图标 26dp · 标签 11sp。

### 实测（1080×2340 @440dpi）

- 栏体 `y=2147..2311`（164px = 60dp）、`x=39..1040`（1001px = 364dp），四格每格 244.7px
- 选中块随 tab 移动正确：控制页亮列 `x=181`、设置页 `x=680`、我的页 `x=900`
- accent 图标实测 `(10,132,255)` = `#0A84FF`
- 栏体中性区从「灰度 (18,18,18) 平铺」变成偏蓝的 `(40,44,54)`，与栏外 `(5,12,30)` 形成层次
- 竖向剖面 22→12（2.3.3 是 68→13）
## 2.3.3 液态玻璃 Dock 重构

2.3.2 已经把形状和弹簧做对了，但材质是「模糊 + 外扩折射带」的近似，且**在纯黑背景上几乎看不见**
（`VantaPalette.bg` = `#000000`，`BackdropFilter` 采样到的全是黑，玻璃没有内容可折射）。
2.3.3 按同一份 Kyant 源码重构为多文件模块，并补了「环境光」这一层。

### 文件拆分

| 文件 | 职责 |
| --- | --- |
| `lib/vanta_liquid_dock.dart` | 只 `export`，`main.dart` 的 import 不用改 |
| `lib/glass/glass_tokens.dart` | `GlassMetrics`（尺寸）/ `GlassSpringSpec`（弹簧）/ `GlassPalette`（配色） |
| `lib/glass/damped_drag.dart` | `Spring` 阻尼谐振子、`_VelocityTracker`、`DampedDrag`、`PanelSway` |
| `lib/glass/glass_painters.dart` | `CapsuleClipper` / `RRectClipper` / `BarSurfacePainter` / `PillSurfacePainter` / `AmbientBloomPainter`（`TouchGlowPainter` 已于 2.4.6 删除） |
| `lib/glass/liquid_dock.dart` | `VantaDockItem` + `VantaLiquidDock` 装配 |

### 三层渲染（与源码一一对应）

1. **L1 容器**：`ClipPath(CapsuleClipper)` → `BackdropFilter(blur 8 + matrix 1.03)` → 容器色 →
   `BarSurfacePainter`（顶部冷色光泽、45° 渐变描边 1.15px `BlendMode.plus`、底部内阴影 blur 5）→ 基础图标行。
2. **L2 选中块**：`Positioned` 到 `pillLeft`，绕自身中心 `_pivotMatrix` 缩放（`stretchedScaleX/Y`）→
   `BackdropFilter(blur 8 + matrix 1+0.06·press)` → 填充 `lerp(white@0.10, black@0.03, press)` →
   `PillSurfacePainter`（投影 blur 9、内阴影、45° 高光边、红/青双弧色散）。
3. **L3 着色行**：整行画成 `accent`，绕胶囊中心缩放后 `ClipPath(RRectClipper(pillRect))` 裁切，**盖在 L2 之上**。

> L2、L3 的顺序是 2.3.3 修的关键 bug：2.3.2 把着色行放在透镜**下面**，accent 图标被 `blur 8` 揉成
> `(57,91,127)` 的灰蓝，选中项反而比未选中项暗。现在着色行在透镜之上，实测选中图标恢复成
> `(0,145,255)` 纯 accent。

### 新增：环境光 AmbientBloom

`AmbientBloomPainter` 在 Dock 背后画三团 `BlendMode.plus` 径向渐变（暗色 `#397EFF`/`#7B67D8`/`#1E4FD8`，
alpha 0.34；亮色 `#7FA8FF`/`#B49CFF`/`#4C7BFF`，0.30），圆心随 `_drag.progress` 平移，高度 `barHeight×2.35`，
用 `Stack(clipBehavior: Clip.none)` 负 `bottom` 溢出。这样玻璃底下才有可折射的彩色光，而不是纯黑。

### 与源码的差异（有意为之）

- **整条栏都能拖**：源码只有胶囊能拖，这里用透明 `GestureDetector` 盖满（`HitTestBehavior.opaque`）。
- **参数改回源码原值**：图标 28dp、文字 12sp、间距 2dp（2.3.2 误用 26/11）。
- **没有真折射**：Flutter 3.24.5 的 `dart:ui` 只有 `ImageFilter.blur/dilate/erode/matrix/compose`
  （`flutter/bin/cache/pkg/sky_engine/lib/ui/painting.dart:3722-3755`），**没有 `ImageFilter.shader`**，
  AGSL 的 `content.eval()` 用不了，只能用 `compose(outer: matrix 放大, inner: blur)` 近似。

### 实测（红米 `76d20fd8`，1080×2340 @440dpi）

| 项目 | 期望 | 实测 |
| --- | --- | --- |
| 栏外框 | x 44..1036（margin 16dp） | 44..1035 ✓ |
| 胶囊 | 宽 322.7px，左 56 / 379 / 701 | 56..378、701..1024 ✓ |
| 按下放大 | 栏宽 ×1.0454 | 992 → 1036（×1.0444）✓ |
| 按下上移 | 顶边 −7dp = −19px | 2148 → 2131 ✓ |
| 选中图标 | `#0091FF` | `(0,145,255)` ✓ |
| 点/拖切换 | 吸附 + 触感 | 三格往返正确 ✓ |
| 异常 | 无 | logcat 无 `E/flutter`、无 `FATAL` ✓ |

## 2.3.2 液态玻璃 Dock 重做（照 Kyant0/AndroidLiquidGlass）

2.3.1 的 Dock 是「悬浮胶囊 + 自写惯性」，形状对但材质和运动都不到位。2.3.2 按
[Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)（分支 `kmp`）的
`LiquidBottomTabs.kt` / `DampedDragAnimation.kt` 逐条复刻，`lib/vanta_liquid_dock.dart` 整体重写。

### 对外 API（签名保持兼容）

```dart
class VantaDockItem {
  const VantaDockItem({
    required IconData icon,
    required String label,
    int badge = 0,
    IconData? activeIcon,     // 新增：选中态图标
  });
}

class VantaLiquidDock extends StatefulWidget {
  const VantaLiquidDock({
    super.key,
    required int index,
    required ValueChanged<int> onChanged,
    required List<VantaDockItem> items,
    bool isDark = true,
    double height = 64,       // 2.3.1 是 68
    EdgeInsets margin = const EdgeInsets.symmetric(horizontal: 20),
    double bottomGap = 6,     // 2.3.1 是 26
    bool refraction = true,
    bool animateOnTap = true, // 新增
  });
}
```

### 材质分层

| 层 | 做法 | 关键数值 |
| --- | --- | --- |
| 背面模糊 | `BackdropFilter(blur sigma 12)` | Kyant 用 8dp |
| 容器色 | dark `#17181D@66%` / light `#FAFAFA@40%` | 原版 dark 是 `#121212@40%`，纯黑背景上不可见，故提亮一档 |
| 边缘折射 | 外圈 10–14dp 再套一层 `blur sigma 26` + `white@5%`（`_RingClipper` 挖空中间） | 模拟玻璃边沿把光折进来 |
| 顶部反光 | 上 52% 高度的斜向线性渐变 `white@10% → 0` | — |
| 内阴影 | 描边 `3.5dp` + `MaskFilter.blur(2.6)` 下移 1.4 | 造厚度 |
| 高光描边 | 垂直渐变 `white@62% → white@10% → white@8%`，1.2dp | 上缘最亮 |
| 选中胶囊 | `white@16%`（按下淡到 `9%`）+ 自身投影 + 内阴影 + 高光 | 原版是 `Black@10%(light) / White@10%(dark)`，α 乘 `1-p` |
| 色散 | 按下时在胶囊边缘画红/绿两条 1dp 错位细弧 | `chromaticAberration=true` 的近似 |

### 运动（6 条弹簧，单 `Ticker` 驱动）

`_Spring` 是阻尼谐振子，等价于 Compose 的 `spring(dampingRatio, stiffness)`：
`damping = 2 * ratio * sqrt(stiffness)`，每帧 6 次子步半隐式欧拉积分。

| 弹簧 | dampingRatio | stiffness | 作用 |
| --- | --- | --- | --- |
| value | 1.0 | 1000 | 胶囊 x 位置（跟手、略有弹性滞后） |
| press | 1.0 | 1000 | 按压进度，驱动放大与透明度 |
| scaleX | 0.6 | 250 | 按下横向放大 |
| scaleY | 0.7 | 250 | 按下纵向放大 |
| velocity | 0.5 | 300 | 拖拽速度（归一化后 /10） |
| panel | 0.5 | 300 | 整条栏的横向摆动 |

- 按下：`press→1`、`scaleX/scaleY→78/56 = 1.3929`（原版 `pressedScale`），胶囊从 56dp 撑到 78dp，**故意溢出** 64dp 容器，这就是「鼓出来」的来源。
- 速度形变：`scaleX /= 1 - (v*0.75).clamp(-0.2, 0.2)`、`scaleY *= 1 - (v*0.25).clamp(-0.2, 0.2)` —— 快速右拖变宽变扁，慢拖几乎不变。
- 整条栏摆动：`panelOffset = 4dp * sign(f) * Curves.easeOut.transform(|f|)`，`f = panel/width` clamp(-1,1)；松手用同一条 bouncy 弹簧回 0。
- 拖拽累加在 **target** 上（`_value.target + dx/cellW`），不是当前动画值，否则滞后会滚雪球。
- 松手：`round(target)` 吸附 → `HapticFeedback.selectionClick()` → `onChanged`。
- 静止时 `Ticker.stop()`，不空转。

### 「胶囊内图标变 accent 色」怎么做的

Kyant 把隐藏的 accent 着色层录制成 backdrop 塞进胶囊；Flutter 里没有等价 API，改成**画两遍**：

1. 底层 `_rows(accent: false)` 用未选中配色画满整条；
2. 胶囊盖上去（半透明玻璃，压暗底下的图标 = 折射的近似）；
3. 顶层 `_rows(accent: true)` 用 `ClipPath(_PillClipper)` 裁成胶囊形状 + `Transform.scale(1 + 0.2*press)`，于是胶囊范围内变成 accent 色、按下放 1.2 倍。

`_PillClipper` 按 `(center, width*sx, height*sy)` 生成胶囊 Path，所以拖拽/形变时裁剪边界实时跟随。

### 实测（红米 `76d20fd8`，1080×2340 @440dpi，dp=2.75px）

模型读不了图，用 `out/_dock_geo.py` + `out/_dock_probe2.py` 采样核对：

- 静止：容器 `rgb(15,16,19)`、选中胶囊 `rgb(49,50,52)`、未选中图标 `rgb(183,184,187)`、选中图标 `rgb(0,145,255)` = `#0091FF` 精确。
- 胶囊几何：x `69..381`（cellW=316px）、y `2114..2268` = **154px = 56dp** 精确。
- 拖拽中（`input swipe 224 2190 856 2190 1600` 期间抓帧）：容器宽 966→1012px = **+4.5%**（`1 + 16/352.7 = 1.0454` 精确）；顶边 2103→2084 = **-19px = -7dp**，正好是 78dp 胶囊溢出 64dp 容器的一半（`(78-64)/2 * 2.75 = 19.25`）。
- 吸附：拖到第三格后胶囊 x `701..1010`（= `66 + 2*316` 起点 698）✓；点第二格 `385..694`（= `66+316`）✓。

配套改动（`lib/main.dart`）：三处页面 `ListView` 底部 `padding` 由 `172` 提到 `206`，因为 64dp 容器 + 按下时 78dp 溢出后 Dock 实际占位更高。
## 2.3.9 重复入口去重

同一个功能在多个页面各有一个按钮，容易让人以为状态没同步。这一版按"一个功能只留一处"收敛：

| 功能 | 之前 | 现在 |
| --- | --- | --- |
| 深浅色切换 | 首页头部图标、设置页开关、我的页"外观"行（3 处） | 只留 设置 → 外观主题模式 |
| 原生经典诊断界面 | 设置页底部按钮、我的页"原生诊断界面"行（2 处） | 只留 设置页底部按钮（2.4.8 起整个界面已删除） |
| 输入设备识别码登录 | 首页头部胶囊、设备页空态、我的页账号卡（3 处） | 只留 我的 → 账号卡（设备页空态保留，是未登录时的引导） |
| 被控服务开关 / 设备识别码 / 连接验证码 / 刷新 / 分享邀请 | 首页"允许控制本机"卡、我的页本机卡（2 份） | 只留 首页"允许控制本机"卡（功能最全，含分享邀请） |

首页头部因此只剩 Logo 与标题；我的页只剩账号卡与"版本"一行。顺带删掉了随之失效的 _InfoRow 组件与 _copy 辅助方法，flutter analyze 零告警。


## 2.4.0 设置搬进「我的」右上角

Dock 从四格收敛回三格（控制 / 设备 / 我的），设置改成「我的」页标题右侧的圆形齿轮按钮，点击后
`Navigator.push` 一个独立设置页 —— 设置本就是低频页面，占一格 Dock 不划算。

- `lib/main.dart` 的 `_VantaShellState.build`：`IndexedStack` 从 4 个子页减到 3 个，`items` 去掉「设置」。
- `_ProfileTab` 新增 `onOpenSettings` 回调，标题行改为 `Text('我的') + Spacer() + 38dp 圆形齿轮按钮`。
- 新增 `_SettingsScreen`：`AnimatedBuilder(animation: Listenable.merge([themeCtrl, ctrl]))` 包住
  `Scaffold`，顶部 48dp 返回条（`CupertinoIcons.chevron_back` + 居中「设置」），正文复用 `_SettingsTab`。
  必须同时监听两个 Notifier，否则在设置页里切主题、换编码器不会原地重绘（路由的 widget 是缓存的）。
- `_SettingsTab` 新增 `embedded` 参数：为 true 时不再画自己的「偏好设置」大标题与安全区留白，避免与返回条重复。

实测（红米 `76d20fd8`，1080x2340）：

| 项目 | 结果 |
| --- | --- |
| Dock 三格中心 | x `209 / 539 / 869`（`(364-8)/3` 均分） |
| 齿轮按钮 | `x 890..1040 / y 140..235`，38dp 圆 |
| 进设置页 | 设置内容从 y 585 起，底部无 Dock |
| 返回 | 点左上箭头回到「我的」，Dock 仍在、选中项不变 |

### 2.4.1 设置页去掉账号卡

账号在「我的」页已经有完整卡片（头像 / 用户名 / UID / 管理入口），设置页顶部那张「账号与云同步」是重复的，
直接删掉。删掉后设置页第一张卡是中继服务器与端口，整页少一张卡、短了约 200px。

## 2.4.2 过场动画：切 Tab / 进设置 / 开原生界面

三个层级都补上了过渡，全部可被打断、可反向，不改变任何业务逻辑。

### 切 Tab：`lib/motion/tab_cross_fade.dart`

`IndexedStack` 换成 `TabCrossFade`，380ms：

| 阶段 | 新页面 | 旧页面 |
| --- | --- | --- |
| 位移 | `slide=30dp × (1-easeInOutCubic)`，按切换方向从侧向滑入 | `-0.4×slide × easeInOutCubic`，反向退开 |
| 缩放 | `0.988 → 1` | `1 → 0.992` |
| 透明度 | `easeInOut over t∈[0.04,0.86]` | `1-easeInOut over t∈[0,0.68]` |

两个细节是调出来的，不是拍脑袋：

1. **透明度要铺满整段**。第一版用 `_ramp(t,0,0.62)` + `easeOut`，实测每帧差异在前 60ms 就冲到 11 上下然后骤降到 2
   —— 肉眼是「啪一下换掉再慢慢归位」。改成上面这组参数后最大帧差降到 2.1，曲线单调衰减（6.4→5.4→4.5→2.0→1.4→0.7→0.3），
   才是真的在「过渡」。
2. **页面必须挂住不重建**。每个子页始终在树上，不可见的用 `Offstage(offstage:true)` + `TickerMode(enabled:false)` 挂起，
   所以滚动位置、输入框里的字、设备列表状态都不会因为切 Tab 丢 —— 行为等价于原来的 `IndexedStack`。
   因为绘制顺序要「旧在下、新在上」，子页在 `Stack.children` 里的顺序会变，所以每层套了 `KeyedSubtree(key: ValueKey(index))`，
   重排时 Flutter 按 key 复用 Element，State 不会被重建。

### 进设置页：`lib/motion/route_motion.dart`

- `vantaSlideRoute`：`PageRouteBuilder`，进入 380ms / 退出 300ms（退出更干脆），`Offset(1,0) → 0` 配 `easeOutCubic`。
- `RouteParallax`：包住整个 Shell，读 `ModalRoute.of(context)!.secondaryAnimation`，被新页面压住时
  整体左移 26dp、缩小 1.4%、压暗 12% —— 前后页面有了纵深，才不会像两张贴纸叠一起。
- 用了自绘路由而不是 `CupertinoPageRoute`：后者的 `CupertinoPageTransition` 背景色取 `CupertinoColors.systemBackground`
  （跟随系统亮度），本 App 是自管深色主题，系统亮色时会闪白边。

### 开原生界面（控制 / 被控 / 账号）

Flutter 的通道跳原生 Activity 时默认是系统转场，各 ROM 表现不一。改成统一淡入淡出：

- `flutter_app/android/app/src/main/java/com/vanta/remote/ui/FlutterMainActivity.kt` 新增 `go(Intent)`，
  四个 `startActivity` 全走它，`overridePendingTransition(android.R.anim.fade_in, fade_out)`。
- `src/com/vanta/remote/ui/{AccountActivity,HostActivity,ControllerActivity}.kt` 各自 `override fun finish()` 里加同样的淡出，
  返回 Flutter 时也接得上。
- 没有为新界面新建 `res/anim/*.xml`，直接用系统自带的 `fade_in/fade_out`（300ms）—— 这几个界面里有两个是
  `SurfaceView` 全屏画面，滑动转场会闪黑，淡入淡出最稳。

### 实测（红米 `76d20fd8`，1080x2340 @440dpi，`screenrecord` + 逐帧差）

| 过场 | 连续运动帧 | 单帧最大差异 |
| --- | --- | --- |
| 切 Tab（2.4.2 调参后） | 110→122 ≈ 200ms 可见，尾部继续单调收敛 | 2.1 |
| 切 Tab（调参前） | 107→110 三帧冲完 | 11.3 |
| 进设置页 | `screenrecord` 测得 367ms 连续变化（配置 380ms） | 5.8 |
| 退出设置页 | 断开成 50+167ms 两段（配置 300ms） | 6.9 |

`flutter analyze` → No issues found。

## 2.4.8 删除原生经典诊断界面

2.3.9 去重之后，设置页底部还剩最后一个「切换至原生经典诊断界面 (v1.11)」按钮，点了会跳到 Java 时代的原生首页
`MainActivity`（主控/被控两张大卡片 + 最近连接 + root 状态）。这个界面早已被 Flutter 首页取代，只剩这个入口还能
看到它，这一版整条链路一起删掉：

| 位置 | 改动 |
| --- | --- |
| `flutter_app/lib/main.dart` | 删 `VantaController.openLegacyHome()`（`invokeMethod('openLegacyHome')`），删设置页最后的 `SizedBox(14)` + `Center(TextButton('切换至原生经典诊断界面 (v1.11)'))` 与「诊断与旧版入口」注释 |
| `flutter_app/android/app/src/main/java/com/vanta/remote/ui/FlutterMainActivity.kt` | 删 `"openLegacyHome" ->` 分支，通道注释里的方法列表收成 `openController / openHost / openAccount` |
| `flutter_app/android/app/src/main/AndroidManifest.xml` | 删 `<activity android:name=".ui.MainActivity" android:exported="false" />` |
| `src/com/vanta/remote/ui/MainActivity.kt` | 整个文件删除（15.8 KB，`class MainActivity : Activity()`） |

保留不动：`HostActivity` / `ControllerActivity` / `AccountActivity` 与它们共用的 `Ui.kt` —— 这三个界面仍是 Flutter
通过通道打开的原生页，只是不再有 Flutter 入口指向 `MainActivity`。仓库顶层的 `AndroidManifest.xml`（v1.11 Java 存档
清单）仍写着 `.ui.MainActivity`，那是历史存档，对应源码在 tag `android-v1.11`，不在本次范围内。

### 验证（红米 `76d20fd8`，1080x2340，2.4.8 / versionCode 45）

| 项目 | 结果 |
| --- | --- |
| `flutter analyze --no-pub` | No issues found |
| APK 清单 `aapt2 dump xmltree` | activity 只剩 `FlutterMainActivity` / `HostActivity` / `AccountActivity` / `ControllerActivity` |
| `classes.dex` + 4 个 `libapp.so` 全文扫描 | 无 `MainActivity`、无 `openLegacyHome`、无 `切换至原生经典诊断界面`、无 `诊断与旧版入口`（AOT 快照里字符串都没了，说明没有任何代码路径还会渲染它） |
| `am start -n com.vanta.remote/.ui.MainActivity` | `Error: Activity class {com.vanta.remote/com.vanta.remote.ui.MainActivity} does not exist.` |
| 设置页截图逐行扫描 | 只剩两张卡：y 250–802（中继服务器/端口）与 y 841–1465（画面编码 / 外观主题 / 自动锁屏），1465 以下到手势条之间整片纯背景，原按钮位置无任何文字 |
| 冷启动 + logcat | 无 `FATAL` / `E/flutter`；Dock 三格切换、我的页、进设置页、返回都正常 |
| 首页对比 2.4.7 | 同一张 `控制` 页截图逐块亮度一致，改动没有波及首页 |

## 2.4.9 首页「高级被控」入口移进设置页

`控制` 页验证码卡下面那条遥测指标原本是三格并排：`在线节点` / `硬件解码` / `高级被控`，第三格写着「配置 · Root/权限 →」，
点了跳被控端页。被控端属于「配一次就不常动」的设置类入口，留在首页占着最显眼的一格不合适，这一版把它整格挪进设置页：

| 位置 | 改动 |
| --- | --- |
| `flutter_app/lib/main.dart` `_DashboardTab` | 遥测行只剩 `在线节点` + `硬件解码` 两格（`Expanded` 各占一半）；`_DashboardTab` 的 `onOpenHost` 字段与构造参数一并删除，`_MetricTile` 的 `highlight` 参数随之删除（唯一使用者就是被删的那格） |
| `flutter_app/lib/main.dart` `_SettingsScreen` / `_SettingsTab` | 两个类都新增 `required VoidCallback onOpenHost`，由 Shell 传入 `_openHost`（和账号页一样，返回后 `syncNativeState()`） |
| `flutter_app/lib/main.dart` 设置页列表 | 列表最上方新增一张入口卡：`accentSoft` 圆形底 + `bolt_horizontal_circle_fill` 图标、标题「高级被控」、副标题运行中显示「被控服务运行中 · 验证码 xxxxxx」否则「Root 注入、权限与传输方式等被控端设置」、右侧 `chevron_forward`；整卡 `GestureDetector` + `HapticFeedback.selectionClick()` 后打开 `HostScreen` |

设置页现在的顺序：**高级被控** → 中继服务器节点 → 视频解码与交互。

### 验证（红米 `76d20fd8`，1080x2340，2.4.9 / versionCode 46）

| 项目 | 结果 |
| --- | --- |
| `flutter analyze --no-pub` | No issues found（删 `highlight` 前先报了一条 `unused_element`，删掉后清零） |
| APK 体积 | 47.2 MB（49,521,536 B），与 2.4.8 基本持平 |
| 首页遥测行 | `_ascii.py` 亮度图同一行只剩两块（2.4.7 同位置是三块），列边界为两等分 |
| 设置页 | 三张卡：y 260–450（高级被控入口）、490–1030（中继服务器）、1080–1690（视频解码与交互）；入口卡内可见 `accent` 蓝色（57,126,255）图标块与右侧 `chevron_forward` |
| 点入口卡 | 进入 `HostScreen`（底部蓝色「启动/停止被控服务」大按钮、被控开关与选项卡都在），`adb shell input keyevent 4` 返回后仍是设置页 |
| 冷启动 + logcat | 无 `FATAL` / `E/flutter` / `PlatformException` |
| 主题 | 深色下卡片 `#1C1D22`、页面纯黑，与 2.4.8 一致 |

## 2.4.10 取消 Dock 玻璃的镜面反光

需求：Dock 那条玻璃看着「在反光」，去掉。

改动（Glass 只有 4 个文件，反光只来自两个椭圆）：

| 文件 | 改动 |
| --- | --- |
| `flutter_app/lib/glass/glass_painters.dart` | `GlassBarPainter` 删掉横贯栏体上半部的镜面椭圆（`barSpecular`，`Rect.fromLTWH(w*0.10, -h*0.55, w*0.80, h*1.1)`，blur 6，透明度 0.30/0.92），顺带删掉只为它服务的 `press` 字段；`GlassPillPainter` 删掉选中块上沿那条亮带（`pillSpecular`，blur 3，0.55/0.60） |
| `flutter_app/lib/glass/glass_tokens.dart` | 删除 `barSpecular` / `pillSpecular` 两个色板项（反光没了，留着只会诱人再画回去） |
| `flutter_app/lib/glass/liquid_dock.dart` | 调用改为 `GlassBarPainter(palette: p)`；层级图注释去掉「镜面」 |

保留的（这些不是反光，是玻璃的形）：竖向明暗（`barGradientTop/Bottom`，顶部亮、底部压暗）与 1px 描边（`barStrokeTop/Bottom`，深色下上亮下暗、浅色下是深色发丝线）—— 删掉它们整条栏会和纯黑页面糊在一起。

### 验证（红米 `76d20fd8`，1080x2340，2.4.10 / versionCode 47）

Dock 物理位置 y 2103–2273，取栏体空白处 x 300–780 的行平均亮度：

| 位置 | 2.4.9 | 2.4.10 | 说明 |
| --- | --- | --- | --- |
| 顶边 y=2104 | 108 | 93 | 只剩 1px 描边（白 .30 压在栏体上 ≈ 93） |
| 栏体 y=2108 | 43 | 22 | 镜面椭圆原来给整个上半部加了约 +22 亮度 |
| 栏体 y=2120 | 47 | 23 | — |
| 选中块上沿 y=2116 | 127 | 83 | 选中块亮带（白 .55）已删，只剩填充 + accent 图标 |
| 栏体下部 y=2200 | 35 | 33 | 本来就没反光，基本不变 |

| 项目 | 结果 |
| --- | --- |
| `flutter analyze --no-pub` | No issues found |
| APK 体积 | 47.2 MB，与 2.4.9 持平 |
| 浅色主题 | 页面 `#F2F2F7`、Dock 顶边为深色发丝线（229），栏内 245–247，不再有白色亮弧；`out\v250-dock-cmp-light.png` 为 2.4.7 与 2.4.10 的浅色 Dock 上下对比 |
| 冷启动 + logcat | 无 `FATAL` / `E/flutter` / `PlatformException` |
| 主题 | 验证后已切回深色（用户原设置） |

## 2.4.11 传输方式挪到首页

需求：传输方式挪到主界面。「自动 / 局域网 / 中继」三段选择器原来藏在「高级被控」页的「传输方式」卡里，改远端前要先开高级被控再改完回来，来回一次；被控要开服务时它就在首页 —— 于是把它挪进首页「允许控制本机」卡片，验证码栏下方。

改动：

| 文件 | 改动 |
| --- | --- |
| `flutter_app/lib/main.dart` | 卡片 2 追加一行「传输方式」标签 + 右侧当前模式短句（自动「局域网优先，失败走中继」/ 局域网「仅局域网直连」/ 中继「公网中继」），下面一个 `CupertinoSlidingSegmentedControl`（自动/局域网/中继）；`VantaController` 加 `hostMode` 字段与 `setHostMode()`（写通道 `hostSave` 只带 `{'mode': m}`），`syncNativeState()` 从 `getStatus` 里读 `hostMode` |
| `flutter_app/android/app/src/main/java/com/vanta/remote/ui/FlutterMainActivity.kt` | `statusMap()` 追加 `hostMode` 键（`hostPrefs` 的 `host_mode`，白名单收成 auto/lan/relay）——`getStatus` 是首页数据源 |
| `flutter_app/lib/host_screen.dart` | 分段控件从「传输方式」卡删除；卡片改题「网络与端口」，副文案「传输方式改在首页『允许控制本机』卡片里选择，当前：xxx」（`modeText` 来自 `hostState`/`hostStateMap()`）；端口、中继地址、TLS、设备码留在原处；文件末尾的 `_segLabel` 辅助函数删除 |
| `flutter_app/lib/main.dart`（设置页） | 高级被控入口副文案「Root 注入、权限与传输方式」→「Root 注入、权限与网络端口」 |

数据流：选择器 → `ctrl.setHostMode('lan')` → 通道 `hostSave`（只带 mode 键）→ Kotlin `saveHostForm` 里 `if (args.containsKey("mode"))` 才写 `host_mode`（`fy.xml`），其余表单项不受影响。下次任何 `getStatus`（包括冷启动首页）都会带回当前值。

### 验证（红米 `76d20fd8`，1080x2340，2.4.10 → 2.4.11 / versionCode 48）

| 项目 | 结果 |
| --- | --- |
| `flutter analyze --no-pub` | No issues found |
| 构建与安装 | 75.8s，47.2 MB；`adb install -r` Success，versionCode=48 |
| 首页控件位置 | 「允许控制本机」卡内验证码栏下方 y≈1552–1700：传输方式标签行 + 三段控件（x107–980，拇指块在「自动」段），`out/v251-home.png` |
| 三段点击 | 点「中继」→ `fy.xml` `host_mode=relay`、拇指第 3 段；点「局域网」→ `lan`、第 2 段；点「自动」→ 回 `auto`、第 1 段（`out/v251-tap1/2/3.png`） |
| 冷启动持久化 | 设 `lan` → `am force-stop` 冷启动 → 首页拇指仍在第 2 段、右侧短句「仅局域网直连」、`fy.xml` 保持 `lan`（`out/v251-persist.png`），随后已恢复 `auto` |
| 高级被控页 | 「网络与端口」卡无分段控件（全页扫描无拇指块），显示「传输方式改在首页…当前：自动 · 局域网优先，失败走中继」；端口等表单原样，`out/v251-host.png` |
| logcat | 无 `FATAL` / `E/flutter` / `PlatformException` |


## 2.5.0 平板适配（自动识别平板 / 手机）

需求：平板上的 UI 也要适配，自动识别平板和手机，版本升到 2.5。

判定：`lib/ui/adaptive.dart` 用**最短边 ≥ 600dp** 判定平板（横竖屏切换时最短边不变，折叠屏展开态也算平板），≥ 900dp 视为宽屏可并排两栏。

改动：

| 文件 | 改动 |
| --- | --- |
| `flutter_app/lib/ui/adaptive.dart`（新增） | `VantaAdaptive.isTablet/isWide/contentMaxWidth/pageInsets/dialogWidth`；`VantaSplitRow` 宽屏左右并排、窄屏上下堆叠 |
| `flutter_app/lib/main.dart` | 首页两张主卡片抽成 `_connectCard(p, ctrl)` / `_hostCard(p, ctrl)`，外面套 `VantaSplitRow`（宽屏并排、手机竖排）；首页/设备/我的/设置四个 ListView 的左右留白改用 `VantaAdaptive.pageInsets`（平板上内容列夹到 860dp 居中）；「我的」版本号改成 `kVantaVersion` 常量并升到 2.5.0（原来硬编码 2.3.9） |
| `flutter_app/lib/host_screen.dart` | 被控页正文用 `VantaAdaptive.pageInsets(context, top: 14, bottom: 24)`；顺手删掉 2.4.15 之后已失效的 root 门禁（`gated` / `_rootGate` / `_recheckRoot` / `_rootChecking`），清掉 dead_code 警告 |
| `flutter_app/lib/account_screen.dart` | 登录页、已登录页两个 ListView 改用 `VantaAdaptive.pageInsets`（top 24 / 18，bottom 40） |
| `flutter_app/lib/glass/liquid_dock.dart` | 底部 Dock 外层加 `Center + ConstrainedBox(maxWidth: 560)`，平板/横屏不再拉满整屏，仍保留左右 `widget.margin` |
| `flutter_app/pubspec.yaml`、`flutter_app/android/app/build.gradle` | `version: 2.5.0+53`、`versionCode 53`、`versionName "2.5.0"` |

行为：手机上所有页面与 2.4.15 完全一致（左右 18dp 留白）；平板竖屏内容列 860dp 居中；平板横屏（≥900dp）首页「控制远程设备」与「允许控制本机」并排，Dock 收窄居中。

### 验证（MuMu，`wm size` 模拟）

| 项目 | 结果 |
| --- | --- |
| `flutter analyze lib` | No issues found |
| 手机 1080x2340 / 440dpi | 首页内容左右边距 50px≈18dp，与原版一致 |
| 平板竖屏 1600x2560 / 320dpi（800dp 宽） | 单列、内容贴 18dp 边距（860dp 列宽大于屏宽，不再额外留白） |
| 平板横屏 2560x1600 / 320dpi（1080dp 宽） | 内容列左右各留 220px≈110dp、内容宽 1720px≈860dp 居中；首页两张主卡片中间出现 28px≈14dp 的竖向缝隙（左右并排生效）；Dock 宽 1062px≈531dp 居中（`out/tab_dash_wide.png`） |
| 溢出/异常 | 三种尺寸下 logcat 均无 `RenderFlex overflowed` / `FATAL` / `E/flutter` |

## 2.5.4 删除安卓顶部栏

截图里的「VANTA 品牌 + 汉堡菜单 + 搜索 + 头像」那条 48dp 毛玻璃顶部栏整条删除：

| 文件 | 改动 |
| --- | --- |
| `flutter_app/lib/main.dart` | 删 `_VantaAppBar`、`_MarkPainter`、`_DeviceSearchSheet`、`_showMenu`、`_openSearch`，shell Stack 里去掉顶部 `Positioned`；控制/设备/我的三页的顶距各自改用 `MediaQuery.padding.top` 加原来的间距 |
| `flutter_app/lib/dashboard_screen.dart` | 「远程控制」大标题的顶距同理改为 `padding.top + 8` |

行为变化：搜索设备入口随栏一起消失（设备页仍可直接点行连接）；被控入口在「控制」页与设置里，账号/设置在「我的」页。

## 2.5.5 设置平铺进「我的」页

「我的」右上角的齿轮按钮和它推出来的独立设置页（`_SettingsScreen`，返回条 + `_SettingsTab(embedded: true)`）都删了，三块设置内容按原顺序直接排在「我的」账号卡下面：

| 文件 | 改动 |
| --- | --- |
| `flutter_app/lib/main.dart` | 删 `_openSettings`、`_SettingsScreen`、`_SettingsTab.embedded`；`_SettingsTab.build` 由 `ListView` 改为 `Column`（不再自带页面留白与标题）；`_ProfileTab` 去掉右上角齿轮，在账号卡与关于卡之间插入 `_SettingsTab(...)`，参数改为 `onOpenHost` |
| 版本 | `pubspec.yaml` `version: 2.5.5+58`、`build.gradle` versionCode 58 / versionName "2.5.5"、`main.dart` `kVantaVersion = '2.5.5'` |

验证（MuMu 127.0.0.1:16384，1600x900）：`flutter analyze --no-pub lib` 无问题；`lint-tokens` 全部通过；release APK 47.5MB 安装后启动，「我的」页 OCR 依次可见 `我的 / 未登录 / 高级被控 / 中继服务器节点 / 视频解码与交互`，页面顶部无 VANTA 栏、右上角无齿轮按钮。

## 2.5.6 移除「高级被控」入口

2.4.9 挪进设置页顶部的「高级被控」入口卡（点了跳 `HostScreen`）整块删除，设置区（现平铺在「我的」页）只剩「中继服务器节点」与「视频解码与交互」两张卡。

| 文件 | 改动 |
| --- | --- |
| `flutter_app/lib/main.dart` | 删 `_SettingsTab` 里的高级被控入口卡及其后的间距；删 `_openHost()`、`_ProfileTab`/`_SettingsTab` 的 `onOpenHost` 参数与传递；删 `import 'host_screen.dart'`；`setHostMode` 注释「仍归高级被控页管」→「仍由原生被控端设置管理」 |
| 版本 | `pubspec.yaml` `version: 2.5.6+59`、`build.gradle` versionCode 59 / versionName "2.5.6"、`main.dart` `kVantaVersion = '2.5.6'` |

`host_screen.dart` 文件保留但当前已无 Flutter 入口（`VantaController.toggleHostService` 失败时仍会走原生 `openHost` 兜底）。

验证（MuMu 127.0.0.1:16384，1600x900）：`flutter analyze --no-pub lib` 无问题；`lint-tokens` 全部通过；release APK 47.3MB 安装后，「我的」页 OCR 只剩 `我的 / 未登录 / 中继服务器节点 / 视频解码与交互`，无「高级被控」字样。

## 2.5.7 主题切换圆形扩散动效

点主题开关时，新主题从开关位置向外扩散成一个圆，800ms 铺满全屏（旧界面先拍快照盖在最上层，在快照上按进度挖洞，露出下面的新主题）。

| 文件 | 改动 |
| --- | --- |
| `flutter_app/lib/theme_reveal.dart`（新增） | `vantaRevealKey` GlobalKey + `ThemeReveal.run({context, globalPosition, applyTheme, duration 800ms, startRadius 14, overshoot 1.08})`：`MediaQuery.disableAnimations` / 锚点缺失 / `toImage` 失败时瞬时切换；`_running` 互斥防叠层；快照 `toImage(pixelRatio: min(dpr, 2.0))`，`OverlayEntry` 盖满屏，`await endOfFrame` → `applyTheme()`，动画结束 remove + 下一帧 dispose 图片；曲线 `Cubic(0.25, 1, 0.4, 1)`，`_HoleClipper` 用 `Path.combine(difference, 全屏, 圆)` 挖洞 |
| `flutter_app/lib/main.dart` | 加 `import 'theme_reveal.dart'`；`MaterialApp.builder` 挂 `RepaintBoundary(key: vantaRevealKey, child: child!)`；`_SettingsTabState` 加 `Offset? _themeTapAt`，主题开关包 `Listener(onPointerDown: (e) => _themeTapAt = e.position)`，`onChanged` 调 `ThemeReveal.run(globalPosition: _themeTapAt ?? 屏幕中心, applyTheme: widget.themeCtrl.toggle)` |
| 版本 | `pubspec.yaml` `version: 2.5.7+60`、`build.gradle` versionCode 60 / versionName "2.5.7"、`main.dart` `kVantaVersion = '2.5.7'` |

实现坑（交付稿里就有）：`_RevealLayerState.build` 里半径若在 `AnimatedBuilder` 外部按 `_progress.value` 计算，只有外层 `build` 的那一次值（14px），动画期间洞不会变大，800ms 内一直是旧快照、结束瞬间跳新主题。半径必须在 `AnimatedBuilder.builder` 内按当前进度重算（已修）。

验证（MuMu 127.0.0.1:16384，1600x900）：`flutter analyze --no-pub lib` 无问题；`lint-tokens` 通过；release APK 安装后从「我的 → 外观主题模式」开关切换，中途截图采样 `(900,550)/(500,250)/(20,880)` 已变浅色 `(242,242,247)`、`(50,50)` 仍是旧深色 `(0,0,0)`，下一张全屏浅色 → 圆形扩散生效。

## 2.5.8 主题切换按钮移到「我的」右上角

与桌面端一致：主题切换是单按钮操作，不再占设置区一整行。「我的」右上角加太阳/月亮圆形按钮（40dp，`p.card` 底 + 描边），点它触发 2.5.7 的圆形扩散，圆心取按下位置；设置区「视频解码与交互」卡里的「外观主题模式」整行（标题 + 当前主题文案 + CupertinoSwitch）连同 `_themeTapAt` 字段一起删掉。

| 文件 | 改动 |
| --- | --- |
| `flutter_app/lib/main.dart` | 新增 `_ThemeToggleButton`（`Semantics(container: true, button: true, label: '切换到浅色/深色外观')` + `GestureDetector(onTapDown)` 调 `ThemeReveal.run(context, globalPosition, applyTheme: themeCtrl.toggle)`，图标 `CupertinoIcons.sun_max` / `CupertinoIcons.moon`）；`_ProfileTab` 标题行改 `Row(Expanded(Text('我的')), _ThemeToggleButton(...))`；`_SettingsTab` 删除主题开关那一行（`Divider` 保留到编码器与自动锁屏之间）与 `_themeTapAt` 字段 |
| 版本 | `pubspec.yaml` `version: 2.5.8+61`、`build.gradle` versionCode 61 / versionName "2.5.8"、`main.dart` `kVantaVersion = '2.5.8'` |
| `tools/publish.ps1` | 新增 `-NoLocalInstall` 开关；桌面端发版后自动静默安装到注册表里已安装的 VANTA 目录（`Install-LocalDesktop`：查 HKCU Uninstall 的 `DisplayName -eq 'VANTA'` → `InstallLocation` → `/S /D=<dir>`，安装后打印 ProductVersion） |

验证（MuMu 127.0.0.1:16384，1600x900）：`flutter analyze --no-pub lib` 无问题；release APK 安装后「我的」页 OCR 已无「外观主题模式」「当前：高级石墨黑」两行，右上角按钮语义节点为 `切换到浅色外观`（点击点以按下位置为圆心，圆形扩散沿用 2.5.7 实现）。

