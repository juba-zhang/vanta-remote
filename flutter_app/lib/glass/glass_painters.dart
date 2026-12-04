import 'dart:math' as math;

import 'package:flutter/material.dart';

import 'glass_tokens.dart';

/// 胶囊裁剪（底部导航容器）。
class CapsuleClipper extends CustomClipper<Path> {
  const CapsuleClipper({this.inset = 0});

  final double inset;

  @override
  Path getClip(Size size) {
    final Rect r = Rect.fromLTWH(
      inset,
      inset,
      math.max(0, size.width - inset * 2),
      math.max(0, size.height - inset * 2),
    );
    return Path()
      ..addRRect(RRect.fromRectAndRadius(r, Radius.circular(r.height / 2)));
  }

  @override
  bool shouldReclip(covariant CapsuleClipper oldClipper) =>
      oldClipper.inset != inset;
}

/// 环形裁剪：外胶囊减去内缩 [band] 的内胶囊，用来裁「边缘折射带」。
class RingClipper extends CustomClipper<Path> {
  const RingClipper({required this.band, this.inset = 0});

  final double band;
  final double inset;

  @override
  Path getClip(Size size) {
    final Rect outer = Rect.fromLTWH(
      inset,
      inset,
      math.max(0, size.width - inset * 2),
      math.max(0, size.height - inset * 2),
    );
    final Rect inner = outer.deflate(band);
    final Path p = Path()
      ..addRRect(
        RRect.fromRectAndRadius(outer, Radius.circular(outer.height / 2)),
      );
    if (inner.width <= 2 || inner.height <= 2) return p;
    final Path hole = Path()
      ..addRRect(
        RRect.fromRectAndRadius(inner, Radius.circular(inner.height / 2)),
      );
    return Path.combine(PathOperation.difference, p, hole);
  }

  @override
  bool shouldReclip(covariant RingClipper oldClipper) =>
      oldClipper.band != band || oldClipper.inset != inset;
}

/// 任意圆角矩形的裁剪（选中块）。
class RRectClipper extends CustomClipper<Path> {
  const RRectClipper(this.rect, {this.radius});

  final Rect rect;
  final double? radius;

  @override
  Path getClip(Size size) {
    final double r = radius ?? rect.height / 2;
    return Path()..addRRect(RRect.fromRectAndRadius(rect, Radius.circular(r)));
  }

  @override
  bool shouldReclip(covariant RRectClipper oldClipper) =>
      oldClipper.rect != rect || oldClipper.radius != radius;
}

/// 整条栏减去选中块：用来把「原尺寸」的图标行从胶囊里挖掉，
/// 这样胶囊里只剩下放大后的那一份，视觉上才是「同一层内容被镜片放大」，
/// 而不是「原图标 + 盖上去的放大图标」两张叠在一起。
class ExcludeRRectClipper extends CustomClipper<Path> {
  const ExcludeRRectClipper(this.rect, {this.radius});

  final Rect rect;
  final double? radius;

  @override
  Path getClip(Size size) {
    final Path outer = Path()..addRect(Offset.zero & size);
    final double r = radius ?? rect.height / 2;
    final Path hole = Path()
      ..addRRect(RRect.fromRectAndRadius(rect, Radius.circular(r)));
    return Path.combine(PathOperation.difference, outer, hole);
  }

  @override
  bool shouldReclip(covariant ExcludeRRectClipper oldClipper) =>
      oldClipper.rect != rect || oldClipper.radius != radius;
}

/// 只画在形状**外侧**的投影。
///
/// 直接 `drawRRect` 一个「填充 + 模糊」的话，模糊会把阴影渗进形状内部，
/// 等于给玻璃底面糊了一层灰。深色主题下这层灰还算「有厚度」，浅色主题下
/// 就是脏：栏体本该比页面白，结果被压成 `#D2D3D6`，白色选中块也跟着糊掉。
/// 这里用 `evenOdd` 把形状内部挖空再画，阴影只落在外面。
void paintOuterShadow(
  Canvas canvas,
  RRect rrect, {
  required Color color,
  required double blur,
  required double dy,
  double spread = 56,
}) {
  if (color.opacity <= 0) return;
  final Path outside = Path()
    ..fillType = PathFillType.evenOdd
    ..addRect(rrect.outerRect.inflate(spread))
    ..addRRect(rrect);
  canvas.save();
  canvas.clipPath(outside);
  canvas.drawRRect(
    rrect.shift(Offset(0, dy)),
    Paint()
      ..color = color
      ..maskFilter = MaskFilter.blur(BlurStyle.normal, blur),
  );
  canvas.restore();
}

/// 栏体的外投影。
///
/// 必须画在 [CapsuleClipper] 之外、并且只落在形状外面：画在里面会被裁掉
/// （之前就是画在里面，结果阴影全糊在玻璃自己身上，浅色主题下把栏体压成
/// 一条脏灰）；画在外面又会被胶囊裁剪吃掉。所以单独一层，画在裁剪之前。
class GlassBarShadowPainter extends CustomPainter {
  const GlassBarShadowPainter({required this.palette});

  final GlassPalette palette;

  @override
  void paint(Canvas canvas, Size size) {
    final Rect rect = Offset.zero & size;
    final RRect rrect = RRect.fromRectAndRadius(
      rect,
      Radius.circular(size.height / 2),
    );
    // 一层扩散（交代离地高度）+ 一层贴边（交代边缘）。
    paintOuterShadow(
      canvas,
      rrect,
      color: palette.barShadow,
      blur: 15,
      dy: 9,
    );
    paintOuterShadow(
      canvas,
      rrect.deflate(1),
      color: palette.barShadowEdge,
      blur: 5,
      dy: 3,
    );
  }

  @override
  bool shouldRepaint(covariant GlassBarShadowPainter oldDelegate) =>
      oldDelegate.palette.isDark != palette.isDark;
}

/// 玻璃外框：竖向明暗 + 顶部镜面高光 + 上下收边。
///
/// 这一层画在 [BackdropFilter] *之上*，所以它做的不是「模糊」，而是
/// 让那层模糊看起来有厚度、有倒角、有反光。
class GlassBarPainter extends CustomPainter {
  const GlassBarPainter({required this.palette, required this.press});

  final GlassPalette palette;
  final double press;

  @override
  void paint(Canvas canvas, Size size) {
    final Rect rect = Offset.zero & size;
    final double radius = size.height / 2;
    final RRect rrect = RRect.fromRectAndRadius(rect, Radius.circular(radius));

    // 1. 外投影画在裁剪外面的 [GlassBarShadowPainter] 上，这里不再画。

    canvas.save();
    canvas.clipRRect(rrect);

    // 2. 内部竖向明暗：顶部亮、底部暗，玻璃有体积。
    canvas.drawRect(
      rect,
      Paint()
        ..shader = LinearGradient(
          begin: Alignment.topCenter,
          end: Alignment.bottomCenter,
          colors: [
            palette.barGradientTop,
            Colors.transparent,
            palette.barGradientBottom,
          ],
          stops: const [0.0, 0.46, 1.0],
        ).createShader(rect),
    );

    // 3. 顶部镜面高光：上半部分一条横向的亮弧。
    final Rect spec = Rect.fromLTWH(
      rect.width * 0.10,
      -rect.height * 0.55,
      rect.width * 0.80,
      rect.height * 1.1,
    );
    canvas.drawOval(
      spec,
      Paint()
        ..color = palette.barSpecular.withOpacity(
          palette.barSpecular.opacity * (0.30 + 0.26 * press),
        )
        ..maskFilter = const MaskFilter.blur(BlurStyle.normal, 6),
    );

    canvas.restore();

    // 4. 一圈 1px 描边：浅色下是深色发丝线（白描边压在白色栏体上等于没有），
    //    深色下仍是上亮下暗的高光边。整条栏只有这一道边。
    canvas.drawRRect(
      rrect.deflate(0.6),
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 0.9
        ..shader = LinearGradient(
          begin: Alignment.topCenter,
          end: Alignment.bottomCenter,
          colors: [
            palette.barStrokeTop,
            palette.barStrokeTop.withOpacity(palette.barStrokeTop.opacity * 0.7),
            palette.barStrokeBottom,
          ],
          stops: const [0.0, 0.42, 1.0],
        ).createShader(rect.deflate(0.6)),
    );
  }

  @override
  bool shouldRepaint(covariant GlassBarPainter oldDelegate) =>
      oldDelegate.press != press || oldDelegate.palette.isDark != palette.isDark;
}

/// 选中块：亮面玻璃 + 镜面高光 + 细描边 + 投影。
class GlassPillPainter extends CustomPainter {
  const GlassPillPainter({
    required this.palette,
    required this.press,
  });

  final GlassPalette palette;
  final double press;

  @override
  void paint(Canvas canvas, Size size) {
    final Rect rect = Offset.zero & size;
    final RRect rrect = RRect.fromRectAndRadius(
      rect,
      Radius.circular(size.height / 2),
    );

    // 1. 投影：只落在胶囊外面，否则会把浅色主题的选中块糊成灰片。
    paintOuterShadow(
      canvas,
      rrect,
      color: palette.pillShadow.withOpacity(
        palette.pillShadow.opacity * (0.55 + 0.45 * press),
      ),
      blur: 8,
      dy: 3,
    );

    canvas.save();
    canvas.clipRRect(rrect);

    // 2. 填充：上亮下暗，玻璃有弧面。
    canvas.drawRect(
      rect,
      Paint()
        ..shader = LinearGradient(
          begin: Alignment.topCenter,
          end: Alignment.bottomCenter,
          colors: [palette.pillFillTop, palette.pillFillBottom],
        ).createShader(rect),
    );

    // 3. 顶部镜面：贴着上沿的一条亮带。
    canvas.drawOval(
      Rect.fromLTWH(
        rect.width * 0.06,
        -rect.height * 0.62,
        rect.width * 0.88,
        rect.height * 1.05,
      ),
      Paint()
        ..color = palette.pillSpecular.withOpacity(
          palette.pillSpecular.opacity * (0.55 + 0.25 * press),
        )
        ..maskFilter = const MaskFilter.blur(BlurStyle.normal, 3),
    );

    // 4. 按下时的内阴影（源码 InnerShadow(radius = 8dp * progress)）。
    if (press > 0.02) {
      canvas.drawRRect(
        rrect.deflate(1.2),
        Paint()
          ..style = PaintingStyle.stroke
          ..strokeWidth = GlassMetrics.pillInnerShadow * press * 0.6
          ..color = palette.pillInnerShadow.withOpacity(
            palette.pillInnerShadow.opacity * press,
          )
          ..maskFilter = MaskFilter.blur(
            BlurStyle.normal,
            math.max(0.5, GlassMetrics.pillInnerShadow * press * 0.55),
          ),
      );
    }

    canvas.restore();

    // 5. 细描边。
    canvas.drawRRect(
      rrect.deflate(0.5),
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 1.0
        ..color = palette.pillStroke,
    );
  }

  @override
  bool shouldRepaint(covariant GlassPillPainter oldDelegate) =>
      oldDelegate.press != press || oldDelegate.palette.isDark != palette.isDark;
}
