import 'package:flutter/widgets.dart';

/// 平板 / 手机自适应：断点、内容列宽与浮层限宽。
///
/// 判定标准用「最短边」而不是宽高比：横竖屏切换时最短边不变，
/// 平板（含折叠屏展开态）≥ 600dp，手机一律小于 600dp。
///
/// 布局断点：
///   - 紧凑（手机竖屏）：宽度 &lt; 600dp，内容铺满，左右 18dp 留白
///   - 中等（平板竖屏 / 手机横屏）：600dp ≤ 宽度 &lt; 900dp，单栏 720dp 居中
///   - 宽屏（平板横屏 / 大屏）：宽度 ≥ 900dp，可选双栏，最大 1080dp 居中
class VantaAdaptive {
  VantaAdaptive._();

  static const double compactBreakpoint = 600;
  static const double tabletBreakpoint = 600;
  static const double wideBreakpoint = 900;

  static const double phoneGutter = 18;
  static const double tabletGutter = 24;

  /// 单栏正文最大宽度（平板竖屏 / 手机横屏）。
  static const double columnMaxWidth = 720;

  /// 双栏正文最大宽度（平板横屏 / 大屏）。
  static const double wideMaxWidth = 1080;

  /// 底部弹窗 / 操作菜单最大宽度。
  static const double sheetMaxWidth = 560;

  /// 底部 Dock 在宽屏上的最大宽度（沿用 2.4.14 的栏体，只收窄居中）。
  static const double dockMaxWidth = 520;

  /// 平板（最短边 ≥ 600dp）。
  static bool isTablet(BuildContext context) {
    return MediaQuery.sizeOf(context).shortestSide >= tabletBreakpoint;
  }

  /// 宽屏（宽度 ≥ 900dp）：可以并排两栏。
  static bool isWide(BuildContext context) {
    return MediaQuery.sizeOf(context).width >= wideBreakpoint;
  }

  /// 紧凑宽度（手机竖屏）。
  static bool isCompact(BuildContext context) {
    return MediaQuery.sizeOf(context).width < compactBreakpoint;
  }

  /// 正文列的最大宽度：手机铺满；平板单栏 720；
  /// [twoPane] 为 true 且处于宽屏时放开到 1080。
  static double contentMaxWidth(BuildContext context, {bool twoPane = false}) {
    final width = MediaQuery.sizeOf(context).width;
    if (twoPane && width >= wideBreakpoint) return wideMaxWidth;
    if (width >= compactBreakpoint) return columnMaxWidth;
    return double.infinity;
  }

  /// 页面左右留白：手机沿用 [phoneGutter]；平板在内容列之外自动居中，
  /// 且最小保留 [tabletGutter]，避免内容贴边或被拉宽。
  static EdgeInsets pageInsets(
    BuildContext context, {
    double top = 0,
    double bottom = 44,
    double phoneGutter = 18,
    bool twoPane = false,
  }) {
    final width = MediaQuery.sizeOf(context).width;
    final maxWidth = contentMaxWidth(context, twoPane: twoPane);
    final gutter = isCompact(context) ? phoneGutter : tabletGutter;
    final side = width > maxWidth ? (width - maxWidth) / 2 : gutter;
    return EdgeInsets.fromLTRB(side, top, side, bottom);
  }

  /// 内容列外侧的留白宽度（FAB、Toast 等贴内容列定位时使用）。
  static double contentSide(BuildContext context, {bool twoPane = false}) {
    final width = MediaQuery.sizeOf(context).width;
    final maxWidth = contentMaxWidth(context, twoPane: twoPane);
    return width > maxWidth ? (width - maxWidth) / 2 : 0;
  }

  /// 底部浮层 / 操作表的左右缩进：手机上为 0（保持系统样式），
  /// 平板上限宽居中。
  static double sheetSideInset(
    BuildContext context, {
    double maxWidth = sheetMaxWidth,
  }) {
    final width = MediaQuery.sizeOf(context).width;
    return width > maxWidth ? (width - maxWidth) / 2 : 0;
  }

  /// 弹窗最大宽度：手机撑满，平板限制到 520dp 并居中。
  static double dialogWidth(BuildContext context) {
    final width = MediaQuery.sizeOf(context).width;
    return isTablet(context) ? 520 : width - 40;
  }
}

/// 两栏自适应：宽屏时左右并排，窄屏时上下堆叠。
class VantaSplitRow extends StatelessWidget {
  final Widget first;
  final Widget second;
  final double gap;
  final double breakpoint;

  const VantaSplitRow({
    super.key,
    required this.first,
    required this.second,
    this.gap = 14,
    this.breakpoint = VantaAdaptive.wideBreakpoint,
  });

  @override
  Widget build(BuildContext context) {
    if (MediaQuery.sizeOf(context).width >= breakpoint) {
      return Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Expanded(child: first),
          SizedBox(width: gap),
          Expanded(child: second),
        ],
      );
    }
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [first, SizedBox(height: gap), second],
    );
  }
}
