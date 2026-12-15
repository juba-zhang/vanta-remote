import 'dart:math' as math;
import 'dart:ui' as ui;

import 'package:flutter/cupertino.dart';
import 'package:flutter/rendering.dart';

/// 全局唯一的根快照锚点：在 App 的外层挂 RepaintBoundary(key: vantaRevealKey)。
final GlobalKey vantaRevealKey = GlobalKey();

/// 主题切换的圆形扩散。
///
/// Flutter 没有 View Transitions，两套主题的控件树不能同时存在，
/// 所以做法是：先给旧界面拍一张快照盖在最上层 → 切到新主题 →
/// 在快照上以点击点为圆心挖一个不断变大的圆，把下面的新界面露出来。
class ThemeReveal {
  ThemeReveal._();

  /// 互斥：上一次还没播完时直接忽略，避免叠两层快照。
  static bool _running = false;

  static Future<void> run({
    required BuildContext context,
    required Offset globalPosition,
    required VoidCallback applyTheme,
    Duration duration = const Duration(milliseconds: 800),
    double startRadius = 14,
    double overshoot = 1.08,
  }) async {
    if (_running) return;

    final media = MediaQuery.of(context);
    if (media.disableAnimations) {
      applyTheme();
      return;
    }

    final boundary =
        vantaRevealKey.currentContext?.findRenderObject() as RenderRepaintBoundary?;
    if (boundary == null) {
      applyTheme();
      return;
    }

    // 2 倍够用：再高只是多花填充时间，肉眼看不出
    final dpr = math.min(media.devicePixelRatio, 2.0);

    // 在 await 之前取好 Overlay，避免跨 async gap 使用 context
    final overlay = Overlay.of(context, rootOverlay: true);

    final ui.Image shot;
    try {
      shot = await boundary.toImage(pixelRatio: dpr);
    } catch (_) {
      applyTheme();
      return;
    }

    late final OverlayEntry entry;
    entry = OverlayEntry(
      builder: (_) => _RevealLayer(
        image: shot,
        scale: dpr,
        origin: globalPosition,
        maxRadius: _maxRadius(globalPosition, media.size) * overshoot,
        startRadius: startRadius,
        duration: duration,
        onDone: () {
          // 先摘 overlay，下一帧再释放图片，避免还在绘制时被 dispose
          if (entry.mounted) entry.remove();
          WidgetsBinding.instance.addPostFrameCallback((_) => shot.dispose());
          _running = false;
        },
      ),
    );

    _running = true;
    overlay.insert(entry);

    await WidgetsBinding.instance.endOfFrame; // 旧快照先上屏
    applyTheme();                             // 底下换成新主题
    await WidgetsBinding.instance.endOfFrame;
  }
}

double _maxRadius(Offset p, Size size) {
  final dx = math.max(p.dx, size.width - p.dx);
  final dy = math.max(p.dy, size.height - p.dy);
  return math.sqrt(dx * dx + dy * dy);
}

class _RevealLayer extends StatefulWidget {
  const _RevealLayer({
    required this.image,
    required this.scale,
    required this.origin,
    required this.maxRadius,
    required this.startRadius,
    required this.duration,
    required this.onDone,
  });

  final ui.Image image;
  final double scale;
  final Offset origin;
  final double maxRadius;
  final double startRadius;
  final Duration duration;
  final VoidCallback onDone;

  @override
  State<_RevealLayer> createState() => _RevealLayerState();
}

class _RevealLayerState extends State<_RevealLayer>
    with SingleTickerProviderStateMixin {
  late final AnimationController _controller =
      AnimationController(vsync: this, duration: widget.duration);

  late final Animation<double> _progress =
      CurvedAnimation(parent: _controller, curve: const Cubic(0.25, 1, 0.4, 1));

  @override
  void initState() {
    super.initState();
    _controller.forward().whenComplete(widget.onDone);
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final size = MediaQuery.of(context).size;

    return Positioned.fill(
      child: IgnorePointer(
        child: AnimatedBuilder(
          animation: _progress,
          builder: (_, __) {
            // 半径必须每帧按当前进度重算，不能提到 build 外面（只有动画值在变时才会逐帧重建）
            final r = widget.startRadius +
                (widget.maxRadius - widget.startRadius) * _progress.value;
            return ClipPath(
              clipper: _HoleClipper(center: widget.origin, radius: r),
              child: RawImage(
                image: widget.image,
                scale: widget.scale,
                fit: BoxFit.cover,
                filterQuality: FilterQuality.low,
                width: size.width,
                height: size.height,
              ),
            );
          },
        ),
      ),
    );
  }
}

class _HoleClipper extends CustomClipper<Path> {
  _HoleClipper({required this.center, required this.radius});

  final Offset center;
  final double radius;

  @override
  Path getClip(Size size) {
    final full = Path()..addRect(Offset.zero & size);
    if (radius <= 0) return full;
    final hole = Path()..addOval(Rect.fromCircle(center: center, radius: radius));
    return Path.combine(PathOperation.difference, full, hole);
  }

  @override
  bool shouldReclip(_HoleClipper oldClipper) =>
      oldClipper.radius != radius || oldClipper.center != center;
}
