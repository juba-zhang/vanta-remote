// VANTA 瀹夊崜绔?路 Apple 璇箟璁捐浠ょ墝锛?.6.0 璁捐閲嶆瀯锛?//
// 鍗曚竴浜嬪疄鏉ユ簮锛氶鑹?/ 瀛楀彿 / 鍦嗚 / 闂磋窛 / 鍔ㄦ晥鏇茬嚎锛屼笌妗岄潰绔?tokens.css 瀵归綈銆?// 缁勪欢閲岀姝㈠啓 Color(0xFF...) 瀛楅潰閲忥紝缁熶竴璧?VantaTokens锛涘瓧鍙峰彧鐢?VantaType 妗ｄ綅锛?// 鍦嗚鍙敤 VantaRadius 妗ｄ綅锛涘垎缁勭敤 grouped list銆?library vanta_tokens;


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
  });

  final bool isDark;

  final Color bg;

  final Color card;

  final Color fill1;

  final Color fill2;

  final Color fill3;

  final Color separator;
  final Color separatorStrong;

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

  static const VantaTokens dark = VantaTokens._(
    isDark: true,
    bg: Color(0xFF000000),
    card: Color(0xFF1C1C1E),
    fill1: Color(0xFF242426),
    fill2: Color(0xFF2C2C2E),
    fill3: Color(0xFF3A3A3C),
    separator: Color(0xFF38383A),
    separatorStrong: Color(0xFF4A4A4E),
    label: Color(0xFFFFFFFF),
    label2: Color(0xFFB6BBC6),
    label3: Color(0xFF8E8E93),
    accent: Color(0xFF0A84FF),
    accentFill: Color(0xFF0974DF),
    accentText: Color(0xFF4CA6FF),
    accentSoft: Color(0x240A84FF),
    onAccent: Color(0xFFFFFFFF),
    pressOverlay: Color(0x1A000000),
    ok: Color(0xFF30D158),
    warn: Color(0xFFFF9F0A),
    danger: Color(0xFFFF453A),
    okSoft: Color(0x2430D158),
    warnSoft: Color(0x24FF9F0A),
    dangerSoft: Color(0x24FF453A),
    switchOff: Color(0xFF3A3D46),
    scrim: Color(0x73000000),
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
    label: Color(0xFF14161B),
    label2: Color(0xFF4C525C),
    label3: Color(0xFF666D7A),
    accent: Color(0xFF007AFF),
    accentFill: Color(0xFF0071EC),
    accentText: Color(0xFF0062CE),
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
  );

  static VantaTokens of(bool isDark) => isDark ? dark : light;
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

  // 鐠囶厺绠熺紒鍕値閿涙氨娲块幒銉﹀瑏閸樿缍?TextStyle 閻㈩煉绱濋柆鍨帳濮ｅ繐顦╅幍瀣晸鐎涙褰跨悰宀勭彯
  static const TextStyle pageTitle = TextStyle(
    fontSize: 34,
    height: 41 / 34,
    fontWeight: FontWeight.w700,
    letterSpacing: -0.4,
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

  static const TextStyle mono = TextStyle(
    fontSize: 15,
    height: 20 / 15,
    fontFamily: 'monospace',
    fontFeatures: [FontFeature.tabularFigures()],
  );
}

class VantaRadius {
  const VantaRadius._();
  static const double sm = 10;
  static const double md = 14;
  static const double lg = 20;
  static const double xl = 22;
  static const double pill = 999;

  static const BorderRadius brSm = BorderRadius.all(Radius.circular(sm));
  static const BorderRadius brMd = BorderRadius.all(Radius.circular(md));
  static const BorderRadius brLg = BorderRadius.all(Radius.circular(lg));
  static const BorderRadius brXl = BorderRadius.all(Radius.circular(xl));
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
