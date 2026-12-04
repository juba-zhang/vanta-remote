import 'dart:math' as math;

import 'glass_tokens.dart';

/// 一个质量恒为 1 的阻尼谐振子，行为对齐 Compose 的
/// `Animatable(value, spec).animateTo(target, spring(damping, stiffness, threshold))`：
///
/// * ω² = stiffness，c = 2 · ζ · √stiffness
/// * 每帧 6 次半隐式欧拉子步（和 Compose 的解析解在小步长下几乎一致，
///   但实现简单、不会因为极端参数发散）
/// * 收敛判据：位移小于 threshold 且速度小于 threshold · 10，直接吸附到目标值
class Spring {
  Spring(this.spec, {double initial = 0})
      : _value = initial,
        _target = initial;

  final GlassSpringSpec spec;

  double _value;
  double _target;
  double _velocity = 0;

  double get value => _value;
  double get target => _target;
  double get velocity => _velocity;

  void animateTo(double target) => _target = target;

  void snapTo(double v) {
    _value = v;
    _target = v;
    _velocity = 0;
  }

  /// 只改位移，不动目标（拖动时用：位移被手指拽走，弹簧随后把目标吸回来）。
  void nudge(double v) => _value = v;

  bool get settled =>
      (_value - _target).abs() < spec.threshold &&
      _velocity.abs() < spec.threshold * 10;

  /// 推进 [dt] 秒，返回本帧是否还在动。
  bool step(double dt) {
    if (settled) {
      _value = _target;
      _velocity = 0;
      return false;
    }
    const int substeps = 6;
    final double h = dt / substeps;
    final double k = spec.stiffness;
    final double c = 2 * spec.dampingRatio * math.sqrt(k);
    for (int i = 0; i < substeps; i++) {
      final double a = -k * (_value - _target) - c * _velocity;
      _velocity += a * h;
      _value += _velocity * h;
    }
    if (settled) {
      _value = _target;
      _velocity = 0;
      return false;
    }
    return true;
  }
}

/// 速度估计：保留最近 100ms 的采样，用首尾差分。
/// Compose 的 `VelocityTracker` 是一路最小二乘，短窗口下差分足够。
class _VelocityTracker {
  final List<double> _t = <double>[];
  final List<double> _v = <double>[];

  void reset() {
    _t.clear();
    _v.clear();
  }

  void add(double timeMs, double value) {
    _t.add(timeMs);
    _v.add(value);
    while (_t.length > 2 && timeMs - _t.first > 100) {
      _t.removeAt(0);
      _v.removeAt(0);
    }
  }

  double estimate(double fallback) {
    if (_t.length < 2) return fallback;
    final double dt = _t.last - _t.first;
    if (dt <= 0) return fallback;
    return (_v.last - _v.first) / dt * 1000;
  }
}

/// `DampedDragAnimation` 的 Dart 版本：一条位移弹簧 + 速度 + 按压进度 +
/// 双向缩放，全部由单个 Ticker 驱动。
class DampedDrag {
  DampedDrag({required this.tabCount, required int initialIndex})
      : value = Spring(GlassSpringSpec.value, initial: initialIndex.toDouble()),
        velocity = Spring(GlassSpringSpec.velocity),
        press = Spring(GlassSpringSpec.press),
        scaleX = Spring(GlassSpringSpec.scaleX, initial: 1),
        scaleY = Spring(GlassSpringSpec.scaleY, initial: 1);

  final int tabCount;
  final Spring value;
  final Spring velocity;
  final Spring press;
  final Spring scaleX;
  final Spring scaleY;

  final _VelocityTracker _tracker = _VelocityTracker();
  double _clockMs = 0;
  bool _feedVelocity = false;

  /// 0..1 的进度，用于环境光/着色层。
  double get progress {
    if (tabCount < 2) return 0;
    return (value.value / (tabCount - 1)).clamp(0.0, 1.0);
  }

  double get pressProgress => press.value.clamp(0.0, 1.0);

  int get nearestIndex => value.target.round().clamp(0, tabCount - 1);

  /// 按下：进度 → 1，双向缩放 → 78/56。
  void pressDown() {
    _tracker.reset();
    press.animateTo(1);
    scaleX.animateTo(GlassMetrics.pressedPillScale);
    scaleY.animateTo(GlassMetrics.pressedPillScale);
  }

  /// 松手：进度 → 0，缩放 → 1。
  void releaseUp() {
    press.animateTo(0);
    scaleX.animateTo(1);
    scaleY.animateTo(1);
  }

  /// 拖动中：位移直接跟手，同时记录采样点。
  void dragBy(double deltaDp, double tabWidthDp) {
    final double span = (tabCount - 1).toDouble();
    final double next = (value.target + deltaDp / tabWidthDp).clamp(0.0, span);
    value.animateTo(next);
    _feedVelocity = true;
  }

  /// 松手吸附到某个 tab。
  void snapTo(int index) {
    value.animateTo(index.toDouble().clamp(0, (tabCount - 1).toDouble()));
    velocity.animateTo(0);
  }

  /// 从外部（例如点击）切到某个 tab：先压一下再弹开，观感和点按一致。
  void animateToValue(int index) {
    pressDown();
    snapTo(index);
    _feedVelocity = true;
  }

  /// 推进一帧，返回是否还需要继续 tick。
  bool step(double dt) {
    _clockMs += dt * 1000;
    bool alive = false;
    if (value.step(dt)) alive = true;

    if (_feedVelocity) {
      _tracker.add(_clockMs, value.value);
      final double span = math.max(1, tabCount - 1).toDouble();
      final double v = _tracker.estimate(0) / span;
      velocity.animateTo(v.clamp(-8.0, 8.0));
      if (value.settled) _feedVelocity = false;
    }

    if (velocity.step(dt)) alive = true;
    if (press.step(dt)) alive = true;
    if (scaleX.step(dt)) alive = true;
    if (scaleY.step(dt)) alive = true;
    return alive;
  }

  /// 选中块的横向缩放：速度越大越扁/越窄（源码 0.75 / 0.25 的不对称权重）。
  double get stretchedScaleX {
    final double v = velocity.value / 10;
    final double k = (v * 0.75).clamp(-0.2, 0.2);
    return scaleX.value / (1 - k);
  }

  double get stretchedScaleY {
    final double v = velocity.value / 10;
    final double k = (v * 0.25).clamp(-0.2, 0.2);
    return scaleY.value * (1 - k);
  }
}

/// 整条栏横向甩动：`4dp * sign(fraction) * EaseOut(|fraction|)`。
/// 用一条 `spring(1, 300, 0.5)` 把累积的甩动量拉回 0。
class PanelSway {
  final Spring offset = Spring(GlassSpringSpec.panel);

  void drag(double deltaDp) {
    offset.nudge(offset.value + deltaDp);
    offset.animateTo(0);
  }

  /// 位移换算成实际 dp。
  double resolve(double barWidthDp) {
    if (barWidthDp <= 0) return 0;
    final double fraction =
        (offset.value / barWidthDp).clamp(-1.0, 1.0);
    if (fraction == 0) return 0;
    final double eased = 1 - math.pow(1 - fraction.abs(), 3).toDouble();
    return GlassMetrics.panelOffsetMax * fraction.sign * eased;
  }

  bool step(double dt) => offset.step(dt);
}
