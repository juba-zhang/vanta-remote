import 'dart:math' as math;
import 'dart:ui' as ui;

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
    return Path()..addRRect(RRect.fromRectAndRadius(r, Radius.circular(r.height / 2)));
  }

  @override
  bool shouldReclip(covariant CapsuleClipper oldClipper) => oldClipper.inset != inset;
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

/// 45° 方向的高光：源码 `Highlight.Default(angle = 45°, falloff = 1)` 的
/// `intensity = pow(|dot(grad, normal)|, falloff)`，在矩形上正好等价于
/// 一条左上 → 右下、两端亮中间暗的线性渐变。
LinearGradient _rimGradient(Color color, double alpha) {
  return LinearGradient(
    begin: Alignment.topLeft,
    end: Alignment.bottomRight,
    colors: [
      color.withOpacity(alpha),
      color.withOpacity(alpha * 0.10),
      color.withOpacity(alpha),
    ],
    stops: const [0.0, 0.52, 1.0],
  );
}

/// 容器玻璃自身的表面处理：冷色光泽 + 45° 高光边 + 底部内阴影。
class BarSurfacePainter extends CustomPainter {
  const BarSurfacePainter({required this.palette, required this.press});

  final GlassPalette palette;
  final double press;

  @override
  void paint(Canvas canvas, Size size) {
    final Rect rect = Offset.zero & size;
    final double radius = size.height / 2;
    final RRect rrect = RRect.fromRectAndRadius(rect, Radius.circular(radius));

    // vibrancy：顶部一层极淡的冷白，让玻璃不是死板的纯色。
    canvas.save();
    canvas.clipRRect(rrect);
    final Paint sheen = Paint()
      ..shader = LinearGradient(
        begin: Alignment.topCenter,
        end: Alignment.bottomCenter,
        colors: [
          palette.sheen,
          Colors.transparent,
          palette.sheen.withOpacity(palette.sheen.opacity * 0.35),
        ],
        stops: const [0.0, 0.55, 1.0],
      ).createShader(rect);
    canvas.drawRect(rect, sheen);
    canvas.restore();

    // 45° 高光边（blend Plus，和源码一致）。
    final Paint rim = Paint()
      ..style = PaintingStyle.stroke
      ..strokeWidth = 1.15
      ..blendMode = BlendMode.plus
      ..shader = _rimGradient(palette.rim, palette.barRimAlpha)
          .createShader(rect.deflate(0.6));
    canvas.drawRRect(rrect.deflate(0.6), rim);

    // 底部内阴影：让玻璃看起来有厚度。
    canvas.save();
    canvas.clipRRect(rrect);
    final Paint inner = Paint()
      ..style = PaintingStyle.stroke
      ..strokeWidth = 10
      ..color = palette.innerShadow.withOpacity(
        palette.innerShadow.opacity * (0.32 + 0.25 * press),
      )
      ..maskFilter = const MaskFilter.blur(BlurStyle.normal, 5);
    canvas.drawRRect(rrect, inner);
    canvas.restore();
  }

  @override
  bool shouldRepaint(covariant BarSurfacePainter oldDelegate) =>
      oldDelegate.press != press || oldDelegate.palette.isDark != palette.isDark;
}

/// 选中块的表面：内阴影、45° 高光边、按下时的色散与投影。
class PillSurfacePainter extends CustomPainter {
  const PillSurfacePainter({
    required this.palette,
    required this.press,
    required this.showDispersion,
  });

  final GlassPalette palette;
  final double press;
  final bool showDispersion;

  @override
  void paint(Canvas canvas, Size size) {
    final Rect rect = Offset.zero & size;
    final RRect rrect =
        RRect.fromRectAndRadius(rect, Radius.circular(size.height / 2));

    // 投影：只有按下时才出现（源码 Shadow(alpha = progress)）。
    if (press > 0.01) {
      canvas.drawRRect(
        rrect.shift(const Offset(0, 6)),
        Paint()
          ..color = Colors.black.withOpacity(0.34 * press)
          ..maskFilter = const MaskFilter.blur(BlurStyle.normal, 9),
      );
    }

    // 内阴影：`InnerShadow(radius = 8dp * progress)`。
    if (press > 0.01) {
      canvas.save();
      canvas.clipRRect(rrect);
      canvas.drawRRect(
        rrect,
        Paint()
          ..style = PaintingStyle.stroke
          ..strokeWidth = GlassMetrics.pillInnerShadow *
              GlassMetrics.pressedPillScale *
              press *
              0.5
          ..color = Colors.black.withOpacity(0.42 * press)
          ..maskFilter = MaskFilter.blur(
            BlurStyle.normal,
            math.max(0.5, GlassMetrics.pillInnerShadow * press * 0.45),
          ),
      );
      canvas.restore();
    }

    // 45° 高光边：`Highlight.Default.copy(alpha = progress)`。
    final double rimAlpha = palette.rimAlpha * press;
    if (rimAlpha > 0.004) {
      canvas.drawRRect(
        rrect.deflate(0.7),
        Paint()
          ..style = PaintingStyle.stroke
          ..strokeWidth = 1.25
          ..blendMode = BlendMode.plus
          ..shader =
              _rimGradient(palette.rim, rimAlpha).createShader(rect.deflate(0.7)),
      );
    }

    // 色散：`lens(chromaticAberration = true)` 的近似 —— 左右两侧各一条错位的
    // 红/青细弧，随按压强度显现。
    if (showDispersion && press > 0.02) {
      canvas.save();
      canvas.clipRRect(rrect);
      final double a = 0.20 * press;
      final Paint red = Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 1.6
        ..blendMode = BlendMode.plus
        ..color = const Color(0xFFFF4A5A).withOpacity(a)
        ..maskFilter = const MaskFilter.blur(BlurStyle.normal, 1.2);
      final Paint cyan = Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 1.6
        ..blendMode = BlendMode.plus
        ..color = const Color(0xFF4AD8FF).withOpacity(a)
        ..maskFilter = const MaskFilter.blur(BlurStyle.normal, 1.2);
      final double shift = 1.4 * press;
      canvas.drawRRect(rrect.shift(Offset(shift, 0)), red);
      canvas.drawRRect(rrect.shift(Offset(-shift, 0)), cyan);
      canvas.restore();
    }
  }

  @override
  bool shouldRepaint(covariant PillSurfacePainter oldDelegate) =>
      oldDelegate.press != press ||
      oldDelegate.showDispersion != showDispersion ||
      oldDelegate.palette.isDark != palette.isDark;
}

/// 环境光：贴在 Dock 背后的一团彩光。
///
/// 纯黑页面上 `BackdropFilter` 采到的全是黑，玻璃会彻底消失。Kyant 的示例
/// 靠一张彩色壁纸喂料，这里改成自己画三团径向渐变当作「壁纸」。
class AmbientBloomPainter extends CustomPainter {
  const AmbientBloomPainter({required this.palette, required this.progress});

  final GlassPalette palette;

  /// 当前选中 tab 的归一化位置（0..1），让光团跟着走。
  final double progress;

  @override
  void paint(Canvas canvas, Size size) {
    final List<Color> colors = palette.bloom;
    final double base = palette.bloomAlpha;
    final double h = size.height;
    final double w = size.width;

    final List<Offset> centers = [
      Offset(w * (0.18 + progress * 0.30), h * 0.72),
      Offset(w * (0.56 + progress * 0.12), h * 0.58),
      Offset(w * 0.88, h * 0.80),
    ];
    final List<double> radii = [w * 0.46, w * 0.40, w * 0.38];
    final List<double> alphas = [base, base * 0.78, base * 0.62];

    for (int i = 0; i < centers.length; i++) {
      canvas.drawCircle(
        centers[i],
        radii[i],
        Paint()
          ..blendMode = BlendMode.plus
          ..shader = ui.Gradient.radial(
            centers[i],
            radii[i],
            [
              colors[i % colors.length].withOpacity(alphas[i]),
              colors[i % colors.length].withOpacity(0),
            ],
          ),
      );
    }
  }

  @override
  bool shouldRepaint(covariant AmbientBloomPainter oldDelegate) =>
      oldDelegate.progress != progress ||
      oldDelegate.palette.isDark != palette.isDark;
}

/// 手指按点上的径向高光（InteractiveHighlight）。
class TouchGlowPainter extends CustomPainter {
  const TouchGlowPainter({
    required this.palette,
    required this.position,
    required this.press,
  });

  final GlassPalette palette;
  final Offset position;
  final double press;

  @override
  void paint(Canvas canvas, Size size) {
    if (press <= 0.01) return;
    final double radius = size.shortestSide * 1.5;
    canvas.drawRect(
      Offset.zero & size,
      Paint()
        ..blendMode = BlendMode.plus
        ..color = Colors.white.withOpacity(0.08 * press),
    );
    canvas.drawCircle(
      position,
      radius,
      Paint()
        ..blendMode = BlendMode.plus
        ..shader = ui.Gradient.radial(
          position,
          radius,
          [
            Colors.white
                .withOpacity(palette.touchGlowAlpha * press),
            Colors.white.withOpacity(0),
          ],
          [0.0, 1.0],
        ),
    );
  }

  @override
  bool shouldRepaint(covariant TouchGlowPainter oldDelegate) =>
      oldDelegate.press != press || oldDelegate.position != position;
}
