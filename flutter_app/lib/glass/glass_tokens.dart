import 'package:flutter/material.dart';

/// 液态玻璃底部导航的设计令牌。
///
/// 几何与弹簧数值对齐 Kyant0/AndroidLiquidGlass（`kmp` 分支）的
/// `LiquidBottomTabs.kt` / `DampedDragAnimation.kt`，单位 dp / sp。
/// 配色不照搬源码（源码假设背后有彩色壁纸），本文件按「纯黑/浅灰页面 +
/// 真实内容从栏下滚过」这个场景重新定了一套。
class GlassMetrics {
  const GlassMetrics._();

  /// 容器高。LiquidBottomTabs 里 `Modifier.height(64.dp)`。
  static const double barHeight = 62;

  /// 容器内边距。`padding(4.dp)`，所以内部可用高度 = 54dp。
  static const double barPadding = 4;

  /// 选中块高。
  static const double pillHeight = 54;

  /// 按下时选中块的目标高度：54 -> 58.3dp，仍在 60dp 的栏内，不会糊满整条。
  static const double pressedPillScale = 1.08;

  /// 图标 26dp、文字 11sp、间距 2dp。
  static const double tabIconSize = 26;
  static const double tabLabelSize = 11;
  static const double tabGap = 2;

  /// 按下时 tab 内容的缩放：`lerp(1, 1.2, pressProgress)`。
  static const double tabPressGrow = 0.2;

  /// 整条栏横向甩动的最大位移（dp）。
  static const double panelOffsetMax = 4;

  /// 按下时整条栏的放大量：`1 + 16dp / width`。
  static const double barPressGrowPx = 16;

  /// 玻璃模糊半径（dp）。源码是 `blur(8.dp)`，但那是 Compose 的 sigma 语义；
  /// 这里要压住栏下滚过的真实内容，取 22 才够「磨砂」。
  static const double blurBar = 22;
  static const double blurPill = 26;

  /// 边缘折射带宽度：源码 `lens(24.dp, 24.dp)`，按栏高比例收窄。
  static const double refractionBand = 13;

  /// 边缘折射的放大比例。
  static const double refractionMagnify = 1.16;

  /// 底部 Dock 到屏幕底的距离（手势条留白）。
  static const double bottomGap = 8;

  /// 左右外边距。
  static const double sideMargin = 14;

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
/// 关键判断：玻璃要「像」玻璃，必须同时满足三件事 ——
/// 1. 背后有真实内容（[GlassMetrics.blurBar] 才采得到东西）；
/// 2. 表面只有很浅的一层白，而不是一块深灰底板；
/// 3. 边缘有一圈比中间更亮的厚度线。
class GlassPalette {
  const GlassPalette(this.isDark);

  final bool isDark;

  /// 选中图标色：暗 `#0A84FF`（iOS 系统蓝）/ 亮 `#007AFF`。
  Color get accent => isDark ? const Color(0xFF0A84FF) : const Color(0xFF007AFF);

  // ---------- 栏体 ----------

  /// 玻璃底色：只给一点点，主要靠模糊后的内容撑起来。
  Color get barFill =>
      isDark ? Colors.white.withOpacity(0.055) : Colors.white.withOpacity(0.74);

  /// 玻璃内部的竖向明暗（顶部更亮，底部压暗，制造厚度）。
  /// 幅度刻意压得很小 —— iOS 的深色玻璃几乎是平的，明暗只用来交代厚度。
  Color get barGradientTop =>
      isDark ? Colors.white.withOpacity(0.042) : Colors.white.withOpacity(0.26);
  Color get barGradientBottom =>
      isDark ? Colors.black.withOpacity(0.12) : Colors.black.withOpacity(0.035);

  /// 边缘一圈的亮带（比中间亮，像玻璃的倒角）。
  Color get barEdgeGlow =>
      isDark ? Colors.white.withOpacity(0.075) : Colors.white.withOpacity(0.55);

  /// 顶部镜面高光线。
  Color get barSpecular =>
      isDark ? Colors.white.withOpacity(0.30) : Colors.white.withOpacity(0.92);

  /// 底部收边的暗线。
  Color get barHairlineBottom =>
      isDark ? Colors.black.withOpacity(0.35) : Colors.black.withOpacity(0.13);

  /// 外投影。
  Color get barShadow =>
      isDark ? Colors.black.withOpacity(0.55) : Colors.black.withOpacity(0.15);

  /// 贴着边缘那一圈更实的阴影（投影的「接触面」）。
  Color get barShadowEdge =>
      isDark ? Colors.black.withOpacity(0.45) : Colors.black.withOpacity(0.09);

  /// 外框描边（上 / 下）。
  ///
  /// 深色玻璃靠白色高光边交代厚度；浅色玻璃反过来 —— 白边压在白色栏体上
  /// 等于没画，必须用一条深色发丝线，否则整条栏和 `#F2F2F7` 页面糊在一起。
  Color get barStrokeTop =>
      isDark ? Colors.white.withOpacity(0.30) : Colors.black.withOpacity(0.07);
  Color get barStrokeBottom =>
      isDark ? Colors.black.withOpacity(0.35) : Colors.black.withOpacity(0.15);

  // ---------- 选中块 ----------

  Color get pillFillTop =>
      isDark ? Colors.white.withOpacity(0.13) : const Color(0xFFF3F4F8);
  Color get pillFillBottom =>
      isDark ? Colors.white.withOpacity(0.05) : const Color(0xFFE7E9EF);

  Color get pillStroke =>
      isDark ? Colors.white.withOpacity(0.24) : Colors.black.withOpacity(0.07);

  Color get pillSpecular =>
      isDark ? Colors.white.withOpacity(0.55) : Colors.white.withOpacity(0.60);

  Color get pillShadow =>
      isDark ? Colors.black.withOpacity(0.35) : Colors.black.withOpacity(0.13);

  /// 选中块按下时再加一点内阴影。
  Color get pillInnerShadow =>
      isDark ? Colors.black.withOpacity(0.30) : Colors.black.withOpacity(0.09);

  // ---------- 内容 ----------

  /// 未选中图标/文字。
  Color get label => isDark ? Colors.white.withOpacity(0.62) : const Color(0xFF5E6672);
  // 选中项不做染色，只靠放大 + 玻璃折射区分；给一个更亮的同色系即可。
  Color get labelSelected =>
      isDark ? Colors.white.withOpacity(0.96) : const Color(0xFF0B0E14);

  /// 徽标底色。
  Color get badge => isDark ? const Color(0xFFFF453A) : const Color(0xFFE8342A);

  /// 徽标描边（和玻璃底色对齐，避免徽标浮在玻璃上）。
  Color get badgeRing => isDark ? const Color(0xFF1A1B20) : Colors.white;
}
