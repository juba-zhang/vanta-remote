import 'package:flutter/widgets.dart';

/// 平板 / 手机自动识别与页面留白。
///
/// 判定标准用「最短边」而不是宽高比：横竖屏切换时最短边不变，
/// 平板（含折叠屏展开态）≥ 600dp，手机一律小于 600dp。
class VantaAdaptive {
  VantaAdaptive._();

  static const double tabletBreakpoint = 600;
  static const double wideBreakpoint = 900;

  /// 平板（最短边 ≥ 600dp）。
  static bool isTablet(BuildContext context) {
    return MediaQuery.sizeOf(context).shortestSide >= tabletBreakpoint;
  }

  /// 大屏横屏：内容够宽，可以并排两栏。
  static bool isWide(BuildContext context) {
    return MediaQuery.sizeOf(context).width >= wideBreakpoint;
  }

  /// 正文列的最大宽度：平板上把内容夹在中间，避免一行文字横跨整块屏幕。
  static double contentMaxWidth(BuildContext context) {
    return isTablet(context) ? 860 : double.infinity;
  }

  /// 页面左右留白：手机沿用 18dp；平板在内容列之外自动居中留白。
  static EdgeInsets pageInsets(
    BuildContext context, {
    double top = 0,
    double bottom = 44,
    double phoneGutter = 18,
  }) {
    final width = MediaQuery.sizeOf(context).width;
    final maxWidth = contentMaxWidth(context);
    final side = width > maxWidth ? (width - maxWidth) / 2 : phoneGutter;
    return EdgeInsets.fromLTRB(side, top, side, bottom);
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
