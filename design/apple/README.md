# VANTA Remote · 跨平台 UI 设计（Apple HIG / 流体交互）

参照 [emilkowalski/skills · apple-design](https://github.com/emilkowalski/skills/tree/main/skills/apple-design) 的 Apple HIG 与 WWDC「流体交互」内核，为 VANTA Remote 做的一套跨平台统一视觉稿：PC 桌面端与 Android 移动端共用同一套颜色、字体、圆角、材质、阴影与弹簧参数，布局与输入方式各自贴合平台习惯。

> 本轮只产出设计稿与设计规范，未改动 `flutter_app` / `pc-tauri` 的应用代码。

## 产出文件

| 文件 | 尺寸 | 内容 |
| --- | --- | --- |
| `pc-main-light.png` / `pc-main-dark.png` | 3200×2000 | PC 主界面（浅色 / 深色） |
| `android-main-light.png` / `android-main-dark.png` | 1080×2400 | Android 主界面（浅色 / 深色） |
| `pc-states-light.png` / `pc-states-dark.png` | 3200×2000 | PC 弹层：上下文菜单、模态确认、按压 / tooltip / HUD |
| `android-states-light.png` / `android-states-dark.png` | 3200×2000 | Android 弹层：底部操作面板、确认对话框、输入与键盘 |
| `pc.html`、`android.html` | 1600×1000 / 360×800 画板 | 主界面 CSS 源稿（`?theme=light|dark`） |
| `pc-states.html`、`android-states.html` | 1600×1000 | 状态板 CSS 源稿（`?theme=light|dark`） |
| `tokens.css` | — | 跨端共享设计令牌 |
| `render.ps1` | — | 用 headless Edge 重出全部 PNG |

## 一、跨平台统一核心原则

1. **可中断交互**：所有动画从「当前呈现值」重新出发。弹簧运行中再次触摸 / 点击，目标改为新状态，速度保留，不重置、不跳回起点。
2. **速度继承**：手势或动画被打断时，把被打断瞬间的速度交给下一段弹簧；松手后的落点用投影计算，而不是看位移。
3. **空间一致性**：从哪来、回哪去。菜单、对话框、底部面板的 `transform-origin` 取触发元素中心，关闭沿同一路径收回。
4. **弹簧物理**：界面默认 `damping 1.0 / response 0.35`；抽屉、手势回弹 `damping 0.8 / response 0.3`。参数表示物理量而不是时长，可随时重定目标。
5. **毛玻璃材质**：只用于浮层（导航栏、菜单、面板、对话框、弹窗底），不套在卡片上。材质 = 模糊 + 饱和度 + 透色，亮度随背后内容自适应；滚动边缘用细线或渐隐而非粗边框。
6. **统一视觉语言**：两端读取同一份 `tokens.css`，浅深色一一对应。

### 具体动效参数

| 场景 | 参数 / 公式 |
| --- | --- |
| 按压反馈 | 按下即刻（`pointerdown`，不是 click）：背景变色 + `scale 0.97`（PC 图标钮 `0.94`），松手弹簧回弹 |
| 指针 / 手指跟手 | `transition: none`，每帧直接赋值；不用带缓动的 CSS transition 追手 |
| 手势投影 | `projected = position + (velocity / 1000) * d / (1 - d)`，`d = 0.998`（速度 px/s） |
| 动作切换迟滞 | 10px：位移越过 10px 才切换候选动作 / 翻页，避免抖动 |
| 回弹曲线 | `rubberband(distance, dimension) = (1 - 1 / (distance * 0.55 / dimension + 1)) * dimension`，拖到边界越拉越沉 |
| 菜单 / 对话框入场 | 缩放 `1.04 → 1.00`（对话框）、`0.96 → 1.00`（移动端 alert）+ 淡入，`damping 1.0 / response 0.35` |
| 底部面板 | 按住即 1:1 跟手；松手用投影落点吸附，过阈值或甩速即关闭，否则回弹；`damping 0.8 / response 0.3` |
| HUD | 淡入 `0.22s var(--ease-out)`，停留 1.6s 后淡出；新提示直接从当前透明度接管 |
| 键盘 inset | 与系统键盘同曲线，250–300ms 同源弹簧，编辑面板贴住键盘顶边 |

## 二、设计令牌（`tokens.css`）

- **品牌与语义色**：`--accent #007AFF`（dark `#0A84FF`）、文本强调色 `#0066D6`（dark `#6CB8FF`）；绿 `#34C759`、橙 `#FF9500`、红 `#FF3B30`、紫 `#AF52DE`、青 `#32ADE6`，均配 soft 版本。
- **文本**：`--text` 18 级实色；`--text-2` 62% 透明；`--text-3` 36% 透明。数字统一 `font-variant-numeric: tabular-nums`。
- **表面**：`--bg #F2F2F7`（dark `#000`）、`--card #FFFFFF`（dark `#1C1C1E`）、`--fill-1/2/3` 分别 9% / 16% / 24% 透明度的中性填充。
- **材质**：`--material-thick`（.72 / dark .78）、`--material`（.56 / .62）、`--material-thin`（.40 / .42）、`--popover`（.82 / .84）。使用时统一 `backdrop-filter: blur(36–44px) saturate(180%)`。
- **圆角**：6 / 8 / 10 / 14 / 18 / 22 / 999。卡片 18、Hero 22、窗口 16、菜单 12、PC 弹窗 14、Android alert 16、底部面板顶部 22。
- **阴影**：卡片 `0 1px 2px + 0 10px 30px`（极柔）；弹层 `0 16px 48px`；窗口 `0 40px 100px`；主按钮带蓝色 `--shadow-accent`。**不使用粗描边**，分隔只用 0.5px hairline。
- **字体**：`SF Pro Display / SF Pro Text → Segoe UI Variable → Noto Sans SC → PingFang SC`（Windows 预览图走 Segoe UI Variable + Noto Sans SC，macOS 上自动落到 SF）。

## 三、PC 桌面端

- **窗口**：1600×1000 画布，窗口内缩 32px；标题栏 46px（居中标题，右侧 `⌘K` 提示；不使用 macOS 红黄绿窗口控制点）。
- **四区布局**：左侧导航 220px（毛玻璃）、顶部工具栏 54px（毛玻璃）、中央主内容、右侧属性面板 300px（毛玻璃）。
- **左侧导航**：品牌标 + VANTA 字标；图标 + 文字左对齐；选中项柔和填充 `accent-soft` + 强调色文字 + 左侧 3px 指示条；hover 用 `fill-1` 平滑过渡。
- **顶部工具栏**：工具按钮 30×30、图标 16px、间距 4px、分组间 0.5px 竖线；搜索框 `--fill-1`；主按钮为蓝色胶囊「发起连接」。
- **内容区**：标题「设备」+ 说明文字 + 分段「全部 4 / 在线 3 / 离线 1」；在线会话 Hero 卡 340px 高，左为 16:9 远程桌面预览（含访达窗口、Dock、`Mac Studio · 1440p`、`实时`、`60 fps` 浮标），右为会话信息、三项指标（延迟 7ms / 帧率 60fps / 码率 18.4Mbps）、操作按钮；下方「我的设备」列表，选中行用 `accent-soft`。
- **右侧属性面板**：设备详情、在线状态、连接（链路 / 延迟 / 画质 / 编码）、控制权限开关、快捷操作、最近活动、设备 ID（等宽字体 + 复制）。
- **弹层**：上下文菜单从触发按钮位置缩放弹出（见 `pc-states.html` 01）；模态确认让背景推远（3px 模糊 + 20% 压暗，见 02）；按压 / tooltip / HUD 见 03。菜单项目 31px 高、分组用细线、破坏性操作红色；HUD 12px 圆角深色毛玻璃。

## 四、Android 移动端

- **画板**：360×800（xxhdpi 3× 输出 1080×2400）；状态栏 36px、毛玻璃 AppBar 48px、底部毛玻璃导航 78px（49px 图标 + 文字区 + 底部安全区）。
- **结构**：标题「设备」32px 大标题落在内容区，副标题「3 台在线 · 1 台离线」；分段「全部 4 / 在线 3 / 离线 1」；Mac Studio Hero 卡（40px 设备头 + 142px 预览 + 底栏「已连接 · 12 分钟」与「继续控制」胶囊）；「其他设备」列表卡（圆角 18、卡间距 12、行高 72）；内容在底部导航下方滚动并透过玻璃可见。
- **底部导航**：图标 + 文字居中，选中项品牌色 + `accent-soft` 胶囊底，切换带 0.2s 弹性缩放；FAB 56px 蓝色圆形（right 18 / bottom 92），主按钮带 `--shadow-accent`。
- **手势**：全面屏边缘侧滑返回（内容区从 20px 边缘开始识别，避免与滚动抢手势）；列表滚动采用 iOS 式速度继承；所有可点击目标 ≥ 48dp、底栏 ≥ 44×44。
- **弹层**：底部操作面板（grabber、可拖拽、投影吸附、背景 6px 模糊 + 34% 压暗）；alert 0.96→1.00 弹簧；输入面板贴键盘顶边、1.5px 品牌描边 + 4px 柔光，键盘同源弹簧上移（见 `android-states.html`）。

## 五、无障碍与降级

- **减弱动态效果**：`prefers-reduced-motion` 时全部弹簧降为 180–220ms 的透明度交叉过渡；投影阈值改用位置阈值，不做速度接续。
- **减弱透明度**：毛玻璃材质改为不透明表面（`--bg` / `--card`），保留 0.5px hairline 分区。
- **对比度**：正文使用 `--text` / `--text-2`，在浅深色下均满足 4.5:1；图标与文字强调色不作为大面积背景使用。
- **动态字体**：Android 使用 `sp` 语义，PC 文字随系统缩放时以 8pt 为步进重排，避免定宽容器裁切。

## 六、重新出图

```powershell
# 全部出图（Windows 自带 PowerShell 5 即可）
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "D:\deepseek\Feiyu\design\apple\render.ps1" -Only all

# 单项：pc-light | pc-dark | android-light | android-dark
#       pc-states-light | pc-states-dark | android-states-light | android-states-dark
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "D:\deepseek\Feiyu\design\apple\render.ps1" -Only android-states-dark
```

- 依赖 Edge 路径 `C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe`（headless=new、`--disable-gpu`）。
- Windows 上 headless Edge 的最小布局宽度约 492px，因此 Android 主界面以固定 360×800 画板渲染后再从 3× 图裁剪左上 1080×2400。
- 每张图使用独立临时 `--user-data-dir`，避免 Edge 复用旧进程导致截图为空；脚本结束自动清理。
- 源稿可加 `?theme=light` / `?theme=dark` 直接浏览。
