# 安卓端 Flutter UI（iOS 风格）

按 `VANTA_Flutter_Android_仿iOS.zip` 的设计实现：黑/白双主题、底部胶囊标签栏、圆角分组卡片、
渐变 Hero 卡。界面在 Flutter，远控能力仍由现有 Java Activity 提供（MethodChannel 桥接）。

## 目录

```
flutter_app/
  lib/main.dart                         全部 UI（首页/设备/传输/设置 + 连接弹层）
  lib/vanta_liquid_dock.dart            底部液态玻璃 Dock（2.3.1 起，自包含单文件）
  android/                              独立 Gradle 工程（applicationId com.vanta.remote）
    app/src/main/AndroidManifest.xml    启动页 = FlutterMainActivity，其余 Activity 仍是原生版
    app/src/main/java/.../FlutterMainActivity.kt   MethodChannel "vanta/native"
  sourceSets 引用仓库根目录的 ../src 和 ../res（复用全部 Kotlin 远控代码）
```

桥接方法：

| Flutter 调用 | 原生行为 |
|---|---|
| `openController` | 打开 `ControllerActivity`，可带 host/port/pin/relay/deviceCode/tls |
| `openHost` | 打开 `HostActivity`（内含 root 检查） |
| `openAccount` | 打开 `AccountActivity`（账号体系） |
| `openLegacyHome` | 打开旧的 `MainActivity` |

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
# Gradle assembleRelease 会自动归档到 D:\deepseek\VANTA-安装包\安卓-Flutter\
```

## 已踩过并修掉的坑

1. **Flutter 3.50 与设计包不兼容**：Flutter 3.50 要求 Gradle ≥ 9.3.1，而设计包是 AGP 8.6.1/Gradle 8.12 → 降级用 Flutter 3.24.5。
2. **v1 embedding 报错**：设计包 manifest 缺 `<meta-data android:name="flutterEmbedding" android:value="2" />`，补上即可。
3. **shrinkResources**：`minifyEnabled false` 时不允许 shrinkResources，显式关掉。
4. **签名**：`storeFile` 相对路径写成 `../../../tools/debug.keystore`（从 app 模块往上 3 级是仓库根），与现有 APK 共用 debug 证书，可覆盖安装。
5. **图标名**：`CupertinoIcons.gearshape_fill` / `paintpalette` 在 Flutter 3.24 不存在，换成 `settings` / `paintbrush_fill`。
6. **中文用户目录**：pub 缓存放在 `C:\Users\张天淼\...` 时 Kotlin 编译器报 `source file not found: C:\Users\u5F20u5929u6DFC\...`，改用 ASCII 的 `D:\1ruanjian\vanta-dev\pub-cache` 解决；同时在 gradle.properties 里指定 `-Dfile.encoding=UTF-8`。
7. **Gradle/Maven 自建镜像**：`D:\1ruanjian\vanta-dev\gradle-home\init.d\mirrors.gradle` 把插件与依赖仓库指向阿里云；wrapper 指向腾讯镜像。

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

## 2.3.1 液态玻璃底部导航（`lib/vanta_liquid_dock.dart`）

原来的底部是「68dp 悬浮胶囊 + 3 个 `_buildNavPill`」，2.3.1 换成一个自绘的液态玻璃 Dock。

对外 API：

```dart
class VantaDockItem {
  const VantaDockItem({required IconData icon, required String label, int badge = 0});
}

class VantaLiquidDock extends StatefulWidget {
  const VantaLiquidDock({
    super.key,
    required this.index,
    required this.onChanged,        // ValueChanged<int>
    required this.items,            // List<VantaDockItem>
    required this.isDark,
    this.height = 68,
    this.bottomGap = 26,
    this.margin = const EdgeInsets.symmetric(horizontal: 20),
    this.refraction = true,
  });
}
```

实现要点：

- 动画：`TickerProviderStateMixin` + `AnimationController(300ms)`，松手时用 `Curves.easeOutBack` 吸附到最近格；`Ticker` 每帧把速度乘 `0.94` 衰减（液体惯性）。
- 按压换算：从指针位置反推「虚拟格中心」`_center`，据此把 Dock 横向撑开最多 +20%、上下各 +4px，并给圆角加不对称形变（`_flow = (velocity / 1000).clamp(0, 0.07)`，前沿圆角大、后沿小）。
- 玻璃层：`BackdropFilter(blur 20)` + 半透明填充 + 1px 高光描边 + 外阴影；选中格再叠一层 `p.accent.withValues(alpha: .22)` 的胶囊。
- 折射：`_refractionLayers()` 在 Dock 上/下沿各画一条渐变高光，模拟厚玻璃边缘。
- 松手吸附：`(_center / _cellW).floor().clamp(0, n - 1)`，然后 `HapticFeedback.selectionClick()` + `onChanged(i)`。
- 布局约束：Dock 自己吃 `MediaQuery.padding.bottom`（`bottomGap + bottomInset`），所以放进 `Positioned(left: 0, right: 0, bottom: 0)` 即可，**不要**再套 `left/right: 20`（横向边距由内部 `margin` 负责）。

配套改动（`lib/main.dart`）：

- 三处页面 `ListView` 的 `padding` 末位从 `110` 提到 `172`，否则滚到底时最后一张卡会钻进 Dock 底下（实测 Dock 顶边在 y≈2178 / 屏高 2340）。
- 删除旧的 `bottomInset` 变量与整个 `_buildNavPill(...)` 方法。

验证方法（模型不能读图时）：

```powershell
adb shell screencap -p /sdcard/x.png; adb pull /sdcard/x.png out/x.png   # 注意别用 exec-out >，PowerShell 会把 CRLF 写坏 PNG
```

再用 Pillow 按等宽三格统计亮度：选中格 `avgL≈39`、另两格 `≈22`；点第三格后 `avgL≈32 / bright 1825`，说明高亮确实跟随；点回第一格与初始截图差异 `0.0%`。

