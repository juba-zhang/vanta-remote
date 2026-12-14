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
/// **只有一层玻璃**：整条栏 = 一次 `BackdropFilter` 模糊 + 一层薄色，
/// 选中块只是这一层里的半透明高亮，没有第二个模糊、也没有边缘折射环。
///
/// ```text
/// L0  真实页面内容   —— 列表滑到栏下时被 L1 采到
/// L1  栏体玻璃       —— blur(22) + 薄白 + 竖向明暗 + 细描边（无镜面反光）
///        ├ 选中块高亮  —— 同一层内，上亮下暗 + 细描边
///        └ 图标行      —— 底层灰、选中黄行裁到选中块内变 accent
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

    final bool alive = _drag.step(dt) | _sway.step(dt);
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
    _kick();
  }

  void _onTapCancel() {
    _drag.releaseUp();
    _kick();
  }

  void _onDragStart(DragStartDetails d) {
    _touchPos = d.localPosition;
    _drag.pressDown();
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
    _kick();
  }

  // ---------- 构建 ----------

  @override
  Widget build(BuildContext context) {
    final GlassPalette p = GlassPalette(widget.isDark);
    final double barH = widget.height;
    // 手势导航的「小白条」有自己的安全区，Dock 必须抬到它上面去，
    // 否则会被系统那条横线压住、还会抢掉它的上滑手势。
    final EdgeInsets viewPadding = MediaQuery.of(context).viewPadding;
    final double systemInset = viewPadding.bottom;
    final double gap = widget.bottomGap + systemInset;

    return SizedBox(
      height: barH + gap,
      child: Stack(
        clipBehavior: Clip.none,
        children: [
          Positioned(
            left: 0,
            right: 0,
            top: 0,
            height: barH,
            // 平板/横屏：Dock 不再拉满整屏，居中收窄到 560dp 以内
            child: Center(
              child: ConstrainedBox(
                constraints: const BoxConstraints(maxWidth: 560),
                child: Padding(
                  padding: EdgeInsets.symmetric(horizontal: widget.margin),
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
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildDock(GlassPalette p, double barH) {
    final double press = _drag.pressProgress;
    // 基础行不缩放，只有选中那一格在按住时被「镜片」顶大
    const double tabScale = 1.0;
    final double lens = 1.10 + 0.24 * press;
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
        // 外投影：画在胶囊裁剪之外，否则会被 ClipPath 吃掉（或反过来糊进栏体内部）。
        Positioned.fill(
          child: IgnorePointer(
            child: Transform.scale(
              scale: barScale,
              child: CustomPaint(painter: GlassBarShadowPainter(palette: p)),
            ),
          ),
        ),

        // 唯一的一层玻璃：一次模糊 + 一层薄色 + 选中块高亮 + 描边，全部在同一个裁剪里
        Positioned.fill(
          child: Transform.scale(
            scale: barScale,
            child: ClipPath(
              clipper: const CapsuleClipper(),
              child: Stack(
                clipBehavior: Clip.none,
                children: [
                  // 1. 模糊背景 + 极薄的一层白：玻璃本体
                  Positioned.fill(
                    child: BackdropFilter(
                      filter: ui.ImageFilter.blur(
                        sigmaX: GlassMetrics.blurBar,
                        sigmaY: GlassMetrics.blurBar,
                        tileMode: TileMode.clamp,
                      ),
                      child: ColoredBox(color: p.barFill),
                    ),
                  ),

                  // 2. 选中块：同一层里的半透明高亮，不再单独模糊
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
                        child: CustomPaint(
                          painter: GlassPillPainter(palette: p, press: press),
                        ),
                      ),
                    ),
                  ),

                  // 3. 表面：竖向明暗、一圈细描边（不再有顶部镜面高光）
                  Positioned.fill(
                    child: IgnorePointer(
                      child: CustomPaint(
                        painter: GlassBarPainter(palette: p),
                      ),
                    ),
                  ),

                  // 4. 基础图标行（胶囊下面那一段被挖掉，
                  //    这样胶囊里只剩放大后的那一份，不会出现两层图标）
                  Positioned.fill(
                    child: IgnorePointer(
                      child: ClipPath(
                        clipper: ExcludeRRectClipper(pillRect),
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
                    ),
                  ),

                  // 5. 镜片：把胶囊底下那一段「同一份」内容放大。
                  //    基础行已经在胶囊范围内被挖空，所以这里不是叠加，
                  //    而是那一格的唯一一份内容被透镜放大。
                  Positioned.fill(
                    child: IgnorePointer(
                      child: ClipPath(
                        clipper: RRectClipper(pillRect),
                        child: Transform(
                          transform: _pivotMatrix(
                            pillRect.center,
                            lens,
                            lens,
                          ),
                          child: Padding(
                            padding: const EdgeInsets.symmetric(
                              horizontal: GlassMetrics.barPadding,
                            ),
                            child: _row(
                              p,
                              color: p.labelSelected,
                              tabScale: tabScale,
                              shift: rowShift,
                            ),
                          ),
                        ),
                      ),
                    ),
                  ),
                ],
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

  /// 绕 [pivot] 缩放的矩阵（`Transform.scale` 只能绕中心）。
  Matrix4 _pivotMatrix(Offset pivot, double sx, double sy) {
    return Matrix4.identity()
      ..translate(pivot.dx, pivot.dy)
      ..scale(sx, sy)
      ..translate(-pivot.dx, -pivot.dy);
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
