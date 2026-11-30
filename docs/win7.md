# Windows 7 兼容版（Java 桌面端）

Tauri 版跑不了 Win7：Rust 1.78 起不再支持 Win7，WebView2 在 Win7 上也被微软停止支持。
所以 Win7 用**纯 Java 桌面端**（Swing），只需要 Java 8，Win7 SP1 原生支持。

## 产物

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

## 与 Tauri 版的差别

- Win7 版**没有账号体系**（账号只做在 Tauri 0.5.0 与安卓 1.9 上）；连接受控端仍是「地址 + 端口 + 识别码 / 中继」手填
- Win7 版是主控端为主；被控端能力以 Tauri 版为准