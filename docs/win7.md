# Windows 7 兼容版（Java 桌面端）

Tauri 版跑不了 Win7：Rust 1.78 起不再支持 Win7，WebView2 在 Win7 上也被微软停止支持。
所以 Win7 用**纯 Java 桌面端**（Swing），只需要 Java 8，Win7 SP1 原生支持。

## 产物

打包出完整包与 Lite 包后运行 `powershell -NoProfile -ExecutionPolicy Bypass -File tools\archive-win7.ps1`，归档到 `D:\deepseek\VANTA\VANTA-安装包\Windows 7\`；仓库 `out/` 的源包保留。

| 包 | 内容 | 大小 |
|---|---|---|
| `VANTA-PC-2.5-win7-full.zip` | jar + 自带 JRE8 + ffmpeg.exe | 77 MB |
| `VANTA-PC-2.5-win7-lite.zip` | jar + 自带 JRE8（无 ffmpeg，回退 JPEG 直传） | 38 MB |

解压任意目录，双击 `VANTA PC.bat` 即可。运行时是 Temurin JRE 8（`runtime/`），
用户机器不需要装 Java。

## 构建方法

```powershell
# 1) 按 Java 8 目标编译（JDK 25 也能编，--release 8 会卡住所有新 API）
javac --release 8 -Xlint:-options -encoding UTF-8 -d out\pc8\classes `
      (Get-ChildItem pc\src -Recurse -Filter *.java).FullName `
      (Get-ChildItem src\com\vanta\remote\net -Filter *.java | Where-Object Name -ne 'AccountClient.java').FullName

# 2) 打 jar
jar --create --file out\pc8\vanta-pc.jar --main-class com.vanta.pc.VantaPc -C out\pc8\classes .

# 3) 取 JRE8（Adoptium API，下载后校验 sha256）
#    https://api.adoptium.net/v3/assets/latest/8/hotspot?architecture=x64&image_type=jre&os=windows

# 4) 组装 + 打包
#    vanta-pc.jar + runtime\ + ffmpeg.exe + VANTA PC.bat + 说明.txt → zip
```

## 已验证

- `javac --release 8` 零错误（68 个 class），证明没有用到 Java 8 之后的 API
- 用包内 `runtime\bin\java.exe`（1.8.0_514）启动成功，界面正常：标题栏 `VANTA远程桌面 v2.5`、
  侧栏（我的设备 / 远程协助 / 设置）、远程协助页（本机识别码、监听端口 9200）
- lite 包解压后同样启动成功

## 账号体系（2.5 起）

Win7 版也接了统一账号服务（和 Tauri 0.5 / 安卓 1.9 同一套接口）：

- 「我的设备」页顶部是账号卡：用户名 / 密码 → 登录 / 注册；登录后显示用户名、uid、剩余天数、刷新设备、退出登录
- 账号设备列表：名字、在线状态、设备 ID、验证码；点「连接」先 `lookup` 校验
  （同账号免验证码，否则弹窗填 6 位），通过后用 `device_id` 当设备码、验证码当 PIN 走原来的连接流程
- token 与中继地址记忆存在 `%USERPROFILE%\.vanta\account.json`（7 天有效）

已验证（真机/本机实测）：

- 界面登录 zhangtf：状态行「登录成功：zhangtf」，头部显示 `uid 1 · 6 天`
- 设备列表拉到 2 台设备（含离线与验证码）
- 点「连接」：同账号免码直接通过，状态行「已校验，正在连接 R7000P」，随后带中继参数进入连接流程
- 命令行冒烟（`ApiSmoke`）：登录 / 列表 / lookup / 错误密码 401 全部符合预期

## 与 Tauri 版的差别

- Win7 版是**主控端**：登录、设备列表、lookup 校验、连接都有；被控端仍以 Tauri 版为准
- 界面是纯 Swing（老版 UU 风格），没有 Tauri 版的新设置页