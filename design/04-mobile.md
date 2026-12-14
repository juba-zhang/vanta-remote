# 04 · 安卓端（Flutter）设计规范与改造说明

> 目录：`flutter_app/lib/`
> 本机**没有 Flutter SDK**（`flutter` 不在 PATH），因此本轮改动**未经编译验证**，只做了静态自查。
> 在任何有 SDK 的机器上先跑：`cd flutter_app && flutter analyze && flutter build apk --debug`。

---

## 1. 文件职责

| 文件 | 角色 |
| --- | --- |
| `design/vanta_tokens.dart` | 令牌：`VantaTokens`（色）/`VantaType`（字）/`VantaRadius`/`VantaSpace`/`VantaControl`/`VantaMotion` |
| `design/vanta_ui.dart` | 原子控件：`VantaPageTitle` / `VantaSectionHeader` / `VantaGroup` / `VantaDivider` / `VantaRow` / `VantaSwitchRow` / `VantaInfoRow` / `VantaBadge` / `VantaButton` / `VantaInputField` / `vantaMono()` |
| `dashboard_screen.dart` | 参考实现：`VantaDashboardTab`（控制中心） |
| `main.dart` | 外壳、`VantaController`、`VantaPalette`（兼容层）、其余 tab、设备/设置页 |
| `vanta_liquid_dock.dart` | 液态玻璃 Dock（未改结构） |
| `account_screen.dart` / `host_screen.dart` | 账号页 / 被控端全屏页 |
| `ui/adaptive.dart` | `VantaAdaptive.pageInsets` / `VantaSplitRow` 平板适配 |

改造顺序约定：**令牌 → 原子控件 → 页面**。页面里出现 `BorderRadius.circular(13)` 或 `fontSize: 13.5` 都算退化。

---

## 2. 结构范式：从"卡片套卡片"改成 iOS 分组列表

改造前（控制中心）：

```
ListView
 └ Container(radius 20, border)            ← 外层卡片
    ├ Row(品牌渐变块 + 标题 + 副标题)
    ├ Container(radius 14, border)         ← 输入框再包一层
    ├ Container(radius 14)                 ← 识别码栏
    ├ Container(radius 14)                 ← 验证码栏
    └ CupertinoSlidingSegmentedControl
```

改造后（`dashboard_screen.dart`）：

```
ListView
 ├ VantaPageTitle                    大标题 + 一句说明（右侧 Badge 表状态）
 ├ VantaSectionHeader("发起连接")     分组标题 + 右侧文字动作
 ├ VantaGroup
 │   └ VantaInputField(TextField)     一个内容面，输入框只是其中的"填充块"
 ├ VantaButton(primary)              唯一强调色块
 ├ VantaSectionHeader("本机被控")
 ├ VantaGroup
 │   ├ VantaSwitchRow                整行可点 + 开关
 │   ├ VantaInfoRow(本机识别码)       等宽 + 尾随复制图标
 │   ├ VantaInfoRow(安全验证码)       等宽 + 刷新/分享
 │   └ _ModeRow                      标签 + 分段控件
 ├ VantaSectionHeader("运行状态")
 ├ VantaGroup
 │   └ VantaInfoRow ×3              标签在左、值在右
 └ 最近连接（VantaSectionHeader + VantaGroup + VantaRow）
```

一眼可见的差别：**没有卡片套卡片，没有一条分隔线以外的边框，强调色只出现两次（主按钮 + 验证码数字）**。

---

## 3. 控件用法

### 3.1 页面骨架

```dart
ListView(
  padding: VantaAdaptive.pageInsets(context,
      top: MediaQuery.of(context).padding.top + 8, bottom: 120),
  children: [
    VantaPageTitle(title: '远程控制', subtitle: '…', leading: …, trailing: …),
    VantaSectionHeader(title: '发起连接'),
    VantaGroup(children: […]),
    const SizedBox(height: VantaSpace.s7),
    …
  ],
)
```

- `bottom: 120` 是给液态玻璃 Dock 让位，改 Dock 高度时同步改。
- `SizedBox(height: VantaSpace.s7)` 用作**分组之间**的唯一间距（32）。
- 一屏只能有一个 `VantaPageTitle`。

### 3.2 行

| 场景 | 用哪个 | 说明 |
| --- | --- | --- |
| 开关设置 | `VantaSwitchRow` | 整行可点，视觉开关 42×24 |
| 标签 + 值 | `VantaInfoRow` | 值右对齐；识别码/验证码传 `mono: true` |
| 普通列表项 | `VantaRow` | 高 52；`leading` 图标块 34×34 |
| 危险操作 | `VantaRow(danger: true)` / `VantaButton(variant: danger)` | 文字用 `t.danger` |

### 3.3 按钮

```dart
VantaButton(label: '立即发起连接', icon: CupertinoIcons.arrow_right_circle_fill, onPressed: _connect)  // primary 50pt
VantaButton(label: '重连', size: VantaButtonSize.small, variant: VantaButtonVariant.secondary, expand: false, onPressed: …)
```

- `primary` 一屏 ≤1 个；次要动作用 `secondary`；纯文字用 `plain`。
- 按压反馈是 0.98 缩放（`VantaMotion.fast`），**不要**再加 `elevation` 或彩色阴影。

### 3.4 输入

```dart
VantaInputField(
  trailing: IconButton(...),
  child: TextField(
    style: vantaMono(t.label, size: VantaType.callout),
    decoration: InputDecoration(isDense: true, border: InputBorder.none, hintText: '对方设备识别码',
      hintStyle: VantaType.callout.copyWith(color: t.label3),
      contentPadding: const EdgeInsets.symmetric(vertical: 13)),
  ),
)
```

---

## 4. 本次已完成的改动

| 改动 | 文件 | 说明 |
| --- | --- | --- |
| 新建令牌 | `design/vanta_tokens.dart` | 深浅两套语义色 + 6 类阶梯 + 动效曲线；`VantaType` 只保留 8 档正文级字号 |
| 新建控件 | `design/vanta_ui.dart` | 11 个原子控件，全部只读令牌，零色值字面量 |
| 参考实现 | `dashboard_screen.dart` | 控制中心整页重做（分组列表 + 整行命中区 + 实色品牌块） |
| 兼容层 | `main.dart` `VantaPalette` | 旧 getter（`bg/card/textPrimary/textMuted/…`）全部委托 `VantaTokens`，1900 行旧代码立刻吃到新配色 |
| 瘦身 | `main.dart` `_DashboardTabState` | 从 530 行降为 8 行转发；删除 `_MetricTile`、`_segLabel` 死代码，文件 2104 → 1534 行 |

配色变化（深色）：
- 卡片 `#1C1D22` → `#1C1C1E`（贴 iOS 系统灰）
- 主文字 `#F5F6F8` → `#FFFFFF`，次文字 `#9EA4B0` → `#B6BBC6`，三级 `#686E7A` → `#8E8E93`
- 强调 `#397EFF` → `#0A84FF`（iOS 系统蓝，白字对比 4.59:1 达标）
- 成功 `#34C759` → `#30D158`（深色下更亮，浅色用 `#17803A`）

补充说明（实现细节，踩过的坑）：
- `dashboard_screen.dart` 只 `import 'package:flutter/cupertino.dart'`，但页面用了 `RefreshIndicator / Icon / TextField / InputDecoration`，这些属 Material。已改为按需导入：
  `import 'package:flutter/material.dart' show Icon, TextField, InputDecoration, InputBorder, TextInputAction, TextInputType, RefreshIndicator;`
  用 `show` 而不是整包导入，避免 Cupertino 与 Material 同名符号将来打架。
- 令牌新增 `onAccent`（强调色块上的白）与 `pressOverlay`（按下叠加色），控件里不再出现 `Color(0xFFFFFFFF)`、`Color(0x1A000000)`。
- `RefreshIndicator` 需要 Material 祖先。外壳若把该 tab 直接放在 `Material`/`Scaffold` 之外，下拉刷新会只剩一条无背景的进度条 —— 上机时先确认这一点。
- `VantaPalette` 只是给旧代码吃的兼容层，新代码**不要**再用它，直接用 `VantaTokens.of(isDark)`。

---

## 5. 平板 / 横屏

- `VantaAdaptive.pageInsets` 负责边距放大；`VantaSplitRow` 负责把两个区块并排。
- 新页面若在 iPad 横屏上需要两栏，用 `VantaSplitRow(first: …, second: …)`，**不要**自己写 `Row(children: [Expanded…, Expanded…])` —— 后者在手机宽度会溢出。
- 分组列表在宽屏上保持最大宽度约束（把 `ListView` 的子项包一层 `Center + ConstrainedBox(maxWidth: 720)`），否则一行会横跨 1000pt，眼睛无法追行。

```dart
Center(child: ConstrainedBox(
  constraints: const BoxConstraints(maxWidth: 720),
  child: VantaGroup(children: […]),
))
```

---

## 6. 无障碍与手感

- 命中区：`VantaRow` 本身 ≥52；图标按钮用 `GestureDetector(behavior: HitTestBehavior.opaque)` 包 `Padding(all: 8)`，实际命中 ≈34。
- 触感：切换/连接用 `HapticFeedback.lightImpact()`，粘贴用 `selectionClick()`，重操作 `mediumImpact()`。
- 语义：装饰性图标加 `ExcludeSemantics`；关键按钮补 `Semantics(label: …)`。
- 动效：读 `MediaQuery.of(context).disableAnimations`，为 true 时把 `AnimatedScale`/页面过场时长设 0。
- 对比度：所有 13pt 及以下文字必须落在 `label2` 及以上（`label3` 已实测 4.67:1，可用于脚注，但**不要**再用在 11pt 以下）。

---

## 7. 尚未处理（交接清单）

| 文件 | lint 违规 | 状态 |
| --- | ---: | --- |
| `main.dart`（设备/设置/我的 tab 仍为旧写法） | 25 | 待拆：`devices_screen.dart` / `settings_screen.dart`（任务包 4.2、4.3） |
| `host_screen.dart` | 24 | 待改（4.4） |
| `account_screen.dart` | 12 | 待改（4.4） |
| `vanta_liquid_dock.dart` | 0 | 动效参数待对齐（4.5） |
| `design/*` / `dashboard_screen.dart` | 0 | ✅ |

> 移动端合计 61 处待清。清零后删除 `VantaPalette` 的旧 getter（见 `05-prompts.md` 提示词 5）。

---

## 8. 给执行者的核对清单

1. 新增/修改的控件是否只读令牌？（`grep -n "Color(0x" lib/` 除 `design/vanta_tokens.dart` 与品牌白以外必须为空）
2. 有没有出现 11.5/12.5/13.5/14.5/15.5？
3. 有没有 `circular(11|13|15|18)` 这类圆角？
4. 一屏是否只有一个 `VantaPageTitle`、一个 `primary` 按钮？
5. 分组之间是不是 `VantaSpace.s7`，而不是随手 `SizedBox(height: 18)`？
6. `flutter analyze` 无 warning（`unused_import` 也算）。
7. 320pt 宽（小屏）不溢出；iPad 横屏行宽 ≤720。
