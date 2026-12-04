import 'dart:ui' as ui;

import 'package:flutter/material.dart';
import 'package:flutter/scheduler.dart';

import 'damped_drag.dart';
import 'glass_painters.dart';
import 'glass_tokens.dart';

/// Dock 上的一个 tab。
class VantaDockItem {
  const VantaDockItem({
    required this.icon,
    required this.label,
    this.badge,
    this.activeIcon,
  });

  final IconData icon;
  final String label;

  /// 大于 0 时在图标右上角显示一个数字徽标。
  final int? badge;

  /// 选中时替换 [icon]，为空则沿用 [icon]。
  final IconData? activeIcon;
}

/// 液态玻璃底部导航。
///
/// 渲染分四层，从下往上：
///
/// ```text
/// L0  真实页面内容        —— 列表滑到栏下时被 L1 的 BackdropFilter 采到
/// L1  栏体玻璃            —— blur(22) + 5.5% 白 + 竖向明暗 + 镜面 + 收边
/// L1b 边缘折射带          —— 环状 clip，放大 1.16 的二次采样
/// L2  选中块玻璃          —— blur(26) + 上亮下暗 + 镜面 + 细描边 + 投影
/// L3  着色行              —— 整行 accent，裁到选中块矩形，压在 L2 之上
/// ```
///
/// 交互：点按切 tab；在栏上横向拖动可以把选中块拖到相邻 tab
/// （位移弹簧 `spring(1, 1000)`，整条栏按 `4dp·easeOut` 跟着甩）。
class VantaLiquidDock extends StatefulWidget {
  const VantaLiquidDock({
    super.key,
    required this.index,
    required this.onChanged,
    required this.items,
    this.isDark = true,
    this.height = GlassMetrics.barHeight,
    this.margin = GlassMetrics.sideMargin,
    this.bottomGap = GlassMetrics.bottomGap,
    this.refraction = true,
    this.animateOnTap = true,
  });

  final int index;
  final ValueChanged<int> onChanged;
  final List<VantaDockItem> items;
  final bool isDark;

  /// 玻璃栏本身的高度。
  final double height;

  /// 左右外边距。
  final double margin;

  /// 栏底到屏幕底部的距离（手势条/安全区）。
  final double bottomGap;

  /// 是否启用「边缘折射」（放大采样）。关掉只剩纯模糊。
  final bool refraction;

  /// 点按切换时是否播放按压动画。
  final bool animateOnTap;

  @override
  State<VantaLiquidDock> createState() => _VantaLiquidDockState();
}

class _VantaLiquidDockState extends State<VantaLiquidDock>
    with SingleTickerProviderStateMixin {
  late DampedDrag _drag;
  final PanelSway _sway = PanelSway();
  final Spring _touchPress = Spring(GlassSpringSpec.press);

  late final Ticker _ticker = createTicker(_onTick);
  Duration _lastElapsed = Duration.zero;
  bool _ticking = false;

  double _barWidth = 0;
  double _tabWidth = 0;
  Offset _touchPos = Offset.zero;
  int _emittedIndex = 0;

  @override
  void initState() {
    super.initState();
    _drag = DampedDrag(tabCount: widget.items.length, initialIndex: widget.index);
    _emittedIndex = widget.index;
  }

  @override
  void didUpdateWidget(covariant VantaLiquidDock old) {
    super.didUpdateWidget(old);
    if (old.items.length != widget.items.length) {
      _drag = DampedDrag(
        tabCount: widget.items.length,
        initialIndex: widget.index,
      );
    }
    if (widget.index != _drag.value.target.round()) {
      _drag.snapTo(widget.index);
      _kick();
    }
  }

  @override
  void dispose() {
    _ticker.dispose();
    super.dispose();
  }

  void _kick() {
    if (_ticking) return;
    _ticking = true;
    _lastElapsed = Duration.zero;
    _ticker.start();
  }

  void _onTick(Duration elapsed) {
    final Duration delta = elapsed - _lastElapsed;
    _lastElapsed = elapsed;
    double dt = delta.inMicroseconds / 1000000.0;
    if (dt.isNaN || dt <= 0) dt = 1 / 60;
    if (dt > 1 / 30) dt = 1 / 30;

    final bool alive = _drag.step(dt) | _sway.step(dt) | _touchPress.step(dt);
    if (mounted) setState(() {});
    if (!alive) {
      _ticking = false;
      _ticker.stop();
    }
  }

  void _emit(int index) {
    if (index == _emittedIndex) return;
    _emittedIndex = index;
    widget.onChanged(index);
  }

  int _indexAt(double dx) {
    if (_tabWidth <= 0) return _drag.nearestIndex;
    final int i = ((dx - GlassMetrics.barPadding) / _tabWidth).floor();
    return i.clamp(0, widget.items.length - 1);
  }

  // ---------- 手势 ----------

  void _onTapDown(TapDownDetails d) {
    _touchPos = d.localPosition;
    _drag.pressDown();
    _touchPress.animateTo(1);
    _kick();
  }

  void _onTapUp(TapUpDetails d) {
    _touchPos = d.localPosition;
    final int i = _indexAt(_touchPos.dx);
    if (widget.animateOnTap) {
      _drag.animateToValue(i);
    } else {
      _drag.snapTo(i);
    }
    _emit(i);
    _drag.releaseUp();
    _touchPress.animateTo(0);
    _kick();
  }

  void _onTapCancel() {
    _drag.releaseUp();
    _touchPress.animateTo(0);
    _kick();
  }

  void _onDragStart(DragStartDetails d) {
    _touchPos = d.localPosition;
    _drag.pressDown();
    _touchPress.animateTo(1);
    _kick();
  }

  void _onDragUpdate(DragUpdateDetails d) {
    _touchPos = d.localPosition;
    _drag.dragBy(d.delta.dx, _tabWidth);
    _sway.drag(d.delta.dx);
    final int idx = _drag.value.target.round().clamp(0, widget.items.length - 1);
    if (idx != _emittedIndex) _emit(idx);
    _kick();
  }

  void _onDragEnd([DragEndDetails? _]) {
    final int idx = _drag.value.target.round().clamp(0, widget.items.length - 1);
    _drag.snapTo(idx);
    _emit(idx);
    _drag.releaseUp();
    _sway.offset.animateTo(0);
    _touchPress.animateTo(0);
    _kick();
  }

  // ---------- 构建 ----------

  @override
  Widget build(BuildContext context) {
    final GlassPalette p = GlassPalette(widget.isDark);
    final double barH = widget.height;

    return SizedBox(
      height: barH + widget.bottomGap,
      child: Stack(
        clipBehavior: Clip.none,
        children: [
          Positioned(
            left: widget.margin,
            right: widget.margin,
            top: 0,
            height: barH,
            child: LayoutBuilder(
              builder: (BuildContext ctx, BoxConstraints c) {
                _barWidth = c.maxWidth;
                _tabWidth =
                    (c.maxWidth - GlassMetrics.barPadding * 2) /
                    widget.items.length;
                return _buildDock(p, barH);
              },
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildDock(GlassPalette p, double barH) {
    final double press = _drag.pressProgress;
    final double tabScale = 1 + GlassMetrics.tabPressGrow * press;
    final double sway = _sway.resolve(_barWidth);

    final double restLeft =
        GlassMetrics.barPadding + _drag.value.value * _tabWidth;
    final double pillTop = (barH - GlassMetrics.pillHeight) / 2;
    final double pillLeft = restLeft + sway;
    final Rect pillRect = Rect.fromLTWH(
      pillLeft,
      pillTop,
      _tabWidth,
      GlassMetrics.pillHeight,
    );
    final double sx = _drag.stretchedScaleX;
    final double sy = _drag.stretchedScaleY;

    final double barScale =
        1 +
        (GlassMetrics.barPressGrowPx / (_barWidth <= 0 ? 360 : _barWidth)) *
            press;

    // 拖动时内容行跟着偏一点，玻璃才有「液体」的滞涩感。
    final double fraction = _barWidth <= 0
        ? 0
        : ((_drag.value.value - _drag.value.target) / 1.0).clamp(-1.0, 1.0);
    final double rowShift = fraction * 5.0;

    return Stack(
      clipBehavior: Clip.none,
      children: [
        // L1 栏体玻璃 + L1b 边缘折射 + 基础图标行
        Positioned.fill(
          child: Transform.scale(
            scale: barScale,
            child: _container(p, barH, tabScale, rowShift),
          ),
        ),

        // L2 选中块玻璃
        Positioned(
          left: pillLeft,
          top: pillTop,
          width: _tabWidth,
          height: GlassMetrics.pillHeight,
          child: IgnorePointer(
            child: Transform(
              transform: _pivotMatrix(
                Offset(_tabWidth / 2, GlassMetrics.pillHeight / 2),
                sx,
                sy,
              ),
              child: _pill(p, press),
            ),
          ),
        ),

        // L3 着色行：整行 accent，裁到选中块矩形，盖在玻璃之上
        Positioned.fill(
          child: IgnorePointer(
            child: Transform(
              transform: _pivotMatrix(pillRect.center, sx, sy),
              child: ClipPath(
                clipper: RRectClipper(pillRect),
                child: _row(
                  p,
                  color: p.accent,
                  tabScale: tabScale,
                  shift: rowShift,
                ),
              ),
            ),
          ),
        ),

        // 手指按点高光
        Positioned.fill(
          child: IgnorePointer(
            child: CustomPaint(
              painter: TouchGlowPainter(
                palette: p,
                position: _touchPos,
                press: _touchPress.value,
              ),
            ),
          ),
        ),

        // 手势层
        Positioned.fill(
          child: GestureDetector(
            behavior: HitTestBehavior.opaque,
            onTapDown: _onTapDown,
            onTapUp: _onTapUp,
            onTapCancel: _onTapCancel,
            onHorizontalDragStart: _onDragStart,
            onHorizontalDragUpdate: _onDragUpdate,
            onHorizontalDragEnd: _onDragEnd,
            onHorizontalDragCancel: () => _onDragEnd(),
          ),
        ),
      ],
    );
  }

  /// 绕 [pivot] 缩放的矩阵（Transform.scale 只能绕中心）。
  Matrix4 _pivotMatrix(Offset pivot, double sx, double sy) {
    return Matrix4.identity()
      ..translate(pivot.dx, pivot.dy)
      ..scale(sx, sy)
      ..translate(-pivot.dx, -pivot.dy);
  }

  Widget _container(
    GlassPalette p,
    double barH,
    double tabScale,
    double rowShift,
  ) {
    final Size size = Size(_barWidth, barH);
    return Stack(
      clipBehavior: Clip.none,
      children: [
        // 玻璃本体：模糊 + 极淡的白
        Positioned.fill(
          child: ClipPath(
            clipper: const CapsuleClipper(),
            child: BackdropFilter(
              filter: ui.ImageFilter.blur(
                sigmaX: GlassMetrics.blurBar,
                sigmaY: GlassMetrics.blurBar,
                tileMode: TileMode.clamp,
              ),
              child: SizedBox.expand(
                child: ColoredBox(color: p.barFill),
              ),
            ),
          ),
        ),

        // 边缘折射带：环状区域里再采一次、放大 1.16，边缘就「厚」了
        if (widget.refraction)
          Positioned.fill(
            child: ClipPath(
              clipper: const RingClipper(band: GlassMetrics.refractionBand),
              child: BackdropFilter(
                filter: _lensFilter(
                  GlassMetrics.refractionMagnify,
                  size,
                  GlassMetrics.blurBar * 0.7,
                ),
                child: const SizedBox.expand(),
              ),
            ),
          ),

        // 表面：明暗、镜面、收边
        Positioned.fill(
          child: CustomPaint(
            painter: GlassBarPainter(
              palette: p,
              press: _drag.pressProgress,
            ),
          ),
        ),

        // 基础图标行
        Positioned.fill(
          child: Padding(
            padding: const EdgeInsets.symmetric(
              horizontal: GlassMetrics.barPadding,
            ),
            child: _row(
              p,
              color: p.label,
              tabScale: tabScale,
              shift: rowShift,
            ),
          ),
        ),
      ],
    );
  }

  Widget _pill(GlassPalette p, double press) {
    final Size size = Size(_tabWidth, GlassMetrics.pillHeight);
    return Stack(
      clipBehavior: Clip.none,
      children: [
        Positioned.fill(
          child: ClipPath(
            clipper: const CapsuleClipper(),
            child: BackdropFilter(
              filter: _lensFilter(
                widget.refraction ? 1 + 0.05 * press.clamp(0.0, 1.0) : 1.0,
                size,
                GlassMetrics.blurPill,
              ),
              child: const SizedBox.expand(),
            ),
          ),
        ),
        Positioned.fill(
          child: CustomPaint(
            painter: GlassPillPainter(palette: p, press: press),
          ),
        ),
      ],
    );
  }

  /// 放大 [magnify] 倍的采样（折射的 Flutter 近似），可叠加模糊。
  ui.ImageFilter _lensFilter(double magnify, Size size, double sigma) {
    final ui.ImageFilter blur = ui.ImageFilter.blur(
      sigmaX: sigma,
      sigmaY: sigma,
      tileMode: TileMode.clamp,
    );
    if (magnify == 1.0) return blur;
    final Offset c = Offset(size.width / 2, size.height / 2);
    final Matrix4 m = Matrix4.identity()
      ..translate(c.dx, c.dy)
      ..scale(magnify, magnify)
      ..translate(-c.dx, -c.dy);
    return ui.ImageFilter.compose(
      outer: ui.ImageFilter.matrix(m.storage),
      inner: blur,
    );
  }

  Widget _row(
    GlassPalette p, {
    required Color color,
    required double tabScale,
    required double shift,
  }) {
    return Transform.translate(
      offset: Offset(shift, 0),
      child: Row(
        children: [
          for (int i = 0; i < widget.items.length; i++)
            Expanded(
              child: Transform.scale(
                scale: tabScale,
                child: _tab(
                  p,
                  widget.items[i],
                  color: color,
                  selected: i == _drag.value.target.round(),
                ),
              ),
            ),
        ],
      ),
    );
  }

  Widget _tab(
    GlassPalette p,
    VantaDockItem item, {
    required Color color,
    required bool selected,
  }) {
    final IconData icon =
        (selected && item.activeIcon != null) ? item.activeIcon! : item.icon;
    final int badge = item.badge ?? 0;
    return Column(
      mainAxisAlignment: MainAxisAlignment.center,
      mainAxisSize: MainAxisSize.min,
      children: [
        SizedBox(
          height: GlassMetrics.tabIconSize,
          width: GlassMetrics.tabIconSize,
          child: Stack(
            clipBehavior: Clip.none,
            children: [
              Center(
                child: Icon(
                  icon,
                  size: GlassMetrics.tabIconSize,
                  color: color,
                ),
              ),
              if (badge > 0)
                Positioned(
                  right: -5,
                  top: -3,
                  child: Container(
                    padding: const EdgeInsets.symmetric(horizontal: 4),
                    constraints: const BoxConstraints(minWidth: 15),
                    height: 15,
                    decoration: BoxDecoration(
                      color: p.badge,
                      borderRadius: BorderRadius.circular(8),
                      border: Border.all(color: p.badgeRing, width: 1.2),
                    ),
                    alignment: Alignment.center,
                    child: Text(
                      badge > 99 ? '99+' : '$badge',
                      style: const TextStyle(
                        color: Colors.white,
                        fontSize: 9,
                        height: 1.0,
                        fontWeight: FontWeight.w700,
                      ),
                    ),
                  ),
                ),
            ],
          ),
        ),
        const SizedBox(height: GlassMetrics.tabGap),
        Text(
          item.label,
          maxLines: 1,
          overflow: TextOverflow.clip,
          style: TextStyle(
            color: color,
            fontSize: GlassMetrics.tabLabelSize,
            height: 1.1,
            fontWeight: selected ? FontWeight.w600 : FontWeight.w500,
            letterSpacing: 0.1,
          ),
        ),
      ],
    );
  }
}
