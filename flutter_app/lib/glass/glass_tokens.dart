import 'package:flutter/material.dart';

/// 液态玻璃底部导航的设计令牌。
///
/// 所有几何与弹簧数值都取自 Kyant0/AndroidLiquidGlass（`kmp` 分支）的
/// `LiquidBottomTabs.kt` / `DampedDragAnimation.kt` / `HighlightStyle.kt`，
/// 单位保持 dp / sp，除标注「VANTA」的少数几项外不做放大缩小。
class GlassMetrics {
  const GlassMetrics._();

  /// 容器高。LiquidBottomTabs 里 `Modifier.height(64.dp)`。
  static const double barHeight = 64;

  /// 容器内边距。`padding(4.dp)`，所以内部可用高度是 56dp。
  static const double barPadding = 4;

  /// 选中块高。`height(56.dp)`，正好是 64 - 4 * 2。
  static const double pillHeight = 56;

  /// 按下时选中块的目标高度。源码用 `pressedScale = 78f / 56f` 表达，
  /// 78dp 会溢出 64dp 的容器 —— 这是故意的，玻璃会「鼓」出来。
  static const double pressedPillScale = 78 / 56;

  /// 图标 28dp、文字 12sp、间距 2dp（BottomTabsContent.kt）。
  static const double tabIconSize = 28;
  static const double tabLabelSize = 12;
  static const double tabGap = 2;

  /// 按下时 tab 内容的缩放：`lerp(1, 1.2, pressProgress)`。
  static const double tabPressGrow = 0.2;

  /// 整条栏横向甩动的最大位移（dp）。
  static const double panelOffsetMax = 4;

  /// 按下时整条栏的放大量：`1 + 16dp / width`。
  static const double barPressGrowPx = 16;

  /// 折射/模糊参数（dp）。lens(24, 24)、blur(8)。
  static const double lensRefractionHeight = 24;
  static const double lensRefractionAmount = 24;
  static const double pillLensHeight = 10;
  static const double pillLensAmount = 14;
  static const double blurBar = 8;
  static const double blurPill = 8;

  /// 选中块内阴影半径：`InnerShadow(radius = 8.dp * progress)`。
  static const double pillInnerShadow = 8;
}

/// 弹簧参数，对应 Compose 的 `spring(dampingRatio, stiffness)`。
/// 质量恒为 1，所以阻尼系数 c = 2 * dampingRatio * sqrt(stiffness)。
class GlassSpringSpec {
  const GlassSpringSpec(this.dampingRatio, this.stiffness, this.threshold);

  final double dampingRatio;
  final double stiffness;
  final double threshold;

  /// 选中块位移：`spring(1f, 1000f, 0.001f)` —— 临界阻尼，不过冲。
  static const value = GlassSpringSpec(1.0, 1000, 0.001);

  /// 速度：`spring(0.5f, 300f, threshold * 10)` —— 欠阻尼，用来做拉伸。
  static const velocity = GlassSpringSpec(0.5, 300, 0.01);

  /// 按压进度：`spring(1f, 1000f, 0.001f)`。
  static const press = GlassSpringSpec(1.0, 1000, 0.001);

  /// 横向缩放的弹簧比纵向更「硬」：`spring(0.6f, 250f)`。
  static const scaleX = GlassSpringSpec(0.6, 250, 0.001);

  /// `spring(0.7f, 250f)`。
  static const scaleY = GlassSpringSpec(0.7, 250, 0.001);

  /// 甩动回位：`spring(1f, 300f, 0.5f)`。
  static const panel = GlassSpringSpec(1.0, 300, 0.5);
}

/// 深浅两套玻璃配色。
///
/// Kyant 的参考实现里容器是 `#121212@40%` / `#FAFAFA@40%`，前提是背后有一张
/// 彩色壁纸。VANTA 的页面底色是纯黑，直接照搬会让玻璃缩成一块黑，
/// 因此暗色把容器底色调亮成 [containerDark] 并配合 [bloom] 环境光，
/// 让折射/模糊有东西可采。
class GlassPalette {
  const GlassPalette(this.isDark);

  final bool isDark;

  /// 图标选中色：暗 `#0091FF` / 亮 `#0088FF`。
  Color get accent =>
      isDark ? const Color(0xFF0091FF) : const Color(0xFF0088FF);

  /// 容器底色。
  Color get container => isDark
      ? const Color(0xFF1B1D23).withOpacity(0.55)
      : const Color(0xFFFAFAFA).withOpacity(0.62);

  /// 选中块的表面填充：`White@10%`（按下时淡出）+ `Black@3% * progress`。
  Color get pillFill =>
      isDark ? Colors.white.withOpacity(0.10) : Colors.black.withOpacity(0.10);
  Color get pillFillPressed => Colors.black.withOpacity(0.03);

  /// 玻璃边缘的高光（Highlight.Default：白 50%，45° 方向，blend Plus）。
  Color get rim => Colors.white;
  double get rimAlpha => isDark ? 0.50 : 0.42;

  /// 容器比选中块更内敛一点。
  double get barRimAlpha => isDark ? 0.34 : 0.30;

  /// 内阴影。
  Color get innerShadow =>
      isDark ? Colors.black.withOpacity(0.55) : Colors.black.withOpacity(0.16);

  /// 顶部那层很淡的冷色光泽（vibrancy 的替代）。
  Color get sheen =>
      isDark ? Colors.white.withOpacity(0.045) : Colors.white.withOpacity(0.30);

  /// 未选中/选中文字。
  Color get label => isDark ? const Color(0xFFB7B8BB) : const Color(0xFF5B6270);

  /// 徽标底色（危险/提醒色，沿用应用主色板）。
  Color get badge => isDark ? const Color(0xFFFF453A) : const Color(0xFFE8342A);

  /// 环境光：底部那一团用来喂给玻璃的彩光。
  List<Color> get bloom => isDark
      ? const [
          Color(0xFF397EFF),
          Color(0xFF7B67D8),
          Color(0xFF1E4FD8),
        ]
      : const [
          Color(0xFF7FA8FF),
          Color(0xFFB49CFF),
          Color(0xFF4C7BFF),
        ];

  double get bloomAlpha => isDark ? 0.34 : 0.30;

  /// 手指按点上的径向高光（InteractiveHighlight：白 15%，blend Plus）。
  double get touchGlowAlpha => isDark ? 0.15 : 0.20;
}
