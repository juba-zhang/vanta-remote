import 'package:flutter/material.dart';

/// Tab 之间的过场：旧页淡出并往反方向退一点，新页从切换方向滑入，
/// 同时从 0.988 放大到 1 —— 让「换页」看起来是内容在动，而不是画面突然换了一张。
///
/// 关键点：所有页面**始终挂在树上**（不可见的用 [Offstage] + [TickerMode] 挂起），
/// 所以滚动位置、输入框内容、列表状态都不会因为切 Tab 而丢失，行为和 [IndexedStack] 一致。
class TabCrossFade extends StatefulWidget {
  const TabCrossFade({
    super.key,
    required this.index,
    required this.children,
    this.duration = const Duration(milliseconds: 380),
    this.slide = 30,
  }) : assert(children.length > 0);

  final int index;
  final List<Widget> children;
  final Duration duration;

  /// 新页滑入的距离（逻辑像素）。太大像页面跳转，太小看不出方向。
  final double slide;

  @override
  State<TabCrossFade> createState() => _TabCrossFadeState();
}

class _TabCrossFadeState extends State<TabCrossFade>
    with SingleTickerProviderStateMixin {
  late final AnimationController _controller = AnimationController(
    vsync: this,
    duration: widget.duration,
    value: 1,
  );
  late int _current = widget.index;
  late int _leaving = widget.index;
  int _direction = 1;

  @override
  void didUpdateWidget(covariant TabCrossFade oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.index != _current) {
      _leaving = _current;
      _direction = widget.index > _current ? 1 : -1;
      _current = widget.index;
      _controller.forward(from: 0);
    }
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  static double _ramp(double t, double begin, double end) {
    if (t <= begin) return 0;
    if (t >= end) return 1;
    return (t - begin) / (end - begin);
  }

  @override
  Widget build(BuildContext context) {
    return AnimatedBuilder(
      animation: _controller,
      builder: (BuildContext context, Widget? _) {
        final double t = _controller.value;
        final bool moving = t < 1;

        // 绘制顺序就是层叠顺序：隐藏的垫底、正在离场的中间、新页面最上面。
        // 每层都带固定的 ValueKey，重排时 Flutter 仍然按 key 复用 Element，状态不丢。
        final List<int> order = <int>[];
        for (int i = 0; i < widget.children.length; i++) {
          if (i != _current && !(moving && i == _leaving)) order.add(i);
        }
        if (moving && _leaving != _current) order.add(_leaving);
        order.add(_current);

        return ClipRect(
          child: Stack(
            fit: StackFit.expand,
            children: <Widget>[
              for (final int i in order) _slot(i, t, moving),
            ],
          ),
        );
      },
    );
  }

  Widget _slot(int index, double t, bool moving) {
    final bool isCurrent = index == _current;
    final bool isLeaving = moving && index == _leaving && _leaving != _current;
    final bool hidden = !isCurrent && !isLeaving;

    double dx = 0;
    double scale = 1;
    double opacity = 1;

    if (isCurrent) {
      // 位置走 easeInOutCubic：起步和收尾都被拉长，中段才是主要位移，
      // 这样 380ms 里「一直在动」，而不是前 80ms 冲完再干等。
      final double p = Curves.easeInOutCubic.transform(t);
      dx = _direction * widget.slide * (1 - p);
      scale = 0.988 + 0.012 * p;
      // 透明度铺满整段（0→0.85t）而不是前 60ms 就冲到 0.5，
      // 否则肉眼看是「啪一下换掉」再慢慢归位，不像过场。
      opacity = Curves.easeInOut.transform(_ramp(t, 0.04, 0.86));
    } else if (isLeaving) {
      final double q = Curves.easeInOutCubic.transform(t);
      dx = -_direction * widget.slide * 0.4 * q;
      scale = 1 - 0.008 * q;
      opacity = 1 - Curves.easeInOut.transform(_ramp(t, 0, 0.68));
    }

    return KeyedSubtree(
      key: ValueKey<int>(index),
      child: Offstage(
        offstage: hidden,
        child: TickerMode(
          enabled: !hidden,
          child: IgnorePointer(
            ignoring: hidden || isLeaving,
            child: Opacity(
              opacity: hidden ? 0 : opacity.clamp(0.0, 1.0),
              child: Transform.translate(
                offset: Offset(dx, 0),
                child: Transform.scale(scale: scale, child: widget.children[index]),
              ),
            ),
          ),
        ),
      ),
    );
  }
}