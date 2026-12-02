# 安卓端 Flutter UI（iOS 风格）

按 `VANTA_Flutter_Android_仿iOS.zip` 的设计实现：黑/白双主题、底部胶囊标签栏、圆角分组卡片、
渐变 Hero 卡。界面在 Flutter，远控能力仍由现有 Java Activity 提供（MethodChannel 桥接）。

## 目录

```
flutter_app/
  lib/main.dart                         全部 UI（首页/设备/传输/设置 + 连接弹层）
  android/                              独立 Gradle 工程（applicationId com.vanta.remote）
    app/src/main/AndroidManifest.xml    启动页 = FlutterMainActivity，其余 Activity 仍是 Java 版
    app/src/main/java/.../FlutterMainActivity.java   MethodChannel "vanta/native"
  sourceSets 引用仓库根目录的 ../src 和 ../res（复用全部 Java 远控代码）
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

- `flutter_app/` 编译出的 APK 从 `FlutterMainActivity` 启动，是新的安卓端界面（versionName 2.0.0）
- 仓库根的 `AndroidManifest.xml` + `build.ps1` 仍然可以编出旧的纯 Java 界面 APK（1.9），保留备用
- 两套共用同一份 `src/`（协议、被控、注入、解码、账号）与 `res/`
