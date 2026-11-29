# VANTA v1.3

一个 APK，两种角色：**被控端**和**控制端**。安卓手机远程控制另一台安卓手机，支持**局域网直连**和**公网中继**两种方式。

```
               局域网直连（同一 Wi-Fi）
控制端 ─────────────────────────────────────▶ 被控端（需 root）
   │        TCP 8899，6 位 PIN 鉴权
   │
   └─── 公网中继（跨网）───▶ 中继服务器 ◀─── 被控端主动外连登记
        TLS 1.2 + 设备码 + PIN      （只做字节转发）
```

> 命名与图标：**VANTA**（取自 Vantablack，已知最黑的材料 —— 与纯黑图标气质一致）。原「飞鱼遥控 / Feiyu Remote」，代码包名已统一为 `com.vanta.remote`。
>
> ⚠️ **包名变更意味着新的应用身份**：`com.vanta.remote` 与旧的 `com.feiyu.remote` 是两个独立 App，不会覆盖安装。升级时请先卸载旧版再装新版；旧版里的连接历史、自定义 PIN、中继证书指纹（`relay_fp`）不会迁移，需要重新填一次——换来的是新包重新走一遍 root 授权，权限状态更干净。
>
> 图标思路参照小黑盒那种极简风：纯黑圆角底（`#0B0E12`）+ 只有两个几何形 —— 白色描边的「屏幕」和右下角一块青绿色（`#2FE3C4`）实心小屏，暗示「大屏被小屏操控」。无渐变、无文字、无阴影，48px 下依然清晰。主图标带 `mipmap-anydpi-v26` 自适应版本（Android 8+ 会自动套用圆形/方形遮罩）。
## 功能一览

| 分类 | 能力 |
|---|---|
| 画面 | 被控端硬件编码 → 控制端 MediaCodec 解码，等比显示，实时显示分辨率/fps/码率。两套采集：**根代理虚拟屏**（`DisplayManager.createVirtualDisplay` + MediaCodec，支持 H.265）与 **screenrecord 兜底**（H.264） |
| 控制 | 多点触摸（拖动/双指）、返回/主页/最近任务、文字输入、中文粘贴 |
| 画质 | 控制端界面里 6 档可调：2/4/8/16 Mbps × 原生 / 1/2 / 1/3 分辨率，会话中即时生效；可切换 **H.265 / H.264**（不支持自动回退） |
| 剪贴板 | 读取被控端剪贴板（回显到控制端）；把文字写入被控端剪贴板 / 直接输入 |
| 文件 | 双向：**推送**（控制端选文件 → 被控端 Download，带进度与回执）+ **反向拉取**（控制端浏览被控端目录 → 下载到本机 `Download/`，带进度与文件历史） |
| 连接 | 局域网直连；或公网中继（TLS + 6 位设备码配对），被控端断线自动重连。中继支持**多设备并发**与**一次性设备码**（用过的码立即作废，被控端自动换新码） |
| 历史 | 连接历史（设备名/方式/地址/设备码/次数/时间，一键回填参数，长按删除）；被控端「最近接收的文件」记录 |
| 音频 | 被控端系统声音（`REMOTE_SUBMIX`）→ AAC-LC 硬件编码 → 控制端 AAC 解码 + `AudioTrack` 播放，控制端可随时开关；被控端有总开关 |
| 安全 | PIN 可自定义（4-8 位，留空则每次启动随机）、单控制端、被控端前台常驻通知、中继证书指纹 TOFU 固定、一次性设备码 |

## 界面

UI 按 **grok-workspace 网页稿**落地（`ui/Ui.java` 一套纯 framework 设计系统，不依赖 AndroidX / Material）：

- **配色**：近黑暖底 `#0E1116` + 卡片 `#171C24` / 次级面 `#222833` + 描边 `#2C3340`；正文暖白 `#F3EFE6`，弱化文字 `#9A9386`；唯一强调色是**金** `#C8A56A`（浅一档 `#E0C48C`），断线红 `#D46A6A`
- **字体**：正文/标题用 **苹方**（`assets/fonts/PingFangSC-*.ttf`，随 APK 打包），数字与地址用等宽字体；加载失败自动退回系统 sans-serif
- **圆角**：卡片 24dp、行 16dp、按钮与分段胶囊
- **照片背景卡**：`DisplayManager` 之外的四张底图（`res/drawable-nodpi/bg0*.jpg`）做成 hero 卡——整图 + 45% 黑罩 + 底部文案，主控用 bg05、被控用 bg08、被控端状态卡用 bg14、控制端会话封面用 bg01
- **首页**：`VANTA` 金色字距小标 + 「远程控制」大标题；主控端/被控端胶囊分段；随角色切换的大图卡（点它进入对应页面）；最近连接（surface-2 行 + 金色 ≋ 图标）；本机状态；「怎么开始」三步
- **被控端**：bg14 照片卡里放状态点、**大号金色 PIN**（点按复制/续期）与地址·端口·码率；下面是「PIN 与安全」「传输方式」「画面与声音」「运行日志」「最近接收的文件」等卡片
- **被控端 root 门禁**：未授权 root 时整页显示「需要 root 权限」，只留「重新检测 root / 返回首页」；首页点被控端也会先拦截并给出说明与授权入口
- **控制端**：连接面板（金色 kicker + 大标题 + 分段 + 地址/端口/PIN + 金色「连接」胶囊）；**连上后自动进入沉浸式全屏**（隐藏状态栏与导航栏，画面顶到最上面），从屏幕边缘滑动仍可临时唤出系统栏，断开或回到连接面板自动恢复；会话页顶部悬浮信息条（`≋ 地址 · 画质 · fps`），底部 5 个图标按钮（返回/主页/最近/文字/更多）+ 红色「断开连接」，6 秒自动收起，左上角 `≡` 随时呼出
- **弹层**：统一圆角底部弹层（标题固定 + ✕ + 正文可滚动 + footer 固定），行样式为 surface-2 圆角 + 金色 ✓

界面截图见 `docs/screenshots/`：`30-new-main` 首页（主控端）、`31-new-main-host` 首页（被控端）、`32-new-host` 被控端、`33-new-connect` 连接面板、`34-new-session` 会话页（工具条展开）、`35-immersive` 会话页（沉浸式全屏，无状态栏）、`36-root-gate` 被控端 root 门禁页、`37-host-rooted` 已授权时的被控端页、`38-root-sheet` 首页拦截弹层。

**历史记录**：

- 首页「最近连接」直接列出最近 3 台设备，点按带参数进入控制端（只回填、不自动连接 —— PIN 每次启动会变）
- 控制端「从历史选择 ›」打开完整列表回填；长按删除、底部清空
- 被控端「最近接收的文件」记录文件名/大小/时间，点按复制完整路径
- 存储：`SharedPreferences` + JSON（`fy_history` / `fy_file_history`），各保留 20 条，同设备只更新不重复
## 返回不了 / 界面像卡住？已修复的三个问题

v1.1 之后修掉了三个会导致「误点后回不去」的体验缺陷：

1. **连接成功后整屏发暗** —— 连接面板的遮罩层没有被一起隐藏，一直盖在画面、工具条和状态胶囊上（亮度只有正常的三分之一），看着就像死机。现在遮罩跟着面板一起淡出。
2. **工具条自动收起后叫不回来** —— 收起时把工具条设成了 `INVISIBLE`，而「≡」展开只做了透明度动画、没有恢复 `visibility`，所以工具条永远不回来，也就点不到「更多 / 断开」。现在展开时会先把 `visibility` 置回 `VISIBLE`。
3. **弹层内容多时按钮被顶出屏幕** —— 历史条目多或画质档位多时，底部「清空历史」等按钮跑到屏幕外且无法滚动到。现在弹层改为「标题栏固定（带 ✕ 关闭）+ 列表可滚动 + 底部操作区固定」，并限制正文最大高度为屏幕的 62%。

另外：「更多」里的子弹层（剪贴板 / 画质）打开时会先关掉父弹层，避免多层叠加时返回要按好几次。

> 任何弹层都可以用「✕」「点空白处」「系统返回」三种方式关闭；控制画面随时可用系统返回退出。
## PIN 设置

默认每次启动被控服务都会随机生成 6 位 PIN。如果你嫌每次都要看一眼 PIN，可以在被控端页面填一个**自定义 PIN**：

- 位置：被控端页面 → 状态卡里「自定义 PIN」输入框（4-8 位数字），**输入即保存**，重启应用也还在
- 配合下方「PIN 有效期」可以给固定 PIN 加时限（见下一节）
- 留空 / 点右侧「随机」→ 回到「每次启动随机生成」
- 页面会标注当前 PIN 的来源：`自定义 PIN（固定不变）` 或 `每次启动随机生成（更安全）`
- 点大号 PIN 可直接复制

安全性取舍：固定 PIN 省事，但一旦泄露就一直有效；随机 PIN 每次会话都变，更安全。**跨网（中继）场景建议用随机 PIN**，局域网自用图方便可以用固定 PIN。

> 中继模式下还有第二道门槛：6 位设备码。设备码 + PIN 都对上才能配对。
## PIN 有效期

被控端页面「PIN 有效期」可选：**永久 / 5 分钟 / 30 分钟 / 1 小时 / 8 小时 / 24 小时**，从启动服务算起。运行中会显示倒计时（`剩余 4:12`，最后 1 分钟变橙色提醒）。

到期行为分两种，避免无人值守时把自己锁死：

| PIN 类型 | 到期行为 |
|---|---|
| **随机 PIN** | 自动换成新的随机 PIN，服务继续可用；旧 PIN 立刻失效（控制端要用新 PIN 才会重新连上） |
| **自定义 PIN** | 停止接受新连接，页面显示「已过期 · 点按 PIN 重新生效」，点大号 PIN 即可续期 |

安全提示：`已过期` 只拦截**新连接**，已经连上的会话不会被踢；想强制断开请点「停止被控服务」。中继模式下 PIN 轮换后会自动重新登记到中继。
## 二级返回（防误触）

远程控制界面最怕按错一下就把会话断掉，所以返回键做成了两级：

| 界面 | 第一次返回 | 第二次返回（4 秒内） |
|---|---|---|
| 控制画面（已连接） | 收起工具条 + 顶部提示「再按一次返回即断开并退出」，**会话保持** | 断开连接并退出 |
| 首页 | 提示「再按一次返回退出 VANTA」 | 退出应用 |
| 被控端 / 连接面板 | 直接返回上一级（这些页面本来就该立即返回） | — |

实现见 `ui/BackTwice.java`：4 秒窗口内二次确认才执行动作；重新展开工具条、或切换界面都会重置计数，避免残留状态导致下次误退。
## 快速开始

### 局域网（最简单）

1. 两台手机装 `out/vanta-v1.3.apk`（Android 7.0+，**被控端需 root**）
2. 连同一个 Wi-Fi
3. 被控端：`作为被控端` → **可选：填一个自定义 PIN**（留空＝每次启动随机生成）→ 传输方式选「局域网直连」→ `启动被控服务` → root 授权选**允许**（建议勾记住）
4. 控制端：`作为控制端` → 填被控端界面上的 IP / 端口 / PIN → 连接

### 公网中继（跨网、异地）

1. 在公网服务器上跑中继（见下方「部署中继」）
2. 被控端：传输方式选「公网中继」→ 填中继地址/端口、**设备码**（自己定 6 位）、勾 TLS → 启动
3. 控制端：传输方式切到「公网中继」→ 填同样的中继地址/端口/设备码 + 被控端显示的 PIN → 连接

> 被控端会持续向中继登记并自动重连；控制端每次连接都会现取被控端当前 PIN。

## 部署中继

中继是**单文件、零依赖**的 Java 程序（`out/vanta-relay.jar`，Java 8+ 字节码）。

```bash
# 1. 生成自签证书并启动（证书不存在时自动用 keytool 生成 relay.p12）
java -jar vanta-relay.jar --port 9000 --tls-auto

# 2. 或使用自己的证书（PKCS12/JKS）
java -jar vanta-relay.jar --port 9000 --tls /etc/vanta/relay.p12 --pass 你的口令

# 3. 明文模式（仅内网/VPN 用）
java -jar vanta-relay.jar --port 9000
```

参数：`--port`（默认 9000）、`--tls FILE`、`--pass`、`--tls-auto`、`--host-ttl SEC`（登记未接入的超时，默认 1800）、`--max-fail N`（同一设备码允许的 PIN 错误次数，默认 10）。

启动后中继会打印服务端证书的 SHA-256 指纹，和手机端首次连接时记住的指纹一致即可（防中间人）。建议用 systemd/supervisor 常驻，并在防火墙上只放行该端口。

**系统要求**：只要 JDK 8+ 和一个能出网的端口。中继不存储任何业务数据，也不解析画面协议。

## 编译

前置：JDK 17+、Android SDK（`build-tools;35.0.0` + `platforms;android-35`）

```powershell
.\build.ps1                 # APK
.\build.ps1 -Clean          # 全量重建
.\build.ps1 -Relay          # 额外产出 out\vanta-relay.jar（中继服务器）
.\build.ps1 -Probe          # 额外产出 out\vanta-probe.jar（root 侧测试探针）
.\build.ps1 -SdkRoot D:\android-sdk -JdkHome C:\jdk-21
```

产物：

| 文件 | 说明 |
|---|---|
| `out\vanta-v1.3.apk` | 手机端（约 129 KB，v1/v2/v3 签名） |
| `out\vanta-relay.jar` | 中继服务器 |
| `out\vanta-probe.jar` | 调试探针（可选，不参与 APK 运行） |

脚本不使用 Gradle：`aapt2 compile → aapt2 link → javac → d8 → 插入 classes.dex → zipalign → apksigner`。签名用自动生成的调试证书 `tools\debug.keystore`（口令 `vanta123`），正式分发请换自己的证书。脚本需 PowerShell 7（`pwsh`），带 BOM 时 PowerShell 5.1 也能跑。

## 通信协议

### 业务帧

`[type:u8][len:i32][payload]`，多字节整数大端；字符串为 `[len:i32][utf8]`。

| type | 名称 | 方向 | payload |
|---|---|---|---|
| 0x01 | HELLO | 控制→被控 | `i32 ver, str name, str pin` |
| 0x02 | HELLO_RESP | 被控→控制 | `i32 status, str devName, i32 api, i32 w, i32 h, i32 rot, str msg` |
| 0x10 | VIDEO_CONFIG | 被控→控制 | `i32 codec(0=H.264,1=H.265), i32 w, i32 h, i32 rot, bytes csd0, bytes csd1` |
| 0x11 | VIDEO_DATA | 被控→控制 | `i64 pts, i32 flags(bit0=关键帧), bytes annexbAU` |
| 0x12 | REQ_KEY | 控制→被控 | 空（请求关键帧：被控端重启一次编码） |
| 0x13 | QUALITY | 控制→被控 | `i32 bitrate, i32 divisor`（divisor=1 原生，2=半分辨率…） |
| 0x14 | AUDIO_CONFIG | 被控→控制 | `i32 sampleRate, i32 channels, bytes asc`（AAC AudioSpecificConfig） |
| 0x15 | AUDIO_DATA | 被控→控制 | `i64 pts, bytes aacFrame`（裸 AAC 帧，无 ADTS 头） |
| 0x16 | AUDIO_ON | 控制→被控 | `i32 on`（0 关 / 1 开） |
| 0x17 | CODEC_REQ | 控制→被控 | `i32 codec`（请求切 H.264 / H.265） |
| 0x20 | TOUCH | 控制→被控 | `i32 n` + n×`i32 id, f32 x, f32 y`（当前按住的手指快照） |
| 0x21 | KEY | 控制→被控 | `i32 keyCode, i32 action` |
| 0x22 | TEXT | 控制→被控 | `str text`（ASCII 用 input，其它走剪贴板粘贴） |
| 0x30 | CLIP_SET | 控制→被控 | `str text`（只写剪贴板） |
| 0x31/0x32 | CLIP_GET / CLIP_DATA | 双向 | 空 / `str text` |
| 0x33/0x34/0x35 | FILE_BEGIN / CHUNK / END | 控制→被控 | `str name, i64 size` / `bytes chunk` / 空（推送文件） |
| 0x36/0x37 | FILE_LIST_REQ / RESP | 控制→被控 / 被控→控制 | `str path` / `str path, i32 n` + n×`str name, i64 size, i32 flags(bit0=目录)` |
| 0x38 | FILE_PULL_REQ | 控制→被控 | `str path`（请求下载某个文件） |
| 0x39/0x3A/0x3B/0x3C | PULL_BEGIN / CHUNK / END / ERR | 被控→控制 | `str name, i64 size` / **裸字节块**（长度即帧长） / 空 / `str msg` |
| 0x40/0x41 | PING/PONG | 双向 | 空 |
| 0x50 | BYE | 双向 | 空 |
| 0x51 | STATS | 被控→控制 | `i32 fps, i32 kbps` |
| 0x52 | LOG | 被控→控制 | `str msg`（被控端日志透传到控制端界面） |

### 中继握手（TLS 之上，一行一条）

```
client → relay : FYR1 <host|ctrl> <设备码> <PIN> <客户端名>
client → relay : FYR1 list - - <客户端名>   # 需 --allow-list，回在线设备码
relay  → host  : OK
relay  → 双方  : PAIRED <对端地址>
之后           : 双向原样转发字节流（业务帧完全不变）
relay  → 出错  : ERR <code> <说明>     （nohost / badpin / busy / used / full / timeout / replaced）
一次性设备码   : 配对成功的码立即作废，被控端下次换新码重新登记
```

## 根代理与媒体管线

需要系统权限的活全部收在一个 `app_process` 子进程里（`root/RootAgent`），App 只用 su 把它拉起来，然后用同一条本地 socket 下指令：

| 能力 | 实现 | 备注 |
|---|---|---|
| 输入注入 | `InputManagerGlobal` / `InputManager.injectInputEvent` | 多点触摸快照 diff，ASYNC 模式 |
| 画面采集（H.264/H.265） | `DisplayManager.createVirtualDisplay(...)` 虚拟屏 + `MediaCodec` 硬件编码 | Android 14+ 已删除 `SurfaceControl.createDisplay`，改走 DisplayManager 隐藏接口；老设备保留 SurfaceControl 路径 |
| 音频采集 | `AudioRecord(REMOTE_SUBMIX)` + AAC-LC 编码 | 抓系统播放的声音；被控端有总开关 |
| 文件读取 | 直接 `File` 读 `/sdcard` | 仅只读浏览/下载，不做写入删除 |

* **没有 root 时**：自动降级 —— 触摸退化成 `input tap/swipe`，画面退化成 `screenrecord`（只有 H.264），音频与反向拉文件不可用，界面日志会写明原因。
* **H.265 不可用时**：编码器创建失败立刻回退 H.264 并通过 VIDEO_CONFIG 告诉控制端；控制端解码器不支持 HEVC 时发 `CODEC_REQ` 要求切回 H.264。
* **分频只是换编码尺寸**：虚拟屏尺寸 = 编码尺寸，投影把整块物理屏缩进去，物理分辨率不动。
## 关键设计 / 踩过的坑

| 决定 | 原因 |
|---|---|
| 被控端走 root 通道 | 免去录屏授权弹窗与无障碍开关；`screenrecord` 直接吃硬件编码器 |
| 注入放在 `app_process` 子进程 | `INJECT_EVENTS` 只有 root/shell uid 有 |
| 兼容 `InputManagerGlobal` | Android 14+ 不再用 `InputManager.getInstance()` |
| 视频必须是 **Annex-B** | 实测 MediaCodec 的 AVC 解码器收到 AVCC（长度前缀）会**静默不出帧** |
| csd 带起始码 + direct buffer | 否则 `native_configure` 抛 `IllegalArgumentException` |
| `KEY_LOW_LATENCY` 失败要降级重试 | 部分 OMX 解码器直接 configure 失败 |
| 所有 socket 写都在后台线程 | UI 线程写 socket 抛 `NetworkOnMainThreadException` 直接崩 |
| 解码器只在一个线程里创建/释放 | 主线程与解码线程同时 configure 会导致 `native_configure` 崩 |
| Surface 变化要重建解码器 | SurfaceView 放大后旧 Surface 失效，解码器渲进死 Surface 就不出帧 |
| 中继**强制 TLS 1.2** | TLS 1.3 的 post-handshake 票证在和 Android 客户端组合时会干扰静默期读写，TLS 1.2 稳定 |
| 中继只做「单向阻塞转发 + 另一向线程」 | 两个方向都起线程会立刻走到收尾逻辑，会话几秒后被拆（开发中踩过） |
| 控制端「等 1.2 秒没画面才要关键帧」 | 否则「要关键帧 → 重启编码 → 又来配置 → 又要关键帧」死循环 |
| 中继无心跳 | 在 SSLSocket 上做读超时或周期性写都会破坏连接；掉线由 TTL + 首帧失败兜底 |
| 虚拟屏优先 DisplayManager | Android 15 上 SurfaceControl.createDisplay 已被移除，只有 DisplayManager 的隐藏接口还在 |
| 代理主线程先 prepareMainLooper | ActivityThread.systemMain 在没有 Looper 的线程里会抛异常，Context 必须先在主线程预热 |
| 文件块用裸字节 | 按长度前缀发、按裸字节收会错位（payload 越界）；统一成「长度即帧长」 |
| 中继读行按 UTF-8 整体解码 | 逐字节转 char 会把中文说明拆成乱码，导致按关键字判断失灵 |

## 安全模型

按「用户知情、可见、可终止」设计：

- 每次启动被控服务随机生成 6 位 PIN；中继模式额外用 6 位设备码
- 同一时刻只接受一个控制端；PIN 连续错误会被中继下线
- **被控端强制 root**：首页点「被控端」大图卡时先校验 root，拿不到就不放行（弹层说明原因 + 重新检测 + 一键跳 root 管理器授权）；就算绕过入口进了被控端页面，也会被整页门禁挡住，只能「重新检测 root / 返回首页」——因为抓屏、触摸注入、虚拟屏、音频、读文件全都依赖 root，没 root 进去也只会失败
- 被控端是前台服务 + 常驻通知，点击可回到界面一键停止
- 中继模式默认 TLS，证书指纹首次连接即记住（TOFU），指纹变化会中断并提示；被控端/控制端界面都能查看与清除指纹
- 传输仅限你自己的两台设备之间，请勿用于不属于你的手机

## 已知限制

- **被控端强制 root**（注入需要 `INJECT_EVENTS`）：没 root 时首页就会拦下，不让进入被控端二级页面
- 无媒体投影授权路径：画面/音频全靠 root 代理；不想用 root 的话本项目仍然只有 H.264 的 screenrecord 兜底
- 单控制端；不支持同时多路观看
- `screenrecord` 单次最长 180 秒，到点自动重启（约 0.5 秒停顿）
- 屏幕旋转会重建编码器/解码器，控制端会自动请求关键帧
- 分辨率档位用的是整数分频（1/2、1/3），因为 `screenrecord --size` 必须严格保持宽高比
- 被控端在 Android 10+ 后台读取剪贴板可能被系统拦截（返回空），写入正常
- 纯软解设备上高分屏可能掉帧，用「画质」降低码率/分辨率
- H.265 需要**被控端**有 HEVC 硬件编码器、**控制端**有 HEVC 解码器，任一缺失会自动回退 H.264（实测某 x86 模拟器就没有 HEVC 编码器）
- 音频转发与反向拉文件都依赖根代理；拿不到 root 时这两项不可用（画面会自动退化成 screenrecord 的 H.264）
- 反向拉文件只读：能浏览/下载，不能远程删除或上传到任意路径
- 一次性设备码模式下，每次会话结束后被控端会换新码，控制端要重新看屏

## 排错

| 现象 | 处理 |
|---|---|
| 连不上（局域网） | 同网段？被控端显示的是 `wlan*` 的 IP 吗？路由器「AP 隔离」要关 |
| 连不上（中继） | 提示「被控端还没在中继登记」＝被控端没连上中继；检查地址/端口/设备码、防火墙、TLS 勾选是否一致 |
| 中继证书指纹不匹配 | 换过证书就点「信任新证书」；否则可能是中间人，先核对中继日志里打印的指纹 |
| 连上但黑屏 | 看被控端日志：最常见是 `Cannot run program "su"`（root 没授权） |
| 拖动不跟手 | 在 `input` 兜底模式（注入进程没起来），确认 root 可用后重连 |
| 控制端闪退 | `adb logcat -s AndroidRuntime`；本版已修主线程联网与后台 Toast 崩溃 |
| 文件没收到 | 被控端日志会显示保存路径（`Android/data/com.vanta.remote/files/Download/`） |

## 目录结构

```
AndroidManifest.xml            权限 / Activity / 前台服务
build.ps1                      手工构建（APK / 中继 / 探针，参数化 SDK 与 JDK）
src/com/vanta/remote/
  net/Proto.java               协议常量
  net/Link.java                帧读写（TLS 下自动禁用读超时）
  net/FileSender.java          文件分块推送（纯 Java，可桌面复用）
  net/RelayClient.java         中继客户端：TLS + 证书指纹 TOFU + 设备码配对
  host/HostService.java        被控端前台服务（局域网 / 中继两种模式）
  host/HostServer.java         局域网监听 + 单会话调度
  host/RelayHost.java          中继模式：登记、等待接入、断线自动重连
  host/Session.java            握手鉴权、抓屏下发、输入分发、文件接收
  host/Capturer.java           screenrecord 管线（码率/分辨率可调、退避重试）
  host/NalParser.java          Annex-B 切访问单元 + 抽 SPS/PPS
  host/SpsParser.java          SPS 解析真实画面尺寸（含 crop）
  host/FileReceiver.java       文件落盘（Download 目录）
  host/Injector.java           App 侧注入通道（su 拉起 + input 兜底）
  host/RootShell.java          常驻 root shell
  host/HostCore.java           运行态与日志
  root/InjectorMain.java       root 子进程入口
  root/InputInject.java        InputManager 事件合成与注入
  ui/MainActivity.java         首页
  ui/HostActivity.java         被控端界面（PIN/设备码/传输方式/日志）
  ui/ControllerActivity.java   控制端界面（连接、画面、触摸、工具栏）
  ui/VideoPlayer.java          MediaCodec 解码渲染
  ui/Ui.java                   设计系统（颜色/卡片/胶囊按钮/分段选择器/底部弹层）
  ui/HistorySheet.java         连接历史弹层（列表/删除/清空）
  util/History.java            连接历史存储与时间格式化
  util/FileHistory.java        接收文件历史存储
tools/relay/VantaRelay.java    中继服务器（单文件）
tools/smoke/                   桌面测试：Smoke / FeatureTest / RelaySmoke / RelayPairTest / HostWait
probe/src/...                  调试探针：TestHost / DecodeProbe / EncodeDecodeProbe / InjectorLaunchTest
```

## 本机实测记录

环境：MuMu Player 15（Android 15 / x86_64 / 1600×900 / ROTATION_90，KernelSU 给 App 自动授权 root）+ 宿主机 JDK。

- **协议冒烟**：错误 PIN 拒绝 / 正确 PIN 通过 / 视频配置 1600×900 / 60 个访问单元 Annex-B 结构正确 / 含 IDR / 输入下发后 HOME 生效 —— 全通过
- **画面**：控制端解码 1600×900，`rendered` 计数持续增长（约 20–30 fps）
- **注入**：`app_process` + `CLASSPATH=<APK>` 拉起注入器 143ms 连上，触摸与 HOME 键均生效
- **画质**：控制端切 2 Mbps + 1/2 分辨率，被控端日志回执「画质切换: 2000 kbps, 分频 1/2」并重启编码
- **文件**：512 KB 随机文件推送，被控端落盘 MD5 与本地完全一致（`647d60e8…`）
- **剪贴板**：写入被控端剪贴板回执正常；读取返回（后台读被系统拦截时为空，属预期）
- **中继**：TLS 握手 + 指纹、错误 PIN 拒绝、设备码配对、应用层握手、视频、T_RER_KEY、触摸、8 KB 文件、剪贴板回执全部通过
- **App ↔ App 走中继**：被控端 App 真实 root 抓屏 + 注入，控制端 App 解码出画，稳定运行 30 秒以上（`rendered=300`）

> 中继的稳定性还额外用「假被控端持续推 4 MB 流」验证：200 帧 / 2.2 秒全部转发无丢帧。

- **v1.3 新增能力的实测**（同一台模拟器，因 KernelSU 用户态缺失导致 App 无法 su，改用「探针版被控端」跑同一套 root 代码）：
  - 虚拟屏采集：DisplayManager.createVirtualDisplay 建屏成功，编码 1600×900，连续出帧（90 帧 ≈ 2.5 MB）
  - 控制端解码：decoder ready video/avc 1600×900，endered 累计 3000+ 帧
  - 音频：控制端开「转发声音」→ AudioRecord(REMOTE_SUBMIX) + AAC 编码成功，控制端 udio ready 44100Hz 2ch 并出 PCM
  - 反向拉文件：目录列表 111 项 / /sdcard 二级浏览正常；下载 122085 B 文件校验一致；协议层 116169 B 一次性完整接收
  - 一次性设备码：多设备并发登记、list 查询、配对后复用被拒（控制端与被控端两侧都拒）、换新码后可再连、同设备忙占拒绝 —— 9 项全过（明文与 TLS 各跑一遍）

> 说明：该模拟器没有 HEVC 硬件编码器，H.265 走的是「自动回退 H.264」分支；HEVC 解码/编码代码路径与 H.264 同构，需在支持 HEVC 的真机上复核。


## 路线图

- ~~音频转发~~（已实现：REMOTE_SUBMIX + AAC，控制端可开关）
- ~~H.265 编码~~（已实现，含自动回退）
- ~~被控端反向取文件~~（已实现，含目录浏览与下载）；拖拽传输未做
- ~~中继端多设备管理 / 一次性连接码~~（已实现，另加 `--allow-list` 在线设备查询）
- WebRTC 中继（自带穿透与加密，替代自建 TLS 中继）
