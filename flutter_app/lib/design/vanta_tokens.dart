// VANTA 安卓端 · Apple 语义设计令牌（2.6.0 设计重构）
//
// 单一事实来源：颜色 / 字号 / 圆角 / 间距 / 动效曲线，与桌面端 tokens.css 对齐。
// 组件里禁止写 Color(0xFF...) 字面量，统一走 VantaTokens；
// 字号只用 VantaType 档位；圆角只用 VantaRadius 档位；分组用 grouped list。
library vanta_tokens;

import 'package:flutter/cupertino.dart';

class VantaTokens {
  const VantaTokens._({
    required this.isDark,
    required this.bg,
    required this.card,
    required this.fill1,
    required this.fill2,
    required this.fill3,
    required this.separator,
    required this.separatorStrong,
    required this.hairline,
    required this.cardRing,
    required this.shadowCard,
    required this.label,
    required this.label2,
    required this.label3,
    required this.accent,
    required this.accentFill,
    required this.accentText,
    required this.accentSoft,
    required this.onAccent,
    required this.pressOverlay,
    required this.ok,
    required this.warn,
    required this.danger,
    required this.okSoft,
    required this.warnSoft,
    required this.dangerSoft,
    required this.switchOff,
    required this.scrim,
    required this.matBar,
    required this.matThick,
    required this.matPopover,
    required this.onAccentSoft,
  });

  final bool isDark;

  final Color bg;
  final Color card;

  final Color fill1;
  final Color fill2;
  final Color fill3;

  final Color separator;
  final Color separatorStrong;
  final Color hairline;
  final Color cardRing;
  final Color shadowCard;

  final Color label;
  final Color label2;
  final Color label3;

  final Color accent;
  final Color accentFill;
  final Color accentText;
  final Color accentSoft;

  final Color onAccent;
  final Color pressOverlay;

  final Color ok;
  final Color warn;
  final Color danger;
  final Color okSoft;
  final Color warnSoft;
  final Color dangerSoft;

  final Color switchOff;
  final Color scrim;

  /// 顶部工具栏 / 底部导航的毛玻璃底色（配合 BackdropFilter 使用）。
  final Color matBar;
  final Color matThick;
  final Color matPopover;

  /// 比 accentSoft 再深一层的选中 / 胶囊底色。
  final Color onAccentSoft;

  static const VantaTokens dark = VantaTokens._(
    isDark: true,
    bg: Color(0xFF000000),
    card: Color(0xFF1C1C1E),
    fill1: Color(0xFF242426),
    fill2: Color(0xFF2C2C2E),
    fill3: Color(0xFF3A3A3C),
    separator: Color(0xFF38383A),
    separatorStrong: Color(0xFF4A4A4E),
    hairline: Color(0x1FFFFFFF),
    cardRing: Color(0x0FFFFFFF),
    shadowCard: Color(0x57000000),
    label: Color(0xFFF5F5F7),
    label2: Color(0xFFB6BBC6),
    label3: Color(0xFF8E8E93),
    accent: Color(0xFF0A84FF),
    accentFill: Color(0xFF0974DF),
    accentText: Color(0xFF6CB8FF),
    accentSoft: Color(0x2E0A84FF),
    onAccent: Color(0xFFFFFFFF),
    pressOverlay: Color(0x1A000000),
    ok: Color(0xFF30D158),
    warn: Color(0xFFFF9F0A),
    danger: Color(0xFFFF453A),
    okSoft: Color(0x2930D158),
    warnSoft: Color(0x29FF9F0A),
    dangerSoft: Color(0x2EFF453A),
    switchOff: Color(0xFF3A3D46),
    scrim: Color(0x73000000),
    matBar: Color(0x9E1C1C1E),
    matThick: Color(0xC71E1E20),
    matPopover: Color(0xD626262A),
    onAccentSoft: Color(0x470A84FF),
  );

  static const VantaTokens light = VantaTokens._(
    isDark: false,
    bg: Color(0xFFF2F2F7),
    card: Color(0xFFFFFFFF),
    fill1: Color(0xFFF4F5F8),
    fill2: Color(0xFFEDEFF3),
    fill3: Color(0xFFE4E7EC),
    separator: Color(0xFFD8DCE3),
    separatorStrong: Color(0xFFC2C7D0),
    hairline: Color(0x243C3C43),
    cardRing: Color(0x0A000000),
    shadowCard: Color(0x12101828),
    label: Color(0xFF1C1C1E),
    label2: Color(0xFF4C525C),
    label3: Color(0xFF666D7A),
    accent: Color(0xFF007AFF),
    accentFill: Color(0xFF0071EC),
    accentText: Color(0xFF0066D6),
    accentSoft: Color(0x1A007AFF),
    onAccent: Color(0xFFFFFFFF),
    pressOverlay: Color(0x1A000000),
    ok: Color(0xFF17803A),
    warn: Color(0xFFB25000),
    danger: Color(0xFFD70015),
    okSoft: Color(0x1F17803A),
    warnSoft: Color(0x1FB25000),
    dangerSoft: Color(0x1FD70015),
    switchOff: Color(0xFFD5D8DE),
    scrim: Color(0x47000000),
    matBar: Color(0x8FFFFFFF),
    matThick: Color(0xB8FFFFFF),
    matPopover: Color(0xD1FAFAFC),
    onAccentSoft: Color(0x2E007AFF),
  );

  static VantaTokens of(bool isDark) => isDark ? dark : light;
}

/// 远程桌面预览插画的固定配色（不随主题切换，设计稿里的深蓝桌面）。
class VantaPreview {
  const VantaPreview._();

  static const Color bgTop = Color(0xFF27336E);
  static const Color bgMid = Color(0xFF1B1F4C);
  static const Color bgBottom = Color(0xFF120F2A);

  static const Color glowBlue = Color(0x8C5C80FF);
  static const Color glowOrange = Color(0x61FF9254);
  static const Color glowPurple = Color(0x4DAA5CFF);
  static const Color glowBlueEnd = Color(0x005C80FF);
  static const Color glowOrangeEnd = Color(0x00FF9254);
  static const Color glowPurpleEnd = Color(0x00AA5CFF);

  static const Color white = Color(0xFFFFFFFF);
  static const Color menubarBg = Color(0x1AFFFFFF);
  static const Color menubarText = Color(0xD1FFFFFF);
  static const Color menubarStrong = Color(0xF5FFFFFF);

  static const Color windowBg = Color(0xFFF6F7FB);
  static const Color windowTitleBg = Color(0xFFE9ECF3);
  static const Color windowSideBg = Color(0xFFEEF1F7);
  static const Color windowText = Color(0xFF1C1C1E);
  static const Color windowSideText = Color(0x9E000000);
  static const Color windowSideLabel = Color(0x57000000);
  static const Color windowSelectBg = Color(0x1F007AFF);
  static const Color windowSelectText = Color(0xFF0066D6);
  static const Color windowDot1 = Color(0xFFFF5F57);
  static const Color windowDot2 = Color(0xFFFEBC2E);
  static const Color windowDot3 = Color(0xFF28C840);
  static const Color windowTitleText = Color(0x85000000);
  static const Color windowLine = Color(0x1F000000);
  static const Color windowLineSoft = Color(0x14000000);
  static const Color fileCard = Color(0xFFFFFFFF);

  static const Color fileBlueA = Color(0xFF7CC4FF);
  static const Color fileBlueB = Color(0xFF2E8BFF);
  static const Color fileGreenA = Color(0xFF8CE7A6);
  static const Color fileGreenB = Color(0xFF34C759);
  static const Color fileOrangeA = Color(0xFFFFD082);
  static const Color fileOrangeB = Color(0xFFFF9500);
  static const Color filePurpleA = Color(0xFFDCB0FF);
  static const Color filePurpleB = Color(0xFFAF52DE);
  static const Color fileTealA = Color(0xFF8FE3FA);
  static const Color fileTealB = Color(0xFF32ADE6);
  static const Color fileGrayA = Color(0xFFD8D8DE);
  static const Color fileGrayB = Color(0xFFA9A9B2);

  static const Color dockBg = Color(0x29FFFFFF);
  static const Color dockBorder = Color(0x38FFFFFF);
  static const Color dockBlueA = Color(0xFF5BC8FF);
  static const Color dockBlueB = Color(0xFF007AFF);
  static const Color dockGreenA = Color(0xFF8CE7A6);
  static const Color dockGreenB = Color(0xFF2DBE58);
  static const Color dockOrangeA = Color(0xFFFFD082);
  static const Color dockOrangeB = Color(0xFFFF9500);
  static const Color dockPurpleA = Color(0xFFDCB0FF);
  static const Color dockPurpleB = Color(0xFFAF52DE);
  static const Color dockRedA = Color(0xFFFF9A9A);
  static const Color dockRedB = Color(0xFFFF3B30);
  static const Color dockGrayA = Color(0xFFD8D8DE);
  static const Color dockGrayB = Color(0xFF9C9CA6);

  static const Color chipBg = Color(0x80101016);
  static const Color chipBorder = Color(0x29FFFFFF);
  static const Color chipText = Color(0xF0FFFFFF);

  static const Color liveGreen = Color(0xFF30D158);
  static const Color liveRing = Color(0x3830D158);
}

/// 品牌渐变与语义色（设计稿里固定的蓝色渐变）。
class VantaBrand {
  const VantaBrand._();

  static const Color markTop = Color(0xFF45B0FF);
  static const Color markMid = Color(0xFF0066F5);
  static const Color markBottom = Color(0xFF00C4D6);

  static const Color avatarTop = Color(0xFF58B5FF);
  static const Color avatarMid = Color(0xFF0A7CFF);
  static const Color avatarBottom = Color(0xFF3E63DD);

  static const Color fabLightTop = Color(0xFF1E90FF);
  static const Color fabLightBottom = Color(0xFF0071E3);
  static const Color fabDarkTop = Color(0xFF2B9BFF);
  static const Color fabDarkBottom = Color(0xFF0A84FF);

  static const Color greenText = Color(0xFF1F8A3B);
  static const Color greenDarkText = Color(0xFF5CE07A);
  static const Color tealText = Color(0xFF0E87B8);
  static const Color purpleText = Color(0xFF9A3FC7);
}

class VantaType {
  const VantaType._();

  static const double largeTitle = 34;
  static const double title1 = 28;
  static const double title2 = 22;
  static const double title3 = 20;
  static const double headline = 17;
  static const double body = 17;
  static const double callout = 16;
  static const double subhead = 15;

  static const double footnote = 13;
  static const double caption1 = 12;
  static const double caption2 = 11;

  static const double lhLargeTitle = 41;
  static const double lhTitle3 = 25;
  static const double lhBody = 22;
  static const double lhCallout = 21;
  static const double lhFootnote = 18;

  // 页面标题：32 / 700，行高 1.08，字距 -0.025em（对齐 design/apple 大标题）。
  static const TextStyle pageTitle = TextStyle(
    fontSize: 32,
    height: 1.08,
    fontWeight: FontWeight.w700,
    letterSpacing: -0.8,
  );

  static const TextStyle sectionTitle = TextStyle(
    fontSize: 20,
    height: 25 / 20,
    fontWeight: FontWeight.w600,
    letterSpacing: -0.2,
  );

  static const TextStyle cardTitle = TextStyle(
    fontSize: 17,
    height: 22 / 17,
    fontWeight: FontWeight.w600,
  );

  static const TextStyle rowTitle = TextStyle(
    fontSize: 17,
    height: 22 / 17,
    fontWeight: FontWeight.w400,
  );

  static const TextStyle bodyText = TextStyle(fontSize: 17, height: 22 / 17);

  static const TextStyle secondary = TextStyle(fontSize: 15, height: 20 / 15);

  static const TextStyle footnoteText = TextStyle(fontSize: 13, height: 18 / 13);

  static const TextStyle caption = TextStyle(fontSize: 12, height: 16 / 12);

  // 设计稿里的 15.5/600 设备名、23/700 会话名、14/600 列表项名。
  static const TextStyle wordmark = TextStyle(
    fontSize: 12.5,
    height: 1.0,
    fontWeight: FontWeight.w700,
    letterSpacing: 2.1,
  );

  static const TextStyle heroFoot = TextStyle(
    fontSize: 12,
    height: 1.2,
    fontWeight: FontWeight.w500,
  );

  static const TextStyle heroTitle = TextStyle(
    fontSize: 15.5,
    height: 1.2,
    fontWeight: FontWeight.w600,
    letterSpacing: -0.15,
  );

  static const TextStyle heroName = TextStyle(
    fontSize: 23,
    height: 1.15,
    fontWeight: FontWeight.w700,
    letterSpacing: -0.5,
  );

  static const TextStyle sectionHeading = TextStyle(
    fontSize: 15.5,
    height: 1.2,
    fontWeight: FontWeight.w600,
    letterSpacing: -0.15,
  );

  static const TextStyle deviceName = TextStyle(
    fontSize: 14,
    height: 1.2,
    fontWeight: FontWeight.w600,
    letterSpacing: -0.07,
  );

  static const TextStyle chip = TextStyle(
    fontSize: 11,
    height: 1.1,
    fontWeight: FontWeight.w600,
  );

  static const TextStyle tiny = TextStyle(
    fontSize: 10.5,
    height: 1.2,
    fontWeight: FontWeight.w500,
  );

  static const TextStyle link = TextStyle(
    fontSize: 12.5,
    height: 1.2,
    fontWeight: FontWeight.w500,
  );

  static const TextStyle mono = TextStyle(
    fontSize: 15,
    height: 20 / 15,
    fontFamily: 'monospace',
    fontFeatures: [FontFeature.tabularFigures()],
  );
}

class VantaRadius {
  const VantaRadius._();
  static const double xs = 6;
  static const double sm = 10;
  static const double md = 14;
  static const double lg = 20;
  static const double xl = 22;
  static const double card = 18;
  static const double pill = 999;

  static const BorderRadius brXl = BorderRadius.all(Radius.circular(xl));
  static const BorderRadius brCard = BorderRadius.all(Radius.circular(card));
  static const BorderRadius brMd = BorderRadius.all(Radius.circular(md));
  static const BorderRadius brSm = BorderRadius.all(Radius.circular(sm));
}

class VantaSpace {
  const VantaSpace._();
  static const double s1 = 4;
  static const double s2 = 8;
  static const double s3 = 12;
  static const double s4 = 16;
  static const double s5 = 20;
  static const double s6 = 24;
  static const double s7 = 32;
  static const double s8 = 40;

  static const double gutter = 16;
}

class VantaControl {
  const VantaControl._();
  static const double touchMin = 44;
  static const double row = 52;
  static const double buttonLarge = 50;
  static const double buttonRegular = 44;
  static const double buttonSmall = 36;
  static const double appBar = 48;
}

class VantaMotion {
  const VantaMotion._();
  static const Duration fast = Duration(milliseconds: 120);
  static const Duration base = Duration(milliseconds: 200);
  static const Duration slow = Duration(milliseconds: 320);
  static const Duration page = Duration(milliseconds: 360);

  static const Curve standard = Cubic(0.32, 0.72, 0, 1);
  static const Curve out = Cubic(0.22, 1, 0.36, 1);
}
