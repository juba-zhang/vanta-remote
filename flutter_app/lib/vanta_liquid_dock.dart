// VANTA 安卓端底部导航 —— 液态玻璃 Dock
//
// 参考 Kyant0/AndroidLiquidGlass（Compose Multiplatform Liquid Glass）的
// LiquidBottomTabs 实现，用 Flutter 等价还原它的材质与运动：
//
//   1. 容器：64dp 胶囊，4dp 内边距，背面模糊 + 半透明容器色（light #FAFAFA@40% / dark #121212@40%）
//   2. 边缘折射：外圈 12dp 用更强模糊 + 提亮，模拟玻璃边沿把光"折"进来的观感
//   3. 高光描边：左上起亮的线性渐变 1.2dp 描边 + 顶部斜向反光
//   4. 内阴影：底部内缩的模糊暗环，制造厚度
//   5. 选中胶囊：56dp 高的玻璃块，按下放大到 78/56 ≈ 1.393，拖拽时按速度横向拉伸、纵向压扁
//   6. 整条栏摆动：拖动时最多平移 4dp（EaseOut 衰减），松手用 bouncy 弹簧弹回
//   7. 选中项着色：胶囊范围内的图标/文字切成 accent 色（light #0088FF / dark #0091FF），按下时放大 1.2
//
// 弹簧参数与 Kyant 源码一一对应：
//   value      spring(dampingRatio 1.0, stiffness 1000)
//   press      spring(1.0, 1000)
//   scaleX     spring(0.6, 250)
//   scaleY     spring(0.7, 250)
//   velocity   spring(0.5, 300)
//   panelOffset spring(0.5, 300)

import 'dart:math' as math;
import 'dart:ui' as ui;

import 'package:flutter/material.dart';
import 'package:flutter/scheduler.dart';
import 'package:flutter/services.dart';

/// 底部导航的一个条目。
class VantaDockItem {
  const VantaDockItem({
    required this.icon,
    required this.label,
    this.badge = 0,
    this.activeIcon,
  });

  /// 未选中时的图标。
  final IconData icon;

  /// 选中时的图标，为空则沿用 [icon]。
  final IconData? activeIcon;

  /// 文字标签。
  final String label;

  /// 右上角角标数字，0 表示不显示。
  final int badge;
}

/// 液态玻璃底部导航。
class VantaLiquidDock extends StatefulWidget {
  const VantaLiquidDock({
    super.key,
    required this.index,
    required this.onChanged,
    required this.items,
    this.isDark = true,
    this.height = 64,
    this.margin = const EdgeInsets.symmetric(horizontal: 20),
    this.bottomGap = 6,
    this.refraction = true,
    this.animateOnTap = true,
  });

  /// 当前选中项。
  final int index;

  /// 选中项变化回调。
  final ValueChanged<int> onChanged;

  /// 条目列表。
  final List<VantaDockItem> items;

  /// 深色主题。
  final bool isDark;

  /// 整条 Dock 的高度（胶囊直径）。
  final double height;

  /// 左右外边距。
  final EdgeInsets margin;

  /// 距屏幕底部的额外间距（安全区另算）。
  final double bottomGap;

  /// 是否绘制边缘折射层。
  final bool refraction;

  /// 点击时是否播放按下动画。
  final bool animateOnTap;

  @override
  State<VantaLiquidDock> createState() => _VantaLiquidDockState();
}

/// 容器内边距，对应 Kyant 的 4.dp padding。
const double _kPad = 4;

class _VantaLiquidDockState extends State<VantaLiquidDock>
    with SingleTickerProviderStateMixin {
  // 弹簧（数值单位：value 为 tab 序号，panel 为逻辑像素）
  late final _Spring _value = _Spring(
    value: widget.index.toDouble(),
    stiffness: 1000,
    dampingRatio: 1.0,
  );
  late final _Spring _press =
      _Spring(value: 0, stiffness: 1000, dampingRatio: 1.0);
  late final _Spring _scaleX =
      _Spring(value: 1, stiffness: 250, dampingRatio: 0.6);
  late final _Spring _scaleY =
      _Spring(value: 1, stiffness: 250, dampingRatio: 0.7);
  late final _Spring _velocityS =
      _Spring(value: 0, stiffness: 300, dampingRatio: 0.5);
  late final _Spring _panel =
      _Spring(value: 0, stiffness: 300, dampingRatio: 0.5);

  late final List<_Spring> _springs = [
    _value,
    _press,
    _scaleX,
    _scaleY,
    _velocityS,
    _panel,
  ];

  late final Ticker _ticker = createTicker(_onTick);
  Duration _last = Duration.zero;

  double _barWidth = 0;
  bool _dragging = false;
  double _lastDragX = 0;
  Duration _lastDragAt = Duration.zero;

  int get _n => math.max(1, widget.items.length);
  double get _cellW => (_barWidth - _kPad * 2) / _n;

  @override
  void didUpdateWidget(covariant VantaLiquidDock oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.index != _value.target.round() || !_dragging) {
      _value.to(widget.index.toDouble().clamp(0, (_n - 1).toDouble()));
      _kick();
    }
  }

  @override
  void dispose() {
    _ticker.dispose();
    super.dispose();
  }

  // ---------- 动画驱动 ----------

  void _kick() {
    if (!_ticker.isActive) {
      _last = Duration.zero;
      _ticker.start();
    }
  }

  void _onTick(Duration elapsed) {
    final dt = _last == Duration.zero
        ? 1 / 60
        : ((elapsed - _last).inMicroseconds / 1e6).clamp(0.0, 1 / 30);
    _last = elapsed;

    var active = false;
    for (final s in _springs) {
      if (s.step(dt)) active = true;
    }
    if (mounted) setState(() {});

    if (!active && !_dragging) {
      _ticker.stop();
      _last = Duration.zero;
    }
  }

  // ---------- 拖拽 ----------

  void _onDragStart(DragStartDetails d) {
    _dragging = true;
    _lastDragX = d.globalPosition.dx;
    _lastDragAt = Duration.zero;
    _velocityS.to(0);
    // 对应 Kyant 的 press()
    _press.to(1);
    _scaleX.to(78 / 56);
    _scaleY.to(78 / 56);
    _kick();
  }

  void _onDragUpdate(DragUpdateDetails d) {
    final dx = d.globalPosition.dx - _lastDragX;
    _lastDragX = d.globalPosition.dx;
    if (dx == 0 || _cellW <= 0) return;

    // 位置：在「目标值」上累加，避免弹簧滞后累积误差
    _value.to(
      (_value.target + dx / _cellW).clamp(0, (_n - 1).toDouble()),
    );
    // 整条栏摆动：完整累加，即使已经到头也会晃
    _panel.to(_panel.target + dx);

    // 速度（tab/秒），用一阶低通平滑
    final now = DateTime.now();
    final ms = now.millisecondsSinceEpoch;
    final dt = _lastDragAt == Duration.zero
        ? 0.016
        : ((ms - _lastDragAt.inMilliseconds) / 1000).clamp(0.008, 0.06);
    _lastDragAt = Duration(milliseconds: ms);
    final vTabs = (dx / _cellW) / dt;
    _velocityS.to(_velocityS.value * 0.6 + vTabs * 0.4);

    _kick();
  }

  void _onDragEnd([DragEndDetails? _]) {
    _dragging = false;
    final target = _value.target.round().clamp(0, _n - 1);
    _value.to(target.toDouble());
    // 对应 Kyant 的 release()
    _press.to(0);
    _scaleX.to(1);
    _scaleY.to(1);
    _velocityS.to(0);
    // 松手后整条栏弹回原位（bouncy 弹簧）
    _panel.to(0);
    if (target != widget.index) {
      HapticFeedback.selectionClick();
      widget.onChanged(target);
    }
    _kick();
  }

  void _tapIndex(int i) {
    if (widget.animateOnTap) {
      _press.to(1);
      _scaleX.to(78 / 56);
      _scaleY.to(78 / 56);
      _kick();
      Future<void>.delayed(const Duration(milliseconds: 90), () {
        if (!mounted) return;
        _press.to(0);
        _scaleX.to(1);
        _scaleY.to(1);
      });
    }
    _value.to(i.toDouble());
    _kick();
    if (i != widget.index) {
      HapticFeedback.selectionClick();
      widget.onChanged(i);
    }
  }

  /// 整条栏的横向摆动量（Kyant: 4dp * sign * EaseOut(|fraction|)）。
  double get _panelOffset {
    if (_barWidth <= 0) return 0;
    final f = (_panel.value / _barWidth).clamp(-1.0, 1.0);
    if (f == 0) return 0;
    return 4.0 * f.sign * Curves.easeOut.transform(f.abs());
  }

  // ---------- 构建 ----------

  @override
  Widget build(BuildContext context) {
    final p = _Palette(widget.isDark);
    final inset = MediaQuery.of(context).padding.bottom;
    return Padding(
      padding: EdgeInsets.only(
        left: widget.margin.left,
        right: widget.margin.right,
        bottom: widget.bottomGap + inset,
      ),
      child: SizedBox(
        height: widget.height,
        child: LayoutBuilder(
          builder: (context, c) {
            _barWidth = c.maxWidth;
            return _buildDock(p);
          },
        ),
      ),
    );
  }

  Widget _buildDock(_Palette p) {
    final h = widget.height;
    final n = _n;
    final cellW = _cellW;
    final pillH = h - _kPad * 2;
    final value = _value.value.clamp(0.0, (n - 1).toDouble());
    final press = _press.value.clamp(0.0, 1.0);

    // 速度拉伸：v -> scaleX /= (1-c), scaleY *= (1-d)
    final v = _velocityS.value / 10;
    final sx = _scaleX.value / (1 - (v * 0.75).clamp(-0.2, 0.2));
    final sy = _scaleY.value * (1 - (v * 0.25).clamp(-0.2, 0.2));

    final pillLeft = _kPad + value * cellW;
    final pillCenter = Offset(pillLeft + cellW / 2, h / 2);

    return Transform.translate(
      offset: Offset(_panelOffset, 0),
      child: Stack(
        clipBehavior: Clip.none,
        children: [
          // 1) 投影（在玻璃下面）
          Positioned.fill(
            child: DecoratedBox(
              decoration: BoxDecoration(
                borderRadius: BorderRadius.circular(h / 2),
                boxShadow: [
                  BoxShadow(
                    color: p.shadow,
                    blurRadius: press > 0.01 ? 32 : 26,
                    spreadRadius: press > 0.01 ? 2 : 0,
                    offset: const Offset(0, 10),
                  ),
                ],
              ),
            ),
          ),

          // 2) 玻璃主体
          Positioned.fill(child: _glassBar(p, press)),

          // 3) 底层文字图标（未选中配色）
          Positioned.fill(
            child: _rows(p, accent: false, scale: 1),
          ),

          // 4) 选中玻璃块
          Positioned(
            left: pillLeft,
            top: _kPad,
            width: cellW,
            height: pillH,
            child: Transform(
              alignment: Alignment.center,
              transform: Matrix4.identity()..scale(sx, sy),
              child: _pill(p, press),
            ),
          ),

          // 5) 胶囊范围内的 accent 配色（按下时整体放大到 1.2）
          Positioned.fill(
            child: IgnorePointer(
              child: ClipPath(
                clipper: _PillClipper(
                  center: pillCenter,
                  width: cellW * sx,
                  height: pillH * sy,
                ),
                child: Transform.scale(
                  scale: 1 + 0.2 * press,
                  child: _rows(p, accent: true, scale: 1),
                ),
              ),
            ),
          ),

          // 6) 手势层
          Positioned.fill(
            child: GestureDetector(
              behavior: HitTestBehavior.opaque,
              onHorizontalDragStart: _onDragStart,
              onHorizontalDragUpdate: _onDragUpdate,
              onHorizontalDragEnd: _onDragEnd,
              onHorizontalDragCancel: _onDragEnd,
              onTapUp: (d) {
                final w = _barWidth;
                if (w <= 0) return;
                final i = ((d.localPosition.dx - _kPad) / cellW)
                    .floor()
                    .clamp(0, n - 1);
                _tapIndex(i);
              },
            ),
          ),
        ],
      ),
    );
  }

  // ---------- 玻璃容器 ----------

  Widget _glassBar(_Palette p, double press) {
    final h = widget.height;
    final radius = BorderRadius.circular(h / 2);
    // 按下时整条略微变宽（Kyant: scale = 1 + 16dp / width）
    final grow = _barWidth > 0 ? 1 + (16 / _barWidth) * press : 1.0;

    return Transform.scale(
      scaleX: grow,
      child: ClipRRect(
        borderRadius: radius,
        child: Stack(
          children: [
            // 背面模糊
            Positioned.fill(
              child: BackdropFilter(
                filter: ui.ImageFilter.blur(sigmaX: 12, sigmaY: 12),
                child: const ColoredBox(color: Color(0x00000000)),
              ),
            ),
            // 容器色
            Positioned.fill(child: ColoredBox(color: p.container)),
            // 边缘折射：外圈加强模糊 + 提亮
            if (widget.refraction)
              Positioned.fill(
                child: ClipPath(
                  clipper: _RingClipper(
                    inset: 0,
                    thickness: (h / 2).clamp(10.0, 14.0),
                    radius: h / 2,
                  ),
                  child: BackdropFilter(
                    filter: ui.ImageFilter.blur(sigmaX: 26, sigmaY: 26),
                    child: ColoredBox(color: p.edgeTint),
                  ),
                ),
              ),
            // 高光与内阴影
            Positioned.fill(child: CustomPaint(painter: _BarPainter(p))),
          ],
        ),
      ),
    );
  }

  // ---------- 选中玻璃块 ----------

  Widget _pill(_Palette p, double press) {
    final radius = BorderRadius.circular(widget.height);
    return Stack(
      children: [
        Positioned.fill(
          child: DecoratedBox(
            decoration: BoxDecoration(
              borderRadius: radius,
              boxShadow: [
                BoxShadow(
                  color: p.pillShadow,
                  blurRadius: 14,
                  offset: const Offset(0, 4),
                ),
              ],
            ),
          ),
        ),
        Positioned.fill(
          child: DecoratedBox(
            decoration: BoxDecoration(
              borderRadius: radius,
              color: Color.lerp(p.pillFill, p.pillFillPressed, press),
            ),
          ),
        ),
        Positioned.fill(
          child: CustomPaint(
            painter: _PillPainter(p, press),
            child: const SizedBox.expand(),
          ),
        ),
      ],
    );
  }

  // ---------- 图标行 ----------

  Widget _rows(_Palette p, {required bool accent, required double scale}) {
    return Row(
      children: [
        for (var i = 0; i < _n; i++)
          Expanded(
            child: _tab(p, widget.items[i], accent: accent),
          ),
      ],
    );
  }

  Widget _tab(_Palette p, VantaDockItem item, {required bool accent}) {
    final color = accent ? p.accent : p.iconColor;
    final icon = accent && item.activeIcon != null ? item.activeIcon! : item.icon;
    return Column(
      mainAxisAlignment: MainAxisAlignment.center,
      children: [
        SizedBox(
          height: 30,
          child: Stack(
            clipBehavior: Clip.none,
            alignment: Alignment.center,
            children: [
              Icon(icon, size: 26, color: color),
              if (item.badge > 0)
                Positioned(
                  right: -11,
                  top: -3,
                  child: Container(
                    padding:
                        const EdgeInsets.symmetric(horizontal: 4, vertical: 1),
                    decoration: BoxDecoration(
                      color: const Color(0xFFFF453A),
                      borderRadius: BorderRadius.circular(8),
                    ),
                    child: Text(
                      item.badge > 99 ? '99+' : '${item.badge}',
                      style: const TextStyle(
                        color: Colors.white,
                        fontSize: 8,
                        height: 1.15,
                        fontWeight: FontWeight.w700,
                      ),
                    ),
                  ),
                ),
            ],
          ),
        ),
        const SizedBox(height: 3),
        Text(
          item.label,
          maxLines: 1,
          overflow: TextOverflow.clip,
          softWrap: false,
          style: TextStyle(
            color: color,
            fontSize: 11,
            height: 1.08,
            fontWeight: FontWeight.w600,
            letterSpacing: 0.1,
          ),
        ),
      ],
    );
  }
}

// ============ 弹簧 ============

/// 阻尼谐振子，对应 Compose 的 `spring(dampingRatio, stiffness)`。
class _Spring {
  _Spring({
    required this.value,
    required this.stiffness,
    required this.dampingRatio,
  }) : target = value;

  double value;
  double target;
  double velocity = 0;
  final double stiffness;
  final double dampingRatio;
  static const double threshold = 0.0006;

  double get _damping => 2 * dampingRatio * math.sqrt(stiffness);

  /// 推进一帧，返回是否仍在运动。
  bool step(double dt) {
    const int sub = 6;
    final h = dt / sub;
    for (var i = 0; i < sub; i++) {
      final a = -stiffness * (value - target) - _damping * velocity;
      velocity += a * h;
      value += velocity * h;
    }
    if ((value - target).abs() < threshold && velocity.abs() < threshold * 30) {
      value = target;
      velocity = 0;
      return false;
    }
    return true;
  }

  void to(double v) => target = v;

  void snap(double v) {
    value = v;
    target = v;
    velocity = 0;
  }
}

// ============ 配色 ============

class _Palette {
  const _Palette(this.isDark);
  final bool isDark;

  Color get accent =>
      isDark ? const Color(0xFF0091FF) : const Color(0xFF0088FF);

  /// 容器底色（Kyant: light #FAFAFA@40% / dark #121212@40%）
  /// VANTA 的页面底色接近纯黑，40% 的黑玻璃在纯黑上不可见，故暗色提高一档。
  Color get container => isDark
      ? const Color(0xFF17181D).withOpacity(0.66)
      : const Color(0xFFFAFAFA).withOpacity(0.40);

  /// 边缘折射层叠加色
  Color get edgeTint => isDark
      ? const Color(0xFFFFFFFF).withOpacity(0.05)
      : const Color(0xFFFFFFFF).withOpacity(0.10);

  Color get iconColor => isDark
      ? const Color(0xFFF2F3F5).withOpacity(0.74)
      : const Color(0xFF1A1D24).withOpacity(0.72);

  Color get pillFill => isDark
      ? const Color(0xFFFFFFFF).withOpacity(0.16)
      : const Color(0xFF000000).withOpacity(0.10);

  Color get pillFillPressed => isDark
      ? const Color(0xFFFFFFFF).withOpacity(0.09)
      : const Color(0xFF000000).withOpacity(0.05);

  Color get pillShadow =>
      isDark ? const Color(0xFF000000).withOpacity(0.42) : const Color(0xFF000000).withOpacity(0.18);

  Color get shadow =>
      isDark ? const Color(0xFF000000).withOpacity(0.45) : const Color(0xFF000000).withOpacity(0.16);

  Color get rimTop =>
      isDark ? const Color(0xFFFFFFFF).withOpacity(0.62) : const Color(0xFFFFFFFF).withOpacity(0.90);

  Color get rimBottom =>
      isDark ? const Color(0xFFFFFFFF).withOpacity(0.08) : const Color(0xFFFFFFFF).withOpacity(0.30);

  Color get innerShadow =>
      isDark ? const Color(0xFF000000).withOpacity(0.55) : const Color(0xFF000000).withOpacity(0.16);

  Color get sheen =>
      isDark ? const Color(0xFFFFFFFF).withOpacity(0.10) : const Color(0xFFFFFFFF).withOpacity(0.22);
}

// ============ 绘制 ============

class _BarPainter extends CustomPainter {
  const _BarPainter(this.p);
  final _Palette p;

  @override
  void paint(Canvas canvas, Size size) {
    final radius = size.height / 2;
    final rect = Offset.zero & size;

    // 顶部斜向反光
    final sheenRect = Rect.fromLTWH(0, 0, size.width, size.height * 0.52);
    canvas.save();
    canvas.clipRRect(RRect.fromRectAndRadius(rect, Radius.circular(radius)));
    canvas.drawRect(
      sheenRect,
      Paint()
        ..shader = ui.Gradient.linear(
          const Offset(0, 0),
          Offset(size.width * 0.28, sheenRect.height),
          [p.sheen, p.sheen.withOpacity(0)],
          [0.0, 1.0],
        ),
    );
    canvas.restore();

    // 内阴影（底部厚度）
    final inner = RRect.fromRectAndRadius(
      rect.deflate(0.75),
      Radius.circular(radius),
    );
    canvas.save();
    canvas.clipRRect(inner);
    canvas.translate(0, 1.4);
    canvas.drawRRect(
      inner,
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 3.5
        ..color = p.innerShadow
        ..maskFilter = const MaskFilter.blur(BlurStyle.normal, 2.6),
    );
    canvas.restore();

    // 高光描边（上缘最亮、下缘次之，模拟玻璃边缘的受光）
    canvas.drawRRect(
      RRect.fromRectAndRadius(rect.deflate(0.6), Radius.circular(radius)),
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 1.2
        ..shader = ui.Gradient.linear(
          const Offset(0, 0),
          Offset(0, size.height),
          [p.rimTop, p.rimTop.withOpacity(0.10), p.rimBottom],
          [0.0, 0.46, 1.0],
        ),
    );
  }

  @override
  bool shouldRepaint(covariant _BarPainter old) =>
      old.p.isDark != p.isDark;
}

class _PillPainter extends CustomPainter {
  const _PillPainter(this.p, this.press);
  final _Palette p;
  final double press;

  @override
  void paint(Canvas canvas, Size size) {
    final radius = size.height / 2;
    final rect = Offset.zero & size;
    final rrect = RRect.fromRectAndRadius(
      rect.deflate(0.6),
      Radius.circular(radius),
    );

    // 内阴影
    canvas.save();
    canvas.clipRRect(rrect);
    canvas.translate(0, 1.0);
    canvas.drawRRect(
      rrect,
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 3.0
        ..color = p.innerShadow.withOpacity(p.innerShadow.opacity * 0.75)
        ..maskFilter = const MaskFilter.blur(BlurStyle.normal, 2.2),
    );
    canvas.restore();

    // 色散：按下时在边缘画两条错位的冷暖色细弧
    if (press > 0.02) {
      final a = press * 0.22;
      for (final off in const [-0.9, 0.9]) {
        canvas.drawRRect(
          RRect.fromRectAndRadius(
            rect.deflate(1.0 + off.abs() * 0.4),
            Radius.circular(radius - 0.6),
          ),
          Paint()
            ..style = PaintingStyle.stroke
            ..strokeWidth = 1.0
            ..color = (off < 0 ? const Color(0xFFFF3B30) : const Color(0xFF34C759))
                .withOpacity(a),
        );
      }
    }

    // 高光描边
    canvas.drawRRect(
      rrect,
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 1.3
        ..shader = ui.Gradient.linear(
          const Offset(0, 0),
          Offset(0, size.height),
          [p.rimTop, p.rimTop.withOpacity(0.20), p.rimBottom],
          [0.0, 0.42, 1.0],
        ),
    );
  }

  @override
  bool shouldRepaint(covariant _PillPainter old) =>
      old.press != press || old.p.isDark != p.isDark;
}

// ============ 裁剪 ============

/// 圆环裁剪，用于边缘折射带。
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
    final outer = Path()
      ..addRRect(
        RRect.fromRectAndRadius(
          Rect.fromLTWH(0, 0, size.width, size.height),
          Radius.circular(radius),
        ),
      );
    final innerRect = Rect.fromLTWH(
      inset + thickness,
      inset + thickness,
      size.width - (inset + thickness) * 2,
      size.height - (inset + thickness) * 2,
    );
    if (innerRect.width <= 0 || innerRect.height <= 0) return outer;
    final inner = Path()
      ..addRRect(
        RRect.fromRectAndRadius(
          innerRect,
          Radius.circular(math.max(0, radius - (inset + thickness))),
        ),
      );
    return Path.combine(PathOperation.difference, outer, inner);
  }

  @override
  bool shouldReclip(covariant _RingClipper old) =>
      old.inset != inset ||
      old.thickness != thickness ||
      old.radius != radius;
}

/// 选中玻璃块形状（跟随缩放）。
class _PillClipper extends CustomClipper<Path> {
  const _PillClipper({
    required this.center,
    required this.width,
    required this.height,
  });

  final Offset center;
  final double width;
  final double height;

  @override
  Path getClip(Size size) {
    final rect = Rect.fromCenter(
      center: center,
      width: math.max(1, width),
      height: math.max(1, height),
    );
    return Path()
      ..addRRect(
        RRect.fromRectAndRadius(
          rect,
          Radius.circular(rect.height / 2),
        ),
      );
  }

  @override
  bool shouldReclip(covariant _PillClipper old) =>
      old.center != center || old.width != width || old.height != height;
}
