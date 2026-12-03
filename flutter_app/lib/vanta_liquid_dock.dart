// ============================================================================
// VANTA · 液态玻璃底部导航
// ----------------------------------------------------------------------------
// 单文件实现，不依赖项目里的其它类，直接放进 flutter_app/lib/ 即可。
//
// 用法（替换 VantaShell.build 里 Positioned 那段）：
//
//   Positioned(
//     left: 0, right: 0, bottom: 0,
//     child: VantaLiquidDock(
//       index: _tabIndex,
//       onChanged: (i) => setState(() => _tabIndex = i),
//       isDark: widget.themeCtrl.isDark,
//       items: const [
//         VantaDockItem(icon: CupertinoIcons.square_grid_2x2_fill, label: '控制中心'),
//         VantaDockItem(icon: CupertinoIcons.desktopcomputer, label: '我的设备'),
//         VantaDockItem(icon: CupertinoIcons.slider_horizontal_3, label: '偏好设置'),
//         VantaDockItem(icon: CupertinoIcons.person_fill, label: '我的'),
//       ],
//     ),
//   ),
//
// 效果对应网页原型：玻璃栏模糊 + 5% 白 + 1px 淡边；选中块是液态玻璃，
// 按住上下撑出栏外 4px、横向放大 20%，拖动时按速度拉长、前沿收窄后沿变圆，
// 松手弹回并吸附到最近栏目。
// ============================================================================

import 'dart:math' as math;
import 'dart:typed_data';
import 'dart:ui' as ui;

import 'package:flutter/material.dart';
import 'package:flutter/scheduler.dart';
import 'package:flutter/services.dart';

/// 一个栏目的描述。
class VantaDockItem {
  const VantaDockItem({
    required this.icon,
    required this.label,
    this.badge = 0,
  });

  final IconData icon;
  final String label;

  /// 右上角小数字，0 表示不显示。
  final int badge;
}

class VantaLiquidDock extends StatefulWidget {
  const VantaLiquidDock({
    super.key,
    required this.index,
    required this.onChanged,
    required this.items,
    this.isDark = true,
    this.height = 68,
    this.margin = const EdgeInsets.symmetric(horizontal: 20),
    this.bottomGap = 26,
    this.refraction = true,
  });

  /// 当前选中的栏目下标。
  final int index;

  /// 点按 / 拖动松手后回调。
  final ValueChanged<int> onChanged;

  final List<VantaDockItem> items;
  final bool isDark;

  /// 玻璃栏高度。
  final double height;

  /// 左右留白。
  final EdgeInsets margin;

  /// 距离屏幕底部（会再叠加安全区）。
  final double bottomGap;

  /// 边缘折射。低端机可以关掉，省两次 backdrop 采样。
  final bool refraction;

  @override
  State<VantaLiquidDock> createState() => _VantaLiquidDockState();
}

class _VantaLiquidDockState extends State<VantaLiquidDock>
    with TickerProviderStateMixin {
  late final AnimationController _moveCtrl;
  Animation<double>? _moveAnim;
  late final Ticker _ticker;

  double _w = 0; // 玻璃栏宽度
  double _center = 0; // 液体中心 x（相对玻璃栏）
  bool _pressed = false;
  bool _dragging = false;
  bool _moved = false;
  double _startX = 0;
  double _lastX = 0;
  int _lastT = 0;
  double _velocity = 0;
  double _flow = 0; // 0~0.07 形变量
  double _dir = 1; // 1 向右，-1 向左

  int get _n => widget.items.length;
  double get _cellW => _w / math.max(1, _n);
  double get _baseLiquidW => math.max(28, _cellW - 18);

  @override
  void initState() {
    super.initState();
    _moveCtrl = AnimationController(
      vsync: this,
      duration: const Duration(milliseconds: 300),
    )..addListener(() {
        final a = _moveAnim;
        if (a != null && _moveCtrl.isAnimating) {
          setState(() => _center = a.value);
        }
      });
    _ticker = createTicker(_onTick);
  }

  @override
  void didUpdateWidget(covariant VantaLiquidDock oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.index != widget.index && !_dragging && !_moveCtrl.isAnimating) {
      _animateTo(_cellCenter(widget.index), 300);
    }
  }

  @override
  void dispose() {
    _ticker.dispose();
    _moveCtrl.dispose();
    super.dispose();
  }

  double _cellCenter(int i) {
    if (_w == 0) return 0;
    return _cellW * (i + 0.5);
  }

  void _animateTo(double target, int ms) {
    if (_w == 0) return;
    _moveCtrl.duration = Duration(milliseconds: ms);
    _moveAnim = Tween<double>(begin: _center, end: target).animate(
      CurvedAnimation(parent: _moveCtrl, curve: Curves.easeOutCubic),
    );
    _moveCtrl.forward(from: 0);
  }

  // 速度衰减：手指停住，液体自己收圆
  void _onTick(Duration _) {
    if (_flow <= 0.002) {
      if (_flow != 0) setState(() => _flow = 0);
      _ticker.stop();
      return;
    }
    setState(() => _flow *= 0.94);
  }

  void _onDown(PointerDownEvent e) {
    if (_w == 0) return;
    _pressed = true;
    _dragging = false;
    _moved = false;
    _startX = e.localPosition.dx;
    _lastX = _startX;
    _lastT = DateTime.now().millisecondsSinceEpoch;
    _velocity = 0;
    _moveCtrl.stop();

    final half = _baseLiquidW / 2;
    final target = e.localPosition.dx.clamp(half, _w - half);
    if ((target - _center).abs() > 2) {
      _animateTo(target, 180);
    }
    setState(() {});
  }

  void _onMove(PointerMoveEvent e) {
    if (!_pressed || _w == 0) return;
    final dx = (e.localPosition.dx - _startX).abs();
    if (!_moved && dx < 5) return;
    _moved = true;
    _dragging = true;

    final now = DateTime.now().millisecondsSinceEpoch;
    final dt = math.max(10, now - _lastT);
    _velocity = _velocity * 0.62 +
        (e.localPosition.dx - _lastX).abs() / dt * 0.38;
    if ((e.localPosition.dx - _lastX).abs() > 0.5) {
      _dir = e.localPosition.dx >= _lastX ? 1 : -1;
    }
    _lastX = e.localPosition.dx;
    _lastT = now;

    final half = _baseLiquidW / 2;
    setState(() {
      _center = e.localPosition.dx.clamp(half, _w - half);
      _flow = math.min(0.07, _velocity * 0.38);
    });
    if (!_ticker.isActive) _ticker.start();
  }

  void _onUp(PointerEvent e) {
    if (!_pressed) return;
    _pressed = false;
    _dragging = false;
    if (_w == 0) return;
    final idx = (_center / _cellW).floor().clamp(0, _n - 1);
    _animateTo(_cellCenter(idx), 300);
    HapticFeedback.selectionClick();
    if (idx != widget.index) widget.onChanged(idx);
    if (_flow > 0.002 && !_ticker.isActive) _ticker.start();
  }

  @override
  Widget build(BuildContext context) {
    final bottomInset = MediaQuery.of(context).padding.bottom;
    return Padding(
      padding: EdgeInsets.only(
        left: widget.margin.left,
        right: widget.margin.right,
        bottom: widget.bottomGap + bottomInset,
      ),
      child: LayoutBuilder(
        builder: (context, constraints) {
          _w = constraints.maxWidth;
          if (_center == 0) _center = _cellCenter(widget.index);

          final liquidW = _baseLiquidW *
              (1.0 + (_pressed ? 0.20 : 0) + _flow * 0.9);
          final liquidH =
              widget.height + (_pressed ? 8.0 : -6.0) + _flow * 6;

          return Listener(
            behavior: HitTestBehavior.translucent,
            onPointerDown: _onDown,
            onPointerMove: _onMove,
            onPointerUp: _onUp,
            onPointerCancel: _onUp,
            child: SizedBox(
              height: widget.height + 12,
              child: Stack(
              clipBehavior: Clip.none,
              children: [
                // ---- 玻璃栏 ----
                Positioned(
                  left: 0,
                  right: 0,
                  top: 6,
                  height: widget.height,
                  child: _glassBar(),
                ),

                // ---- 液体 ----
                AnimatedPositioned(
                  duration: _dragging
                      ? Duration.zero
                      : const Duration(milliseconds: 300),
                  curve: Curves.easeOutCubic,
                  left: _center - liquidW / 2,
                  top: 6 + (widget.height - liquidH) / 2,
                  width: liquidW,
                  height: liquidH,
                  child: _liquid(),
                ),

                // ---- 图标文字 ----
                Positioned(
                  left: 0,
                  right: 0,
                  top: 6,
                  height: widget.height,
                  child: Row(
                    children: List.generate(_n, (i) {
                      return Expanded(child: _tabButton(i));
                    }),
                  ),
                ),
              ],
              ),
            ),
          );
        },
      ),
    );
  }

  Widget _glassBar() {
    final dark = widget.isDark;
    final radius = BorderRadius.circular(widget.height / 2);
    return Container(
      decoration: BoxDecoration(
        borderRadius: radius,
        boxShadow: [
          BoxShadow(
            color: Colors.black.withOpacity(dark ? 0.46 : 0.12),
            blurRadius: 34,
            offset: const Offset(0, 14),
          ),
          BoxShadow(
            color: Colors.black.withOpacity(dark ? 0.28 : 0.07),
            blurRadius: 6,
            offset: const Offset(0, 2),
          ),
        ],
      ),
      child: ClipRRect(
        borderRadius: radius,
        child: Stack(
          fit: StackFit.expand,
          children: [
            BackdropFilter(
              filter: ui.ImageFilter.blur(sigmaX: 8, sigmaY: 8),
              child: const SizedBox.expand(),
            ),
            // 底色（深色：30% 黑；浅色：40% 白）
            ColoredBox(
              color: dark
                  ? const Color(0x4D0B0C0F)
                  : Colors.white.withOpacity(0.42),
            ),
            // 叠白：6%
            ColoredBox(
              color: dark
                  ? Colors.white.withOpacity(0.05)
                  : Colors.black.withOpacity(0.02),
            ),
            // 1px 淡边
            IgnorePointer(
              child: Container(
                decoration: BoxDecoration(
                  borderRadius: radius,
                  border: Border.all(
                    color: Colors.white
                        .withOpacity(dark ? 0.075 : 0.55),
                    width: 1,
                  ),
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _liquid() {
    final tail = 26 + _flow * 60;
    final head = 26 - _flow * 16;
    final radius = _flow < 0.01
        ? BorderRadius.circular(26)
        : (_dir > 0
            ? BorderRadius.only(
                topLeft: Radius.circular(tail),
                bottomLeft: Radius.circular(tail),
                topRight: Radius.circular(head),
                bottomRight: Radius.circular(head),
              )
            : BorderRadius.only(
                topRight: Radius.circular(tail),
                bottomRight: Radius.circular(tail),
                topLeft: Radius.circular(head),
                bottomLeft: Radius.circular(head),
              ));

    return AnimatedContainer(
      duration: _dragging ? Duration.zero : const Duration(milliseconds: 240),
      curve: Curves.easeOutCubic,
      decoration: BoxDecoration(
        borderRadius: radius,
        boxShadow: [
          BoxShadow(
            color: Colors.black.withOpacity(0.30),
            blurRadius: 12,
            offset: const Offset(0, 3),
          ),
        ],
      ),
      child: ClipRRect(
        borderRadius: radius,
        child: Stack(
          fit: StackFit.expand,
          children: [
            if (widget.refraction) _refractionLayers(),
            // 中心染色
            ColoredBox(color: Colors.white.withOpacity(widget.isDark ? 0.075 : 0.20)),
            // 边缘暗角，做出玻璃厚度
            IgnorePointer(
              child: DecoratedBox(
                decoration: BoxDecoration(
                  borderRadius: radius,
                  gradient: RadialGradient(
                    radius: 0.78,
                    colors: [
                      Colors.transparent,
                      Colors.black.withOpacity(0.10),
                      Colors.black.withOpacity(0.26),
                    ],
                    stops: const [0.62, 0.84, 1.0],
                  ),
                ),
              ),
            ),
            // 1px 淡边
            IgnorePointer(
              child: Container(
                decoration: BoxDecoration(
                  borderRadius: radius,
                  border: Border.all(
                    color: Colors.white.withOpacity(0.055),
                    width: 1,
                  ),
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }

  /// 三区折射：中心轻微放大、内圈压缩、外圈翻转
  Widget _refractionLayers() {
    return LayoutBuilder(
      builder: (context, c) {
        final size = Size(c.maxWidth, c.maxHeight);
        if (size.width <= 0 || size.height <= 0) return const SizedBox();
        return Stack(
          fit: StackFit.expand,
          children: [
            // 中心：几乎不动，只轻微放大
            BackdropFilter(
              filter: ui.ImageFilter.compose(
                outer: ui.ImageFilter.matrix(_zoomMatrix(1.03, size)),
                inner: ui.ImageFilter.blur(sigmaX: 1.4, sigmaY: 1.4),
              ),
              child: const ColoredBox(color: Color(0x00000000)),
            ),
            // 内圈：背景被压扁压暗
            ClipPath(
              clipper: _RingClipper(inset: 3, thickness: 7, radius: 22),
              child: BackdropFilter(
                filter: ui.ImageFilter.compose(
                  outer: ui.ImageFilter.matrix(_zoomMatrix(0.84, size)),
                  inner: ui.ImageFilter.blur(sigmaX: 2.6, sigmaY: 2.6),
                ),
                child: ColoredBox(color: Colors.black.withOpacity(0.16)),
              ),
            ),
            // 外圈：背景被放大翻转
            ClipPath(
              clipper: _RingClipper(inset: 0, thickness: 5, radius: 26),
              child: BackdropFilter(
                filter: ui.ImageFilter.compose(
                  outer: ui.ImageFilter.matrix(_zoomMatrix(1.26, size)),
                  inner: ui.ImageFilter.blur(sigmaX: 1.0, sigmaY: 1.0),
                ),
                child: ColoredBox(color: Colors.white.withOpacity(0.03)),
              ),
            ),
          ],
        );
      },
    );
  }

  Widget _tabButton(int i) {
    final item = widget.items[i];
    final active = widget.index == i;
    final p = _Colors(widget.isDark);
    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTap: () {
        if (widget.index == i) return;
        HapticFeedback.selectionClick();
        widget.onChanged(i);
      },
      child: Column(
        mainAxisAlignment: MainAxisAlignment.center,
        children: [
          SizedBox(
            height: 22,
            child: Stack(
              clipBehavior: Clip.none,
              alignment: Alignment.center,
              children: [
                Icon(
                  item.icon,
                  size: 19.5,
                  color: active ? Colors.white : p.textSecondary,
                ),
                if (item.badge > 0)
                  Positioned(
                    right: -8,
                    top: -3,
                    child: Container(
                      padding: const EdgeInsets.symmetric(
                          horizontal: 4, vertical: 1),
                      decoration: BoxDecoration(
                        color: p.accent,
                        borderRadius: BorderRadius.circular(8),
                      ),
                      child: Text(
                        '${item.badge}',
                        style: const TextStyle(
                          fontSize: 9,
                          height: 1.1,
                          fontWeight: FontWeight.w700,
                          color: Colors.white,
                        ),
                      ),
                    ),
                  ),
              ],
            ),
          ),
          const SizedBox(height: 4),
          Text(
            item.label,
            style: TextStyle(
              fontSize: 10.2,
              height: 1.0,
              letterSpacing: 0.3,
              fontWeight: active ? FontWeight.w600 : FontWeight.w500,
              color: active ? Colors.white : p.textSecondary,
              shadows: active
                  ? const [
                      Shadow(color: Color(0x8C000000), blurRadius: 6)
                    ]
                  : null,
            ),
          ),
        ],
      ),
    );
  }
}

/// 以中心为原点做缩放，给 ImageFilter.matrix 用。
Float64List _zoomMatrix(double s, Size size) {
  final m = Matrix4.identity()
    ..translate(size.width / 2, size.height / 2)
    ..scale(s, s)
    ..translate(-size.width / 2, -size.height / 2);
  return m.storage;
}

/// 圆角矩形环：outer 减 inner。
class _RingClipper extends CustomClipper<Path> {
  const _RingClipper({
    required this.inset,
    required this.thickness,
    required this.radius,
  });

  final double inset;
  final double thickness;
  final double radius;

  @override
  Path getClip(Size size) {
    final outerRect = Rect.fromLTWH(inset, inset, size.width - inset * 2,
        size.height - inset * 2);
    final innerRect = outerRect.deflate(thickness);
    if (innerRect.width <= 0 || innerRect.height <= 0) {
      return Path()..addRRect(
          RRect.fromRectAndRadius(outerRect, Radius.circular(radius)));
    }
    final outer = Path()
      ..addRRect(RRect.fromRectAndRadius(
          outerRect, Radius.circular(math.max(0, radius - inset))));
    final inner = Path()
      ..addRRect(RRect.fromRectAndRadius(
          innerRect,
          Radius.circular(math.max(0, radius - inset - thickness))));
    return Path.combine(PathOperation.difference, outer, inner);
  }

  @override
  bool shouldReclip(covariant _RingClipper oldClipper) =>
      oldClipper.inset != inset ||
      oldClipper.thickness != thickness ||
      oldClipper.radius != radius;
}

class _Colors {
  const _Colors(this.isDark);
  final bool isDark;
  Color get textSecondary =>
      isDark ? const Color(0xFF9EA4B0) : const Color(0xFF535B6B);
  Color get accent =>
      isDark ? const Color(0xFF397EFF) : const Color(0xFF007AFF);
}
