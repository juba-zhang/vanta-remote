import 'package:flutter/material.dart';

/// 让「底下的页面」在被新页面盖住时往左退、略微缩小并压暗 ——
/// 配合从右侧滑入的新页面，形成有前后层次的 push 观感（iOS 导航栈的手感）。
///
/// 用法：把根页面（这里是 App 的 Shell）整个包一层即可。
/// 它读的是当前路由的 [ModalRoute.secondaryAnimation]，有新页面压上来时 0→1。
class RouteParallax extends StatelessWidget {
  const RouteParallax({
    super.key,
    required this.child,
    this.distance = 26,
    this.scale = 0.014,
    this.dim = 0.12,
  });

  final Widget child;

  /// 往左退的距离（逻辑像素）
  final double distance;

  /// 缩小的比例
  final double scale;

  /// 压暗的程度（0 表示不压暗）
  final double dim;

  @override
  Widget build(BuildContext context) {
    final ModalRoute<Object?>? route = ModalRoute.of(context);
    final Animation<double> animation =
        route?.secondaryAnimation ?? kAlwaysDismissedAnimation;

    return AnimatedBuilder(
      animation: animation,
      builder: (BuildContext context, Widget? built) {
        final double v =
            Curves.easeOutCubic.transform(animation.value.clamp(0.0, 1.0));
        if (v <= 0.001) return built!;
        return Stack(
          fit: StackFit.expand,
          children: <Widget>[
            Transform.translate(
              offset: Offset(-distance * v, 0),
              child: Transform.scale(scale: 1 - scale * v, child: built),
            ),
            Positioned.fill(
              child: IgnorePointer(
                child: ColoredBox(
                  color: Colors.black.withOpacity(dim * v),
                ),
              ),
            ),
          ],
        );
      },
      child: child,
    );
  }
}

/// 从右侧滑入的页面路由。自带「退场时原路滑回」，时长比进入略短
/// （退出要显得更干脆，进入要显得更从容）。
Route<T> vantaSlideRoute<T>(WidgetBuilder builder) {
  return PageRouteBuilder<T>(
    transitionDuration: const Duration(milliseconds: 380),
    reverseTransitionDuration: const Duration(milliseconds: 300),
    pageBuilder: (BuildContext context, Animation<double> animation,
            Animation<double> secondaryAnimation) =>
        builder(context),
    transitionsBuilder: (BuildContext context, Animation<double> animation,
        Animation<double> secondaryAnimation, Widget child) {
      final Animation<double> curved = CurvedAnimation(
        parent: animation,
        curve: Curves.easeOutCubic,
        reverseCurve: Curves.easeInCubic,
      );
      return SlideTransition(
        position: Tween<Offset>(
          begin: const Offset(1, 0),
          end: Offset.zero,
        ).animate(curved),
        child: child,
      );
    },
  );
}