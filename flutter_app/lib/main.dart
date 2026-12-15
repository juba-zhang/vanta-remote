import 'dart:async';
import 'dart:math';
import 'dart:ui' as ui;

import 'package:flutter/cupertino.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'vanta_liquid_dock.dart';
import 'glass/glass_tokens.dart';
import 'design/vanta_tokens.dart';
import 'dashboard_screen.dart';
import 'motion/route_motion.dart';
import 'motion/tab_cross_fade.dart';
import 'account_screen.dart';
import 'host_screen.dart';
import 'ui/adaptive.dart';

/// 客户端版本号（与 pubspec / build.gradle 同步维护）。
const String kVantaVersion = '2.5.3';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  SystemChrome.setEnabledSystemUIMode(SystemUiMode.edgeToEdge);
  runApp(const VantaApp());
}

// ==================== 全局状态与数据模型 ====================

class RemoteDevice {
  final String id;
  final String name;
  final String os;
  final bool online;
  final int pingMs;
  final String verifyCode;

  const RemoteDevice({
    required this.id,
    required this.name,
    required this.os,
    required this.online,
    required this.pingMs,
    this.verifyCode = '',
  });

  factory RemoteDevice.fromMap(Map<dynamic, dynamic> map) {
    return RemoteDevice(
      id: (map['device_id'] ?? map['id'] ?? '').toString(),
      name: (map['name'] ?? '未命名节点').toString(),
      os: (map['os'] ?? 'Unknown OS').toString(),
      online: map['online'] == true,
      pingMs: (map['ping'] is int) ? map['ping'] as int : 18,
      verifyCode: (map['verify_code'] ?? '').toString(),
    );
  }
}

class RecentRecord {
  final String id;
  final String name;
  final String timeLabel;
  final bool success;

  const RecentRecord({
    required this.id,
    required this.name,
    required this.timeLabel,
    this.success = true,
  });
}

class VantaThemeController extends ChangeNotifier {
  static const _keyTheme = 'vanta.theme';
  bool _isDark = true;

  bool get isDark => _isDark;

  Future<void> load() async {
    final prefs = await SharedPreferences.getInstance();
    final saved = prefs.getString(_keyTheme);
    if (saved != null) {
      _isDark = saved != 'light';
      notifyListeners();
    }
  }

  Future<void> toggle() async {
    _isDark = !_isDark;
    notifyListeners();
    final prefs = await SharedPreferences.getInstance();
    await prefs.setString(_keyTheme, _isDark ? 'dark' : 'light');
  }
}

class VantaController extends ChangeNotifier {
  static const _channel = MethodChannel('vanta/native');

  bool loggedIn = false;
  String username = '未登录';
  String uid = '';
  String localDeviceId = '—';
  String verifyCode = '------';
  bool hostRunning = false;
  bool loadingDevices = false;

  String relayHost = '';
  int relayPort = 9000;
  int codecIndex = 1; // 1 = H.265, 0 = H.264
  bool autoLockOnExit = false;
  String hostMode = 'auto'; // 被控传输方式：auto / lan / relay（2.4.11 起首页可选）

  List<RemoteDevice> devices = [];
  List<RecentRecord> recents = [];

  Future<void> init() async {
    final prefs = await SharedPreferences.getInstance();
    relayHost = prefs.getString('vanta.relayHost') ?? '';
    relayPort = prefs.getInt('vanta.relayPort') ?? 9000;
    codecIndex = prefs.getInt('vanta.codec') ?? 1;
    autoLockOnExit = prefs.getBool('vanta.autoLock') ?? false;
    await syncNativeState();
  }

  /// 从原生层拉取账号、本机设备码、被控服务状态及云端设备列表
  Future<void> syncNativeState() async {
    loadingDevices = true;
    notifyListeners();
    try {
      final status = await _channel.invokeMethod<Map<dynamic, dynamic>>('getStatus');
      if (status != null) {
        loggedIn = status['loggedIn'] == true;
        username = (status['username'] ?? (loggedIn ? 'VANTA 用户' : '未登录')).toString();
        uid = (status['uid'] ?? '').toString();
        localDeviceId = (status['deviceId'] ?? '—').toString();
        hostRunning = status['hostRunning'] == true;
        verifyCode = (status['verifyCode'] ?? '------').toString();
        final hm = (status['hostMode'] ?? hostMode).toString();
        hostMode = (hm == 'lan' || hm == 'relay') ? hm : 'auto';

        final rawDevices = status['devices'];
        if (rawDevices is List) {
          devices = rawDevices
              .whereType<Map>()
              .map((e) => RemoteDevice.fromMap(e))
              .toList();
        }
      }
    } catch (_) {
      // 若原生端尚未实现 getStatus，保持优雅降级不崩溃
    } finally {
      loadingDevices = false;
      notifyListeners();
    }
  }

  /// 切换本机被控服务开关
  Future<bool> toggleHostService() async {
    final target = !hostRunning;
    try {
      final res = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'toggleHost',
        {'enable': target},
      );
      if (res != null) {
        hostRunning = res['running'] == true;
        verifyCode = (res['verifyCode'] ?? verifyCode).toString();
      } else {
        hostRunning = target;
        if (hostRunning && verifyCode == '------') {
          verifyCode = (100000 + Random().nextInt(900000)).toString();
        }
      }
      notifyListeners();
      return true;
    } catch (_) {
      // 兼容直接跳转原生 HostActivity
      await openHostPage();
      return false;
    }
  }

  /// 切换被控传输方式（auto / lan / relay）；只写 host_mode 这一个键，
  /// 端口、中继地址等仍归「高级被控」页管。
  Future<void> setHostMode(String mode) async {
    final m = (mode == 'lan' || mode == 'relay') ? mode : 'auto';
    try {
      await _channel.invokeMethod('hostSave', {'mode': m});
    } catch (_) {
      // 原生端不可用（理论上不会）：本地仍然切换，下次 getStatus 会纠正
    }
    hostMode = m;
    notifyListeners();
  }

  /// 刷新本机 6 位动态验证码
  Future<void> refreshVerifyCode() async {
    try {
      final res = await _channel.invokeMethod<String>('refreshVerifyCode');
      if (res != null && res.isNotEmpty) {
        verifyCode = res;
      } else {
        verifyCode = (100000 + Random().nextInt(900000)).toString();
      }
    } catch (_) {
      verifyCode = (100000 + Random().nextInt(900000)).toString();
    }
    notifyListeners();
  }

  /// 发起远程控制连接（透传参数给原生 ControllerActivity）
  Future<void> connectToTarget({
    required String deviceId,
    String deviceName = '',
    String pin = '',
    bool readOnly = false,
  }) async {
    final cleanId = deviceId.replaceAll(RegExp(r'\s+'), '');
    if (cleanId.isEmpty) return;

    final displayName = deviceName.isEmpty
        ? '远程节点 ${cleanId.substring(0, min(6, cleanId.length))}'
        : deviceName;

    // 记录最近连接历史
    recents.removeWhere((r) => r.id == cleanId);
    recents.insert(
      0,
      RecentRecord(
        id: cleanId,
        name: displayName,
        timeLabel: '刚刚',
      ),
    );
    if (recents.length > 6) recents.removeLast();
    notifyListeners();

    try {
      await _channel.invokeMethod('openController', {
        'deviceId': cleanId,
        'deviceName': displayName,
        'pin': pin.trim(),
        'readOnly': readOnly,
        'relayHost': relayHost,
        'relayPort': relayPort,
        'codec': codecIndex,
      });
    } catch (_) {
      try {
        await _channel.invokeMethod('openController');
      } catch (_) {}
    }
  }

  Future<void> openHostPage() async {
    try {
      await _channel.invokeMethod('openHost');
      await syncNativeState();
    } catch (_) {}
  }

  Future<void> openAccountPage() async {
    try {
      await _channel.invokeMethod('openAccount');
      await syncNativeState();
    } catch (_) {}
  }

  Future<void> saveNetworkSettings(String host, int port) async {
    relayHost = host.trim();
    relayPort = port;
    final prefs = await SharedPreferences.getInstance();
    await prefs.setString('vanta.relayHost', relayHost);
    await prefs.setInt('vanta.relayPort', relayPort);
    notifyListeners();
  }

  Future<void> setCodec(int idx) async {
    codecIndex = idx;
    final prefs = await SharedPreferences.getInstance();
    await prefs.setInt('vanta.codec', idx);
    notifyListeners();
  }

  Future<void> setAutoLock(bool val) async {
    autoLockOnExit = val;
    final prefs = await SharedPreferences.getInstance();
    await prefs.setBool('vanta.autoLock', val);
    notifyListeners();
  }
}

// ==================== 色彩令牌（委托 design/vanta_tokens.dart）====================

/// 兼容层：旧代码大量使用 `p.bg` / `p.textPrimary` 等命名，这里全部委托给
/// `VantaTokens`，避免一次性改动 2000 行；新代码请直接用 `VantaTokens` /
/// `VantaType` / `VantaRadius` / `VantaSpace`。
class VantaPalette {
  final bool isDark;
  const VantaPalette(this.isDark);

  VantaTokens get t => VantaTokens.of(isDark);

  // —— 新语义名 ——
  Color get label => t.label;
  Color get label2 => t.label2;
  Color get label3 => t.label3;
  Color get fill1 => t.fill1;
  Color get fill2 => t.fill2;
  Color get fill3 => t.fill3;
  Color get separator => t.separator;
  Color get separatorStrong => t.separatorStrong;
  Color get accentFill => t.accentFill;
  Color get accentText => t.accentText;
  Color get ok => t.ok;
  Color get warn => t.warn;
  Color get dangerSoft => t.dangerSoft;
  Color get okSoft => t.okSoft;
  Color get warnSoft => t.warnSoft;
  Color get switchOff => t.switchOff;

  // —— 旧语义名（保留，逐步废弃）——
  Color get bg => t.bg;
  Color get card => t.card;
  Color get cardElevated => t.fill1;
  Color get border => t.separator;
  Color get textPrimary => t.label;
  Color get textSecondary => t.label2;
  Color get textMuted => t.label3;
  Color get accent => t.accent;
  Color get accentSoft => t.accentSoft;
  Color get success => t.ok;
  Color get danger => t.danger;
}


// ==================== 应用入口 ====================

class VantaApp extends StatefulWidget {
  const VantaApp({super.key});

  @override
  State<VantaApp> createState() => _VantaAppState();
}

class _VantaAppState extends State<VantaApp> {
  final VantaThemeController _themeCtrl = VantaThemeController();
  final VantaController _ctrl = VantaController();

  @override
  void initState() {
    super.initState();
    _themeCtrl.load();
    _ctrl.init();
  }

  @override
  Widget build(BuildContext context) {
    return AnimatedBuilder(
      animation: Listenable.merge([_themeCtrl, _ctrl]),
      builder: (context, _) {
        final p = VantaPalette(_themeCtrl.isDark);
        return AnnotatedRegion<SystemUiOverlayStyle>(
          value: _themeCtrl.isDark
              ? SystemUiOverlayStyle.light.copyWith(
                  statusBarColor: Colors.transparent,
                  systemNavigationBarColor: Colors.transparent,
                )
              : SystemUiOverlayStyle.dark.copyWith(
                  statusBarColor: Colors.transparent,
                  systemNavigationBarColor: Colors.transparent,
                ),
          child: MaterialApp(
            title: 'VANTA Remote',
            debugShowCheckedModeBanner: false,
            theme: ThemeData(
              brightness: _themeCtrl.isDark ? Brightness.dark : Brightness.light,
              scaffoldBackgroundColor: p.bg,
              colorScheme: ColorScheme.fromSeed(
                seedColor: p.accent,
                brightness: _themeCtrl.isDark ? Brightness.dark : Brightness.light,
              ),
              useMaterial3: true,
            ),
            home: VantaShell(themeCtrl: _themeCtrl, ctrl: _ctrl),
          ),
        );
      },
    );
  }
}

// ==================== 主导航外壳 ====================

class VantaShell extends StatefulWidget {
  final VantaThemeController themeCtrl;
  final VantaController ctrl;

  const VantaShell({
    super.key,
    required this.themeCtrl,
    required this.ctrl,
  });

  @override
  State<VantaShell> createState() => _VantaShellState();
}

class _VantaShellState extends State<VantaShell> with WidgetsBindingObserver {
  // 0 = 控制、1 = 设备、2 = 我的（沿用 2.4.14 的 dock 顺序与默认页）
  int _tabIndex = 0;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) {
      widget.ctrl.syncNativeState();
    }
  }

  /// 账号页（2.4.3 起是 Flutter 页面，不再是那个灰扑扑的原生 Activity）
  Future<void> _openAccount() async {
    HapticFeedback.selectionClick();
    await Navigator.of(context).push(
      vantaSlideRoute<void>(
        (_) => AccountScreen(
          themeCtrl: widget.themeCtrl,
          ctrl: widget.ctrl,
          onToast: _showToast,
        ),
      ),
    );
    // 回来后同步一次：可能刚登录、退出、或者开关过被控服务
    await widget.ctrl.syncNativeState();
  }

  /// 被控端页（2.4.4 起也是 Flutter 页面）
  Future<void> _openHost() async {
    HapticFeedback.selectionClick();
    await Navigator.of(context).push(
      vantaSlideRoute<void>(
        (_) => HostScreen(
          themeCtrl: widget.themeCtrl,
          ctrl: widget.ctrl,
          onToast: _showToast,
        ),
      ),
    );
    // 回来后同步：可能刚启动/停止过被控服务
    await widget.ctrl.syncNativeState();
  }

  Future<void> _openSettings() async {
    HapticFeedback.selectionClick();
    await Navigator.of(context).push(
      vantaSlideRoute<void>(
        (_) => _SettingsScreen(
          themeCtrl: widget.themeCtrl,
          ctrl: widget.ctrl,
          onToast: _showToast,
          onOpenHost: _openHost,
        ),
      ),
    );
  }

  Future<void> _showMenu() async {
    HapticFeedback.selectionClick();
    await showCupertinoModalPopup<void>(
      context: context,
      builder: (ctx) => Padding(
        padding: EdgeInsets.symmetric(
          horizontal: VantaAdaptive.sheetSideInset(ctx, maxWidth: 460),
        ),
        child: CupertinoActionSheet(
        actions: [
          CupertinoActionSheetAction(
            onPressed: () {
              Navigator.of(ctx).pop();
              _openHost();
            },
            child: const Text('被控端'),
          ),
          CupertinoActionSheetAction(
            onPressed: () {
              Navigator.of(ctx).pop();
              _openSettings();
            },
            child: const Text('设置'),
          ),
          CupertinoActionSheetAction(
            onPressed: () {
              Navigator.of(ctx).pop();
              widget.themeCtrl.toggle();
            },
            child: Text(widget.themeCtrl.isDark ? '切换到浅色外观' : '切换到深色外观'),
          ),
          CupertinoActionSheetAction(
            onPressed: () {
              Navigator.of(ctx).pop();
              _openAccount();
            },
            child: const Text('账号与设备管理'),
          ),
        ],
        cancelButton: CupertinoActionSheetAction(
          isDefaultAction: true,
          onPressed: () => Navigator.of(ctx).pop(),
          child: const Text('取消'),
        ),
        ),
      ),
    );
  }

  Future<void> _openSearch() async {
    HapticFeedback.selectionClick();
    await showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      backgroundColor: Colors.transparent,
      builder: (ctx) => Padding(
        padding: EdgeInsets.symmetric(
          horizontal: VantaAdaptive.sheetSideInset(ctx, maxWidth: 520),
        ),
        child: _DeviceSearchSheet(ctrl: widget.ctrl),
      ),
    );
  }

  void _showToast(String msg) {
    if (!mounted) return;
    ScaffoldMessenger.of(context).clearSnackBars();
    final toastSide = 20.0 +
        VantaAdaptive.sheetSideInset(context, maxWidth: 720);
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(msg, style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w500)),
        behavior: SnackBarBehavior.floating,
        duration: const Duration(seconds: 2),
        margin: EdgeInsets.fromLTRB(toastSide, 0, toastSide, 88),
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(14)),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final p = VantaPalette(widget.themeCtrl.isDark);

    // 有页面压上来时（例如设置页），整个 Shell 往左退一点、缩小并压暗，
    // 配合新页面自带的自右滑入，形成有纵深的 push 过场。
    return RouteParallax(
      child: Scaffold(
        backgroundColor: p.bg,
        body: Stack(
          fit: StackFit.expand,
          children: [
            // 顶部毛玻璃 AppBar（设计稿：菜单 / 品牌 / 搜索 / 头像）
            Positioned(
              left: 0,
              right: 0,
              top: 0,
              child: _VantaAppBar(
                palette: p,
                ctrl: widget.ctrl,
                onMenu: _showMenu,
                onSearch: _openSearch,
                onAccount: _openAccount,
              ),
            ),
            TabCrossFade(
              index: _tabIndex,
              children: [
                _DashboardTab(
                  palette: p,
                  themeCtrl: widget.themeCtrl,
                  ctrl: widget.ctrl,
                  onToast: _showToast,
                  onSwitchTab: (idx) => setState(() => _tabIndex = idx),
                ),
                _DevicesTab(
                  palette: p,
                  ctrl: widget.ctrl,
                  onToast: _showToast,
                  onOpenAccount: _openAccount,
                  onStartConnect: () => setState(() => _tabIndex = 0),
                ),
                _ProfileTab(
                  palette: p,
                  themeCtrl: widget.themeCtrl,
                  ctrl: widget.ctrl,
                  onToast: _showToast,
                  onOpenAccount: _openAccount,
                  onOpenSettings: _openSettings,
                ),
              ],
            ),

            // 底部液态玻璃导航（保留 glass/liquid_dock.dart 的 2.4.14 版本；
            // 平板 / 横屏只收窄并居中，栏体样式不变）
            Positioned(
              left: 0,
              right: 0,
              bottom: 0,
              child: Center(
                child: ConstrainedBox(
                  constraints: BoxConstraints(
                    maxWidth: VantaAdaptive.isCompact(context)
                        ? double.infinity
                        : VantaAdaptive.dockMaxWidth,
                  ),
                  child: VantaLiquidDock(
                index: _tabIndex,
                onChanged: (i) {
                  HapticFeedback.selectionClick();
                  setState(() => _tabIndex = i);
                },
                isDark: widget.themeCtrl.isDark,
                items: [
                  const VantaDockItem(
                    icon: CupertinoIcons.square_grid_2x2,
                    activeIcon: CupertinoIcons.square_grid_2x2_fill,
                    label: '控制',
                  ),
                  VantaDockItem(
                    icon: CupertinoIcons.desktopcomputer,
                    label: '设备',
                    badge: widget.ctrl.devices.where((d) => d.online).length,
                  ),
                  VantaDockItem(
                    icon: CupertinoIcons.person_crop_circle,
                    activeIcon: CupertinoIcons.person_crop_circle_fill,
                    label: '我的',
                    badge: widget.ctrl.loggedIn ? null : 1,
                  ),
                ],
                  ),
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }

}

/// 顶部毛玻璃 AppBar：菜单 / 品牌 / 搜索 / 头像（设计稿 android.html）。
class _VantaAppBar extends StatelessWidget {
  final VantaPalette palette;
  final VantaController ctrl;
  final VoidCallback onMenu;
  final VoidCallback onSearch;
  final VoidCallback onAccount;

  const _VantaAppBar({
    required this.palette,
    required this.ctrl,
    required this.onMenu,
    required this.onSearch,
    required this.onAccount,
  });

  @override
  Widget build(BuildContext context) {
    final t = palette.t;
    final top = MediaQuery.of(context).padding.top;
    final initial = ctrl.loggedIn && ctrl.username.isNotEmpty
        ? ctrl.username.substring(0, 1).toUpperCase()
        : 'V';

    Widget roundBtn(IconData icon, VoidCallback onTap, String label) => Semantics(
          button: true,
          label: label,
          child: GestureDetector(
            behavior: HitTestBehavior.opaque,
            onTap: () {
              HapticFeedback.selectionClick();
              onTap();
            },
            child: SizedBox(
              width: 38,
              height: 38,
              child: Icon(icon, size: 20, color: t.label),
            ),
          ),
        );

    return Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        ClipRect(
          child: BackdropFilter(
            filter: ui.ImageFilter.blur(sigmaX: 26, sigmaY: 26),
            child: Container(
              height: top + VantaControl.appBar,
              padding: EdgeInsets.only(top: top, left: 6, right: 8),
              decoration: BoxDecoration(
                color: t.matBar,
                border: Border(
                  bottom: BorderSide(color: t.hairline, width: 0.5),
                ),
              ),
              // 平板 / 宽屏：把栏内元素夹在内容列里，避免菜单与头像被甩到屏幕两端。
              child: Center(
                child: ConstrainedBox(
                  constraints: const BoxConstraints(
                    maxWidth: VantaAdaptive.wideMaxWidth,
                  ),
                  child: Row(
                    children: [
                  roundBtn(CupertinoIcons.line_horizontal_3, onMenu, '菜单'),
                  const SizedBox(width: 2),
                  Container(
                    width: 21,
                    height: 21,
                    decoration: BoxDecoration(
                      borderRadius: BorderRadius.circular(VantaRadius.xs),
                      gradient: const LinearGradient(
                        begin: Alignment.topLeft,
                        end: Alignment.bottomRight,
                        colors: [
                          VantaBrand.markTop,
                          VantaBrand.markMid,
                          VantaBrand.markBottom,
                        ],
                        stops: [0, 0.58, 1],
                      ),
                    ),
                    child: CustomPaint(painter: _MarkPainter()),
                  ),
                  const SizedBox(width: 7),
                  Text('VANTA', style: VantaType.wordmark.copyWith(color: t.label)),
                  const Spacer(),
                  roundBtn(CupertinoIcons.search, onSearch, '搜索设备'),
                  const SizedBox(width: 2),
                  Semantics(
                    button: true,
                    label: '账号',
                    child: GestureDetector(
                      behavior: HitTestBehavior.opaque,
                      onTap: () {
                        HapticFeedback.selectionClick();
                        onAccount();
                      },
                      child: Container(
                        width: 28,
                        height: 28,
                        alignment: Alignment.center,
                        decoration: const BoxDecoration(
                          shape: BoxShape.circle,
                          gradient: LinearGradient(
                            begin: Alignment.topLeft,
                            end: Alignment.bottomRight,
                            colors: [
                              VantaBrand.avatarTop,
                              VantaBrand.avatarMid,
                              VantaBrand.avatarBottom,
                            ],
                            stops: [0, 0.52, 1],
                          ),
                        ),
                        child: Text(
                          initial,
                          style: const TextStyle(
                            color: VantaPreview.white,
                            fontSize: 11,
                            fontWeight: FontWeight.w600,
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
          ),
        ),
        // AppBar 下方的 12dp 淡出，内容从下面滑过时不会硬切
        IgnorePointer(
          child: Container(
            height: 12,
            decoration: BoxDecoration(
              gradient: LinearGradient(
                begin: Alignment.topCenter,
                end: Alignment.bottomCenter,
                colors: [t.bg.withOpacity(0.92), t.bg.withOpacity(0)],
              ),
            ),
          ),
        ),
      ],
    );
  }
}

/// 品牌标里的「V」字形（设计稿的 stroke path）。
class _MarkPainter extends CustomPainter {
  @override
  void paint(Canvas canvas, Size size) {
    final paint = Paint()
      ..color = VantaPreview.white
      ..style = PaintingStyle.stroke
      ..strokeWidth = 2.4
      ..strokeCap = StrokeCap.round
      ..strokeJoin = StrokeJoin.round;
    final path = Path()
      ..moveTo(size.width * 0.25, size.height * 0.27)
      ..lineTo(size.width * 0.5, size.height * 0.75)
      ..lineTo(size.width * 0.75, size.height * 0.27);
    canvas.drawPath(path, paint);
  }

  @override
  bool shouldRepaint(covariant CustomPainter oldDelegate) => false;
}

/// 顶部搜索按钮打开的设备搜索面板。
class _DeviceSearchSheet extends StatefulWidget {
  final VantaController ctrl;
  const _DeviceSearchSheet({required this.ctrl});

  @override
  State<_DeviceSearchSheet> createState() => _DeviceSearchSheetState();
}

class _DeviceSearchSheetState extends State<_DeviceSearchSheet> {
  final TextEditingController _query = TextEditingController();

  @override
  void dispose() {
    _query.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final t = VantaTokens.of(Theme.of(context).brightness == Brightness.dark);
    final q = _query.text.trim().toLowerCase();
    final results = widget.ctrl.devices
        .where((d) =>
            q.isEmpty ||
            d.name.toLowerCase().contains(q) ||
            d.id.toLowerCase().contains(q))
        .toList();
    final bottom = MediaQuery.of(context).viewInsets.bottom;

    return Padding(
      padding: EdgeInsets.only(bottom: bottom),
      child: Container(
        constraints: BoxConstraints(
          maxHeight: MediaQuery.sizeOf(context).height * 0.72,
        ),
        decoration: BoxDecoration(
          color: t.matPopover,
          borderRadius: const BorderRadius.vertical(
            top: Radius.circular(VantaRadius.xl),
          ),
          border: Border.all(color: t.hairline, width: 0.5),
        ),
        child: SafeArea(
          top: false,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              const SizedBox(height: 10),
              Container(
                width: 36,
                height: 4,
                decoration: BoxDecoration(
                  color: t.label3.withOpacity(0.4),
                  borderRadius: BorderRadius.circular(VantaRadius.pill),
                ),
              ),
              Padding(
                padding: const EdgeInsets.fromLTRB(16, 14, 16, 8),
                child: CupertinoSearchTextField(
                  controller: _query,
                  onChanged: (_) => setState(() {}),
                  placeholder: '搜索设备名 / 识别码',
                  style: TextStyle(color: t.label, fontSize: 15),
                  borderRadius: BorderRadius.circular(VantaRadius.sm),
                  backgroundColor: t.fill1,
                  prefixIcon: Icon(CupertinoIcons.search, size: 18, color: t.label3),
                ),
              ),
              if (widget.ctrl.devices.isEmpty)
                Padding(
                  padding: const EdgeInsets.fromLTRB(16, 18, 16, 24),
                  child: Text(
                    '账号下暂无设备',
                    style: VantaType.footnoteText.copyWith(color: t.label3),
                  ),
                )
              else
                Flexible(
                  child: ListView.separated(
                    shrinkWrap: true,
                    padding: const EdgeInsets.fromLTRB(12, 4, 12, 16),
                    itemCount: results.length,
                    separatorBuilder: (_, __) => SizedBox(
                      height: 1,
                      child: ColoredBox(color: t.separator),
                    ),
                    itemBuilder: (_, i) {
                      final d = results[i];
                      return GestureDetector(
                        behavior: HitTestBehavior.opaque,
                        onTap: d.online
                            ? () {
                                Navigator.of(context).pop();
                                widget.ctrl.connectToTarget(
                                  deviceId: d.id,
                                  deviceName: d.name,
                                  pin: d.verifyCode,
                                );
                              }
                            : null,
                        child: Padding(
                          padding: const EdgeInsets.symmetric(
                              horizontal: 12, vertical: 12),
                          child: Row(
                            children: [
                              Icon(
                                d.os.toLowerCase().contains('android')
                                    ? CupertinoIcons.device_phone_portrait
                                    : CupertinoIcons.desktopcomputer,
                                size: 18,
                                color: d.online ? t.accentText : t.label3,
                              ),
                              const SizedBox(width: 10),
                              Expanded(
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Text(d.name,
                                        maxLines: 1,
                                        overflow: TextOverflow.ellipsis,
                                        style: VantaType.footnoteText.copyWith(
                                            fontWeight: FontWeight.w600,
                                            color: t.label)),
                                    Text(
                                      d.online
                                          ? '${d.os} · ${d.pingMs} ms'
                                          : '${d.os} · 离线',
                                      maxLines: 1,
                                      overflow: TextOverflow.ellipsis,
                                      style: VantaType.caption
                                          .copyWith(color: t.label2),
                                    ),
                                  ],
                                ),
                              ),
                              if (!d.online)
                                Text('离线',
                                    style: VantaType.caption
                                        .copyWith(color: t.label3)),
                            ],
                          ),
                        ),
                      );
                    },
                  ),
                ),
            ],
          ),
        ),
      ),
    );
  }
}

// ==================== TAB 1: 控制中心 ====================

class _DashboardTab extends StatefulWidget {
  final VantaPalette palette;
  final VantaThemeController themeCtrl;
  final VantaController ctrl;
  final ValueChanged<String> onToast;
  final ValueChanged<int> onSwitchTab;

  const _DashboardTab({
    required this.palette,
    required this.themeCtrl,
    required this.ctrl,
    required this.onToast,
    required this.onSwitchTab,
  });

  @override
  State<_DashboardTab> createState() => _DashboardTabState();
}

class _DashboardTabState extends State<_DashboardTab> {
  @override
  Widget build(BuildContext context) => VantaDashboardTab(
        isDark: widget.palette.isDark,
        ctrl: widget.ctrl,
        onToast: widget.onToast,
        onSwitchTab: widget.onSwitchTab,
      );
}
// ==================== TAB 2: 我的设备 ====================

class _DevicesTab extends StatefulWidget {
  final VantaPalette palette;
  final VantaController ctrl;
  final ValueChanged<String> onToast;
  final VoidCallback onOpenAccount;
  final VoidCallback onStartConnect;

  const _DevicesTab({
    required this.palette,
    required this.ctrl,
    required this.onToast,
    required this.onOpenAccount,
    required this.onStartConnect,
  });

  @override
  State<_DevicesTab> createState() => _DevicesTabState();
}

class _DevicesTabState extends State<_DevicesTab> {
  // 0 = 全部、1 = 在线、2 = 离线
  int _filter = 0;

  void _connect(RemoteDevice d, {bool readOnly = false}) {
    if (!d.online) {
      widget.onToast('设备离线，暂时无法连接');
      return;
    }
    HapticFeedback.mediumImpact();
    widget.ctrl.connectToTarget(
      deviceId: d.id,
      deviceName: readOnly ? '${d.name} (仅观看)' : d.name,
      pin: d.verifyCode,
      readOnly: readOnly,
    );
  }

  Future<void> _deviceActions(RemoteDevice d) async {
    HapticFeedback.selectionClick();
    await showCupertinoModalPopup<void>(
      context: context,
      builder: (ctx) => Padding(
        padding: EdgeInsets.symmetric(
          horizontal: VantaAdaptive.sheetSideInset(ctx, maxWidth: 460),
        ),
        child: CupertinoActionSheet(
        title: Text(d.name),
        actions: [
          if (d.online)
            CupertinoActionSheetAction(
              onPressed: () {
                Navigator.of(ctx).pop();
                _connect(d);
              },
              child: const Text('远程控制'),
            ),
          if (d.online)
            CupertinoActionSheetAction(
              onPressed: () {
                Navigator.of(ctx).pop();
                _connect(d, readOnly: true);
              },
              child: const Text('仅观看'),
            ),
          CupertinoActionSheetAction(
            onPressed: () {
              Navigator.of(ctx).pop();
              Clipboard.setData(ClipboardData(text: d.id));
              widget.onToast('已复制识别码');
            },
            child: const Text('复制识别码'),
          ),
        ],
        cancelButton: CupertinoActionSheetAction(
          isDefaultAction: true,
          onPressed: () => Navigator.of(ctx).pop(),
          child: const Text('取消'),
        ),
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final p = widget.palette;
    final t = p.t;
    final ctrl = widget.ctrl;
    final devices = ctrl.devices;
    final online = devices.where((d) => d.online).length;
    final offline = devices.length - online;

    final filtered = _filter == 1
        ? devices.where((d) => d.online).toList()
        : _filter == 2
            ? devices.where((d) => !d.online).toList()
            : devices;

    // 当前会话 / 最近连接 / 首台在线设备 → Hero 卡
    RemoteDevice? hero;
    RecentRecord? heroRecent;
    if (ctrl.recents.isNotEmpty) {
      final rec = ctrl.recents.first;
      for (final d in devices) {
        if (d.id == rec.id) {
          hero = d;
          break;
        }
      }
      if (hero == null) {
        hero = RemoteDevice(
          id: rec.id,
          name: rec.name,
          os: '',
          online: false,
          pingMs: 0,
        );
        heroRecent = rec;
      }
    }
    if (hero == null && devices.isNotEmpty) {
      RemoteDevice first = devices.first;
      for (final d in devices) {
        if (d.online) {
          first = d;
          break;
        }
      }
      hero = first;
    }
    final others =
        filtered.where((d) => d.id != hero?.id).toList(growable: false);

    final top = MediaQuery.of(context).padding.top +
        VantaControl.appBar +
        VantaSpace.s3;
    final bottomInset = MediaQuery.of(context).viewPadding.bottom;
    final twoPane = VantaAdaptive.isWide(context);

    final Widget? heroCard = hero == null
        ? null
        : _DeviceHeroCard(
            tokens: t,
            device: hero,
            recent: heroRecent,
            onConnect: () => _connect(hero!),
            onLongPress: () => _deviceActions(hero!),
          );

    final Widget? othersContent = others.isEmpty
        ? null
        : Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Row(
                crossAxisAlignment: CrossAxisAlignment.baseline,
                textBaseline: TextBaseline.alphabetic,
                children: [
                  Text('其他设备',
                      style: VantaType.sectionHeading.copyWith(color: t.label)),
                  const SizedBox(width: 6),
                  Text('${others.length} 台',
                      style: VantaType.caption.copyWith(color: t.label3)),
                  const Spacer(),
                  GestureDetector(
                    behavior: HitTestBehavior.opaque,
                    onTap: () {
                      HapticFeedback.selectionClick();
                      widget.onOpenAccount();
                    },
                    child: Padding(
                      padding: const EdgeInsets.symmetric(vertical: 4),
                      child: Text('管理',
                          style: VantaType.link.copyWith(color: t.accentText)),
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 7),
              for (final dev in others)
                Padding(
                  padding: const EdgeInsets.only(bottom: 9),
                  child: _DeviceCard(
                    tokens: t,
                    device: dev,
                    onTap: () => _connect(dev),
                    onLongPress: () => _deviceActions(dev),
                  ),
                ),
            ],
          );

    return Stack(
      children: [
        RefreshIndicator(
          onRefresh: ctrl.syncNativeState,
          color: t.accent,
          backgroundColor: t.card,
          child: ListView(
            padding: VantaAdaptive.pageInsets(
              context,
              top: top,
              bottom: 120,
              phoneGutter: VantaSpace.gutter,
              twoPane: twoPane,
            ),
            children: [
              /* ---------------- 大标题 + 分段 ---------------- */
              Text('设备', style: VantaType.pageTitle.copyWith(color: t.label)),
              const SizedBox(height: 5),
              Text(
                '$online 台在线 · $offline 台离线',
                style: VantaType.caption.copyWith(color: t.label2),
              ),
              const SizedBox(height: 12),
              _DeviceFilterBar(
                tokens: t,
                index: _filter,
                all: devices.length,
                online: online,
                offline: offline,
                onChanged: (i) {
                  HapticFeedback.selectionClick();
                  setState(() => _filter = i);
                },
              ),
              if (!ctrl.loggedIn) ...[
                const SizedBox(height: 14),
                _EmptyStateCard(
                  palette: p,
                  icon: CupertinoIcons.person_crop_circle_badge_exclam,
                  title: '尚未登录 VANTA 账号',
                  subtitle:
                      '登录后可自动云同步名下所有 Windows、macOS 与 Android 设备并免密直连',
                  actionLabel: '立即登录 / 注册',
                  onAction: widget.onOpenAccount,
                ),
              ] else if (devices.isEmpty && ctrl.recents.isEmpty) ...[
                const SizedBox(height: 14),
                _EmptyStateCard(
                  palette: p,
                  icon: CupertinoIcons.desktopcomputer,
                  title: '账号下暂无绑定设备',
                  subtitle: '在任意电脑或手机端登录同一账号并开启「允许控制本机」即可自动出现',
                  actionLabel: '刷新列表',
                  onAction: ctrl.syncNativeState,
                ),
              ] else ...[
                if (twoPane && heroCard != null && othersContent != null)
                  Padding(
                    padding: const EdgeInsets.only(top: 14),
                    child: Row(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Expanded(flex: 5, child: heroCard),
                        const SizedBox(width: 18),
                        Expanded(flex: 4, child: othersContent),
                      ],
                    ),
                  )
                else ...[
                  if (heroCard != null) ...[
                    const SizedBox(height: 14),
                    heroCard,
                  ],
                  if (othersContent != null) ...[
                    const SizedBox(height: 14),
                    othersContent,
                  ],
                ],
              ],
            ],
          ),
        ),
        // 右下角悬浮「+」：跳到控制页发起连接（贴着内容列右缘）
        Positioned(
          right: 18 + VantaAdaptive.contentSide(context, twoPane: true),
          bottom: bottomInset +
              GlassMetrics.barHeight +
              GlassMetrics.bottomGap +
              12,
          child: _FabButton(
            isDark: p.isDark,
            onTap: () {
              HapticFeedback.mediumImpact();
              widget.onStartConnect();
            },
          ),
        ),
      ],
    );
  }
}

/// 分段筛选：全部 / 在线 / 离线（设计稿 34dp 高，圆角 10）。
class _DeviceFilterBar extends StatelessWidget {
  const _DeviceFilterBar({
    required this.tokens,
    required this.index,
    required this.all,
    required this.online,
    required this.offline,
    required this.onChanged,
  });

  final VantaTokens tokens;
  final int index;
  final int all;
  final int online;
  final int offline;
  final ValueChanged<int> onChanged;

  @override
  Widget build(BuildContext context) {
    final t = tokens;
    final labels = ['全部', '在线', '离线'];
    final counts = [all, online, offline];
    return Container(
      height: 34,
      padding: const EdgeInsets.all(3),
      decoration: BoxDecoration(
        color: t.fill1,
        borderRadius: BorderRadius.circular(VantaRadius.sm),
      ),
      child: Row(
        children: [
          for (var i = 0; i < 3; i++)
            Expanded(
              child: GestureDetector(
                behavior: HitTestBehavior.opaque,
                onTap: () => onChanged(i),
                child: AnimatedContainer(
                  duration: VantaMotion.base,
                  curve: VantaMotion.standard,
                  alignment: Alignment.center,
                  decoration: BoxDecoration(
                    color: index == i
                        ? (t.isDark ? t.fill3 : t.card)
                        : t.bg.withOpacity(0),
                    borderRadius: BorderRadius.circular(VantaRadius.xs + 2),
                    boxShadow: index == i
                        ? [
                            BoxShadow(
                              color: t.shadowCard,
                              blurRadius: 4,
                              offset: const Offset(0, 1),
                            ),
                          ]
                        : null,
                  ),
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Text(
                        labels[i],
                        style: VantaType.caption.copyWith(
                          fontWeight:
                              index == i ? FontWeight.w600 : FontWeight.w500,
                          color: index == i ? t.label : t.label2,
                        ),
                      ),
                      const SizedBox(width: 5),
                      Text(
                        '${counts[i]}',
                        style: TextStyle(
                          fontSize: VantaType.caption2,
                          fontWeight: FontWeight.w600,
                          color: index == i ? t.label2 : t.label3,
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ),
        ],
      ),
    );
  }
}

/// 当前会话 / 最近连接 Hero 卡（设计稿 android.html）。
class _DeviceHeroCard extends StatelessWidget {
  const _DeviceHeroCard({
    required this.tokens,
    required this.device,
    required this.recent,
    required this.onConnect,
    required this.onLongPress,
  });

  final VantaTokens tokens;
  final RemoteDevice device;
  final RecentRecord? recent;
  final VoidCallback onConnect;
  final VoidCallback onLongPress;

  @override
  Widget build(BuildContext context) {
    final t = tokens;
    final isPhone = device.os.toLowerCase().contains('android') ||
        device.os.toLowerCase().contains('ios');
    final icon =
        isPhone ? CupertinoIcons.device_phone_portrait : CupertinoIcons.desktopcomputer;

    final String chipText;
    final Color chipBg;
    final Color chipFg;
    final Color chipDot;
    if (device.online) {
      chipText = '已连接';
      chipBg = t.okSoft;
      chipFg = t.ok;
      chipDot = t.ok;
    } else if (recent != null) {
      chipText = '最近';
      chipBg = t.accentSoft;
      chipFg = t.accentText;
      chipDot = t.accent;
    } else {
      chipText = '离线';
      chipBg = t.fill2;
      chipFg = t.label2;
      chipDot = t.label3;
    }

    final sub = device.os.isEmpty
        ? '识别码 ${device.id}'
        : '${device.os} · 局域网';
    final state = device.online
        ? '在线 · ${device.pingMs} ms'
        : (recent != null ? '最近 · ${recent!.timeLabel}' : '离线');
    final action = recent != null
        ? '继续控制'
        : (device.online ? '远程控制' : '重试');

    return GestureDetector(
      onLongPress: onLongPress,
      child: Container(
        padding: const EdgeInsets.all(14),
        decoration: BoxDecoration(
          color: t.card,
          borderRadius: BorderRadius.circular(VantaRadius.xl),
          border: Border.all(color: t.cardRing, width: 0.5),
          boxShadow: [
            BoxShadow(
              color: t.shadowCard,
              blurRadius: 24,
              offset: const Offset(0, 10),
            ),
          ],
        ),
        child: Column(
          children: [
            Row(
              children: [
                Container(
                  width: 40,
                  height: 40,
                  decoration: BoxDecoration(
                    color: t.accentSoft,
                    borderRadius: BorderRadius.circular(VantaRadius.sm),
                  ),
                  child: Icon(icon, size: 20, color: t.accentText),
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        device.name,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: VantaType.heroTitle.copyWith(color: t.label),
                      ),
                      const SizedBox(height: 3),
                      Text(
                        sub,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: VantaType.tiny.copyWith(color: t.label2),
                      ),
                    ],
                  ),
                ),
                const SizedBox(width: 8),
                Container(
                  height: 24,
                  padding: const EdgeInsets.symmetric(horizontal: 9),
                  decoration: BoxDecoration(
                    color: chipBg,
                    borderRadius: BorderRadius.circular(VantaRadius.pill),
                  ),
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Container(
                        width: 5,
                        height: 5,
                        decoration: BoxDecoration(
                          color: chipDot,
                          shape: BoxShape.circle,
                        ),
                      ),
                      const SizedBox(width: 5),
                      Text(
                        chipText,
                        style: VantaType.chip.copyWith(color: chipFg),
                      ),
                    ],
                  ),
                ),
              ],
            ),
            const SizedBox(height: 11),
            _RemotePreview(label: '${device.name} · 1440p'),
            const SizedBox(height: 10),
            Row(
              children: [
                Container(
                  width: 5,
                  height: 5,
                  decoration: BoxDecoration(
                    color: device.online ? t.ok : t.label3,
                    shape: BoxShape.circle,
                  ),
                ),
                const SizedBox(width: 6),
                Expanded(
                  child: Text(
                    state,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: VantaType.heroFoot.copyWith(color: t.label2),
                  ),
                ),
                GestureDetector(
                  behavior: HitTestBehavior.opaque,
                  onTap: onConnect,
                  child: Container(
                    height: 32,
                    padding: const EdgeInsets.only(left: 12, right: 8),
                    decoration: BoxDecoration(
                      color: t.accentFill,
                      borderRadius: BorderRadius.circular(VantaRadius.pill),
                    ),
                    child: Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Text(
                          action,
                          style: VantaType.heroFoot.copyWith(
                            color: t.onAccent,
                            fontWeight: FontWeight.w600,
                          ),
                        ),
                        const SizedBox(width: 2),
                        Icon(CupertinoIcons.chevron_right,
                            size: 12, color: t.onAccent),
                      ],
                    ),
                  ),
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}

/// 设备列表卡片：高 70、圆角 18（设计稿 android.html 的 .dcard）。
class _DeviceCard extends StatelessWidget {
  const _DeviceCard({
    required this.tokens,
    required this.device,
    required this.onTap,
    required this.onLongPress,
  });

  final VantaTokens tokens;
  final RemoteDevice device;
  final VoidCallback onTap;
  final VoidCallback onLongPress;

  @override
  Widget build(BuildContext context) {
    final t = tokens;
    final os = device.os.toLowerCase();
    final isPhone = os.contains('android') || os.contains('ios');
    final icon =
        isPhone ? CupertinoIcons.device_phone_portrait : CupertinoIcons.desktopcomputer;

    Color tileBg;
    Color tileFg;
    if (!device.online) {
      tileBg = t.fill2;
      tileFg = t.label2;
    } else if (isPhone) {
      tileBg = t.okSoft;
      tileFg = t.ok;
    } else {
      tileBg = t.accentSoft;
      tileFg = t.accentText;
    }

    final sub = device.os.isEmpty ? device.id : '${device.os} · ${device.id}';

    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTap: onTap,
      onLongPress: onLongPress,
      child: Container(
        height: 70,
        padding: const EdgeInsets.symmetric(horizontal: 12),
        decoration: BoxDecoration(
          color: t.card,
          borderRadius: BorderRadius.circular(VantaRadius.card),
          border: Border.all(color: t.cardRing, width: 0.5),
          boxShadow: [
            BoxShadow(
              color: t.shadowCard,
              blurRadius: 20,
              offset: const Offset(0, 8),
            ),
          ],
        ),
        child: Row(
          children: [
            Container(
              width: 40,
              height: 40,
              decoration: BoxDecoration(
                color: tileBg,
                borderRadius: BorderRadius.circular(VantaRadius.sm),
              ),
              child: Icon(icon, size: 20, color: tileFg),
            ),
            const SizedBox(width: 11),
            Expanded(
              child: Column(
                mainAxisAlignment: MainAxisAlignment.center,
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    device.name,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: VantaType.deviceName.copyWith(color: t.label),
                  ),
                  const SizedBox(height: 3),
                  Text(
                    sub,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: VantaType.tiny.copyWith(color: t.label2),
                  ),
                ],
              ),
            ),
            const SizedBox(width: 8),
            Column(
              mainAxisAlignment: MainAxisAlignment.center,
              crossAxisAlignment: CrossAxisAlignment.end,
              children: [
                Row(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Container(
                      width: 5,
                      height: 5,
                      decoration: BoxDecoration(
                        color: device.online ? t.ok : t.label3,
                        shape: BoxShape.circle,
                      ),
                    ),
                    const SizedBox(width: 5),
                    Text(
                      device.online ? '在线' : '离线',
                      style: VantaType.chip.copyWith(
                        fontWeight: FontWeight.w500,
                        color: t.label2,
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 3),
                Text(
                  device.online ? '${device.pingMs} ms' : '—',
                  style: VantaType.tiny.copyWith(color: t.label3),
                ),
              ],
            ),
            const SizedBox(width: 2),
            Icon(CupertinoIcons.chevron_right, size: 12, color: t.label3),
          ],
        ),
      ),
    );
  }
}

/// 远程桌面预览插画（设计稿 android.html 的 .preview，142dp 高）。
class _RemotePreview extends StatelessWidget {
  const _RemotePreview({required this.label});

  final String label;

  @override
  Widget build(BuildContext context) {
    return ClipRRect(
      borderRadius: BorderRadius.circular(VantaRadius.md),
      // 固定设计尺寸 326x142，按容器宽度等比缩放：手机上 1:1，平板上不横向拉伸。
      child: AspectRatio(
        aspectRatio: 326 / 142,
        child: FittedBox(
          fit: BoxFit.contain,
          clipBehavior: Clip.hardEdge,
          child: SizedBox(
            width: 326,
            height: 142,
            child: Container(
        decoration: const BoxDecoration(
          gradient: LinearGradient(
            begin: Alignment.topLeft,
            end: Alignment.bottomRight,
            colors: [
              VantaPreview.bgTop,
              VantaPreview.bgMid,
              VantaPreview.bgBottom,
            ],
            stops: [0, 0.42, 1],
          ),
        ),
        child: Stack(
          clipBehavior: Clip.hardEdge,
          children: [
            // 三处光斑：蓝（左上）、橙（右下）、紫（右上）
            const Positioned.fill(
              child: DecoratedBox(
                decoration: BoxDecoration(
                  gradient: RadialGradient(
                    center: Alignment(-0.64, -0.84),
                    radius: 1.1,
                    colors: [VantaPreview.glowBlue, VantaPreview.glowBlueEnd],
                  ),
                ),
              ),
            ),
            const Positioned.fill(
              child: DecoratedBox(
                decoration: BoxDecoration(
                  gradient: RadialGradient(
                    center: Alignment(0.76, 0.7),
                    radius: 0.95,
                    colors: [
                      VantaPreview.glowOrange,
                      VantaPreview.glowOrangeEnd,
                    ],
                  ),
                ),
              ),
            ),
            const Positioned.fill(
              child: DecoratedBox(
                decoration: BoxDecoration(
                  gradient: RadialGradient(
                    center: Alignment(0.5, -0.64),
                    radius: 0.8,
                    colors: [
                      VantaPreview.glowPurple,
                      VantaPreview.glowPurpleEnd,
                    ],
                  ),
                ),
              ),
            ),

            // 顶部菜单栏
            Positioned(
              top: 0,
              left: 0,
              right: 0,
              height: 16,
              child: Container(
                padding: const EdgeInsets.symmetric(horizontal: 8),
                decoration: const BoxDecoration(color: VantaPreview.menubarBg),
                child: Row(
                  children: [
                    Container(
                      width: 4,
                      height: 4,
                      decoration: const BoxDecoration(
                        color: VantaPreview.menubarStrong,
                        shape: BoxShape.circle,
                      ),
                    ),
                    const SizedBox(width: 5),
                    const Text(
                      '访达',
                      style: TextStyle(
                        fontSize: 6,
                        fontWeight: FontWeight.w600,
                        color: VantaPreview.menubarStrong,
                      ),
                    ),
                    const SizedBox(width: 5),
                    for (final m in ['文件', '编辑', '显示', '前往', '窗口'])
                      Padding(
                        padding: const EdgeInsets.only(right: 5),
                        child: Text(
                          m,
                          style: const TextStyle(
                            fontSize: 6,
                            color: VantaPreview.menubarText,
                          ),
                        ),
                      ),
                    const Spacer(),
                    const Icon(CupertinoIcons.wifi,
                        size: 7, color: VantaPreview.menubarText),
                    const SizedBox(width: 3),
                    const Text(
                      '9:41',
                      style: TextStyle(
                        fontSize: 5.5,
                        color: VantaPreview.menubarText,
                      ),
                    ),
                  ],
                ),
              ),
            ),

            // 居中访达窗口
            Align(
              alignment: Alignment.topCenter,
              child: Padding(
                padding: const EdgeInsets.only(top: 30),
                child: Container(
                  width: 198,
                  height: 104,
                  decoration: BoxDecoration(
                    color: VantaPreview.windowBg,
                    borderRadius: BorderRadius.circular(8),
                    boxShadow: [
                      BoxShadow(
                        color: VantaTokens.dark.shadowCard,
                        blurRadius: 20,
                        offset: const Offset(0, 10),
                      ),
                    ],
                  ),
                  clipBehavior: Clip.antiAlias,
                  child: Column(
                    children: [
                      // 标题条
                      Container(
                        height: 15,
                        padding: const EdgeInsets.symmetric(horizontal: 5),
                        decoration: const BoxDecoration(
                          color: VantaPreview.windowTitleBg,
                        ),
                        child: Stack(
                          alignment: Alignment.center,
                          children: [
                            Row(
                              children: [
                                _dot(VantaPreview.windowDot1),
                                const SizedBox(width: 3),
                                _dot(VantaPreview.windowDot2),
                                const SizedBox(width: 3),
                                _dot(VantaPreview.windowDot3),
                              ],
                            ),
                            const Text(
                              '项目文稿',
                              style: TextStyle(
                                fontSize: 6,
                                fontWeight: FontWeight.w600,
                                color: VantaPreview.windowTitleText,
                              ),
                            ),
                          ],
                        ),
                      ),
                      Expanded(
                        child: Row(
                          children: [
                            // 侧栏
                            Container(
                              width: 46,
                              padding: const EdgeInsets.fromLTRB(4, 5, 4, 5),
                              decoration: const BoxDecoration(
                                color: VantaPreview.windowSideBg,
                              ),
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  const Padding(
                                    padding: EdgeInsets.only(
                                        left: 2, bottom: 2),
                                    child: Text(
                                      '个人收藏',
                                      style: TextStyle(
                                        fontSize: 4.5,
                                        fontWeight: FontWeight.w600,
                                        color: VantaPreview.windowSideLabel,
                                      ),
                                    ),
                                  ),
                                  _sideItem('桌面', true),
                                  _sideItem('文稿', false),
                                  _sideItem('下载', false),
                                  _sideItem('应用程序', false),
                                  const SizedBox(height: 3),
                                  const Padding(
                                    padding: EdgeInsets.only(
                                        left: 2, bottom: 2),
                                    child: Text(
                                      '位置',
                                      style: TextStyle(
                                        fontSize: 4.5,
                                        fontWeight: FontWeight.w600,
                                        color: VantaPreview.windowSideLabel,
                                      ),
                                    ),
                                  ),
                                  _sideItem('iCloud 云盘', false),
                                ],
                              ),
                            ),
                            // 文件网格
                            Expanded(
                              child: Padding(
                                padding: const EdgeInsets.fromLTRB(6, 5, 6, 5),
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    const Text(
                                      '项目文稿',
                                      style: TextStyle(
                                        fontSize: 6,
                                        fontWeight: FontWeight.w600,
                                        color: VantaPreview.windowText,
                                      ),
                                    ),
                                    const SizedBox(height: 4),
                                    Expanded(
                                      child: GridView.count(
                                        crossAxisCount: 3,
                                        mainAxisSpacing: 4,
                                        crossAxisSpacing: 4,
                                        physics:
                                            const NeverScrollableScrollPhysics(),
                                        padding: EdgeInsets.zero,
                                        children: [
                                          _fileCard(VantaPreview.fileBlueA,
                                              VantaPreview.fileBlueB),
                                          _fileCard(VantaPreview.fileGreenA,
                                              VantaPreview.fileGreenB),
                                          _fileCard(VantaPreview.fileOrangeA,
                                              VantaPreview.fileOrangeB),
                                          _fileCard(VantaPreview.filePurpleA,
                                              VantaPreview.filePurpleB),
                                          _fileCard(VantaPreview.fileTealA,
                                              VantaPreview.fileTealB),
                                          _fileCard(VantaPreview.fileGrayA,
                                              VantaPreview.fileGrayB),
                                        ],
                                      ),
                                    ),
                                  ],
                                ),
                              ),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ),

            // 底部 Dock（预览内的缩略 Dock，不是应用的液态玻璃导航）
            Positioned(
              left: 0,
              right: 0,
              bottom: 6,
              child: Center(
                child: Container(
                  height: 22,
                  padding:
                      const EdgeInsets.symmetric(horizontal: 4, vertical: 3),
                  decoration: BoxDecoration(
                    color: VantaPreview.dockBg,
                    borderRadius: BorderRadius.circular(8),
                    border: Border.all(
                        color: VantaPreview.dockBorder, width: 0.5),
                  ),
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      _dockTile(VantaPreview.dockBlueA,
                          VantaPreview.dockBlueB),
                      const SizedBox(width: 3),
                      _dockTile(VantaPreview.dockGreenA,
                          VantaPreview.dockGreenB),
                      const SizedBox(width: 3),
                      _dockTile(VantaPreview.dockOrangeA,
                          VantaPreview.dockOrangeB),
                      const SizedBox(width: 3),
                      _dockTile(VantaPreview.dockPurpleA,
                          VantaPreview.dockPurpleB),
                      const SizedBox(width: 3),
                      _dockTile(VantaPreview.dockRedA, VantaPreview.dockRedB),
                      const SizedBox(width: 3),
                      _dockTile(VantaPreview.dockGrayA,
                          VantaPreview.dockGrayB),
                    ],
                  ),
                ),
              ),
            ),

            // 浮标：左上设备名 / 左下实时 / 右下帧率 / 右上展开
            Positioned(
              left: 8,
              top: 8,
              child: _chip(label),
            ),
            Positioned(
              left: 8,
              bottom: 8,
              child: _chip('实时', live: true),
            ),
            Positioned(
              right: 8,
              bottom: 8,
              child: _chip('60 fps'),
            ),
            Positioned(
              right: 8,
              top: 8,
              child: Container(
                width: 20,
                height: 20,
                decoration: BoxDecoration(
                  color: VantaPreview.chipBg,
                  shape: BoxShape.circle,
                  border: Border.all(
                      color: VantaPreview.chipBorder, width: 0.5),
                ),
                child: const Icon(
                  CupertinoIcons.arrow_up_left_arrow_down_right,
                  size: 9,
                  color: VantaPreview.chipText,
                ),
              ),
            ),
          ],
        ),
            ),
          ),
        ),
      ),
    );
  }

  static Widget _dot(Color color) => Container(
        width: 3.5,
        height: 3.5,
        decoration: BoxDecoration(color: color, shape: BoxShape.circle),
      );

  static Widget _sideItem(String text, bool on) => Padding(
        padding: const EdgeInsets.only(bottom: 1),
        child: Container(
          height: 10,
          padding: const EdgeInsets.symmetric(horizontal: 2),
          decoration: BoxDecoration(
            color: on ? VantaPreview.windowSelectBg : Colors.transparent,
            borderRadius: BorderRadius.circular(2),
          ),
          child: Row(
            children: [
              Container(
                width: 5,
                height: 5,
                decoration: BoxDecoration(
                  color: on
                      ? VantaPreview.windowSelectText
                      : VantaPreview.windowLine,
                  borderRadius: BorderRadius.circular(2),
                ),
              ),
              const SizedBox(width: 3),
              Expanded(
                child: Text(
                  text,
                  maxLines: 1,
                  overflow: TextOverflow.clip,
                  style: TextStyle(
                    fontSize: 5,
                    fontWeight: on ? FontWeight.w600 : FontWeight.w400,
                    color: on
                        ? VantaPreview.windowSelectText
                        : VantaPreview.windowSideText,
                  ),
                ),
              ),
            ],
          ),
        ),
      );

  static Widget _fileCard(Color a, Color b) => Container(
        padding: const EdgeInsets.all(4),
        decoration: BoxDecoration(
          color: VantaPreview.fileCard,
          borderRadius: BorderRadius.circular(4),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Container(
              width: 10,
              height: 10,
              decoration: BoxDecoration(
                borderRadius: BorderRadius.circular(2),
                gradient: LinearGradient(
                  begin: Alignment.topLeft,
                  end: Alignment.bottomRight,
                  colors: [a, b],
                ),
              ),
            ),
            const SizedBox(height: 3),
            Container(
              height: 2,
              width: double.infinity,
              decoration: BoxDecoration(
                color: VantaPreview.windowLine,
                borderRadius: BorderRadius.circular(2),
              ),
            ),
            const SizedBox(height: 3),
            Container(
              height: 2,
              width: 18,
              decoration: BoxDecoration(
                color: VantaPreview.windowLineSoft,
                borderRadius: BorderRadius.circular(2),
              ),
            ),
          ],
        ),
      );

  static Widget _dockTile(Color a, Color b) => Container(
        width: 16,
        height: 16,
        decoration: BoxDecoration(
          borderRadius: BorderRadius.circular(4),
          gradient: LinearGradient(
            begin: Alignment.topCenter,
            end: Alignment.bottomCenter,
            colors: [a, b],
          ),
        ),
      );

  static Widget _chip(String text, {bool live = false}) => Container(
        padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 3),
        decoration: BoxDecoration(
          color: VantaPreview.chipBg,
          borderRadius: BorderRadius.circular(VantaRadius.pill),
          border: Border.all(color: VantaPreview.chipBorder, width: 0.5),
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            if (live) ...[
              Container(
                width: 4,
                height: 4,
                decoration: BoxDecoration(
                  color: VantaPreview.liveGreen,
                  shape: BoxShape.circle,
                  border: Border.all(color: VantaPreview.liveRing, width: 1),
                ),
              ),
              const SizedBox(width: 3),
            ],
            Text(
              text,
              style: const TextStyle(
                fontSize: 7.5,
                fontWeight: FontWeight.w500,
                color: VantaPreview.chipText,
              ),
            ),
          ],
        ),
      );
}

/// 右下角蓝色圆形 FAB（56dp）。
class _FabButton extends StatefulWidget {
  const _FabButton({required this.isDark, required this.onTap});

  final bool isDark;
  final VoidCallback onTap;

  @override
  State<_FabButton> createState() => _FabButtonState();
}

class _FabButtonState extends State<_FabButton> {
  bool _down = false;

  @override
  Widget build(BuildContext context) {
    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTapDown: (_) => setState(() => _down = true),
      onTapUp: (_) => setState(() => _down = false),
      onTapCancel: () => setState(() => _down = false),
      onTap: widget.onTap,
      child: AnimatedScale(
        scale: _down ? 0.94 : 1,
        duration: VantaMotion.fast,
        curve: VantaMotion.out,
        child: Container(
          width: 56,
          height: 56,
          decoration: BoxDecoration(
            shape: BoxShape.circle,
            gradient: LinearGradient(
              begin: Alignment.topCenter,
              end: Alignment.bottomCenter,
              colors: widget.isDark
                  ? const [VantaBrand.fabDarkTop, VantaBrand.fabDarkBottom]
                  : const [VantaBrand.fabLightTop, VantaBrand.fabLightBottom],
            ),
            boxShadow: [
              BoxShadow(
                color: widget.isDark
                    ? VantaTokens.dark.shadowCard
                    : VantaTokens.light.accentSoft,
                blurRadius: 26,
                offset: const Offset(0, 12),
              ),
            ],
          ),
          child: const Icon(
            CupertinoIcons.add,
            size: 24,
            color: VantaPreview.white,
          ),
        ),
      ),
    );
  }
}

class _EmptyStateCard extends StatelessWidget {
  final VantaPalette palette;
  final IconData icon;
  final String title;
  final String subtitle;
  final String actionLabel;
  final VoidCallback onAction;

  const _EmptyStateCard({
    required this.palette,
    required this.icon,
    required this.title,
    required this.subtitle,
    required this.actionLabel,
    required this.onAction,
  });

  @override
  Widget build(BuildContext context) {
    final t = palette.t;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 36),
      decoration: BoxDecoration(
        color: palette.card,
        borderRadius: BorderRadius.circular(VantaRadius.xl),
        border: Border.all(color: t.cardRing, width: 0.5),
        boxShadow: [
          BoxShadow(
            color: t.shadowCard,
            blurRadius: 24,
            offset: const Offset(0, 10),
          ),
        ],
      ),
      child: Column(
        children: [
          Container(
            width: 52,
            height: 52,
            decoration: BoxDecoration(
              color: palette.accentSoft,
              borderRadius: BorderRadius.circular(VantaRadius.md),
            ),
            child: Icon(icon, size: 26, color: palette.accent),
          ),
          const SizedBox(height: 14),
          Text(
            title,
            style: TextStyle(
              fontSize: 16,
              fontWeight: FontWeight.w700,
              color: palette.textPrimary,
            ),
          ),
          const SizedBox(height: 6),
          Text(
            subtitle,
            textAlign: TextAlign.center,
            style: TextStyle(
                fontSize: VantaType.caption1,
                height: 1.5,
                color: palette.textSecondary),
          ),
          const SizedBox(height: 18),
          ElevatedButton(
            onPressed: onAction,
            style: ElevatedButton.styleFrom(
              backgroundColor: t.accentFill,
              foregroundColor: t.onAccent,
              elevation: 0,
              padding:
                  const EdgeInsets.symmetric(horizontal: 22, vertical: 11),
              shape: RoundedRectangleBorder(
                  borderRadius: BorderRadius.circular(VantaRadius.sm)),
            ),
            child: Text(actionLabel,
                style: const TextStyle(
                    fontSize: VantaType.footnote, fontWeight: FontWeight.w600)),
          ),
        ],
      ),
    );
  }
}

// ==================== 设置页（从「我的」右上角进入） ====================

class _SettingsScreen extends StatelessWidget {
  final VantaThemeController themeCtrl;
  final VantaController ctrl;
  final ValueChanged<String> onToast;
  final VoidCallback onOpenHost;

  const _SettingsScreen({
    required this.themeCtrl,
    required this.ctrl,
    required this.onToast,
    required this.onOpenHost,
  });

  @override
  Widget build(BuildContext context) {
    // 设置页里能改主题、改编码器，两个 Notifier 都要监听才会原地重绘
    return AnimatedBuilder(
      animation: Listenable.merge([themeCtrl, ctrl]),
      builder: (context, _) {
        final p = VantaPalette(themeCtrl.isDark);
        return Scaffold(
          backgroundColor: p.bg,
          body: SafeArea(
            bottom: false,
            child: Column(
              children: [
                SizedBox(
                  height: 48,
                  child: Row(
                    children: [
                      IconButton(
                        icon: Icon(CupertinoIcons.chevron_back,
                            size: 20, color: p.textPrimary),
                        onPressed: () => Navigator.of(context).maybePop(),
                      ),
                      Expanded(
                        child: Text(
                          '设置',
                          textAlign: TextAlign.center,
                          style: TextStyle(
                            fontSize: 17,
                            fontWeight: FontWeight.w700,
                            letterSpacing: -0.2,
                            color: p.textPrimary,
                          ),
                        ),
                      ),
                      const SizedBox(width: 48),
                    ],
                  ),
                ),
                Expanded(
                  child: _SettingsTab(
                    palette: p,
                    themeCtrl: themeCtrl,
                    ctrl: ctrl,
                    onToast: onToast,
                    onOpenHost: onOpenHost,
                    embedded: true,
                  ),
                ),
              ],
            ),
          ),
        );
      },
    );
  }
}

// ==================== TAB 3: 偏好设置 ====================

class _SettingsTab extends StatefulWidget {
  final VantaPalette palette;
  final VantaThemeController themeCtrl;
  final VantaController ctrl;
  final ValueChanged<String> onToast;

  /// 打开被控端页（2.4.9 起「高级被控」入口从首页挪到这里）
  final VoidCallback onOpenHost;

  /// 作为独立页面（从「我的」右上角推进来）时不再画自己的标题与安全区留白。
  final bool embedded;

  const _SettingsTab({
    required this.palette,
    required this.themeCtrl,
    required this.ctrl,
    required this.onToast,
    required this.onOpenHost,
    this.embedded = false,
  });

  @override
  State<_SettingsTab> createState() => _SettingsTabState();
}

class _SettingsTabState extends State<_SettingsTab> {
  late TextEditingController _hostCtrl;
  late TextEditingController _portCtrl;

  @override
  void initState() {
    super.initState();
    _hostCtrl = TextEditingController(text: widget.ctrl.relayHost);
    _portCtrl = TextEditingController(text: widget.ctrl.relayPort.toString());
  }

  @override
  void dispose() {
    _hostCtrl.dispose();
    _portCtrl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final p = widget.palette;
    final ctrl = widget.ctrl;

    return ListView(
      padding: VantaAdaptive.pageInsets(
        context,
        top: widget.embedded ? 8 : MediaQuery.of(context).padding.top + 14,
        bottom: 44,
      ),
      children: [
        if (!widget.embedded) ...[
          Text(
            '偏好设置',
            style: TextStyle(
              fontSize: 22,
              fontWeight: FontWeight.w700,
              letterSpacing: -0.4,
              color: p.textPrimary,
            ),
          ),
          const SizedBox(height: 16),
        ],

        // 高级被控入口（2.4.9 起从首页快捷指标条挪进来）
        GestureDetector(
          onTap: () {
            HapticFeedback.selectionClick();
            widget.onOpenHost();
          },
          child: Container(
            padding: const EdgeInsets.fromLTRB(16, 14, 12, 14),
            decoration: BoxDecoration(
              color: p.card,
              borderRadius: BorderRadius.circular(VantaRadius.md),
              border: Border.all(color: p.border),
            ),
            child: Row(
              children: [
                Container(
                  width: 38,
                  height: 38,
                  decoration: BoxDecoration(
                    color: p.accentSoft,
                    borderRadius: BorderRadius.circular(VantaRadius.sm),
                  ),
                  child: Icon(CupertinoIcons.bolt_horizontal_circle_fill, size: 20, color: p.accent),
                ),
                const SizedBox(width: 12),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        '高级被控',
                        style: TextStyle(fontSize: VantaType.subhead, fontWeight: FontWeight.w700, color: p.textPrimary),
                      ),
                      const SizedBox(height: 2),
                      Text(
                        ctrl.hostRunning
                            ? '被控服务运行中 · 验证码 ${ctrl.verifyCode}'
                            : 'Root 注入、权限与网络端口等被控端设置',
                        style: TextStyle(fontSize: VantaType.caption2, color: p.textSecondary),
                      ),
                    ],
                  ),
                ),
                Icon(CupertinoIcons.chevron_forward, size: 18, color: p.textMuted),
              ],
            ),
          ),
        ),

        const SizedBox(height: 14),

        // 中继网络设置卡片
        Container(
          padding: const EdgeInsets.all(16),
          decoration: BoxDecoration(
            color: p.card,
            borderRadius: BorderRadius.circular(VantaRadius.md),
            border: Border.all(color: p.border),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text('中继服务器节点', style: TextStyle(fontSize: VantaType.subhead, fontWeight: FontWeight.w700, color: p.textPrimary)),
              const SizedBox(height: 4),
              Text('跨网穿透控制时通过 TLS 加密中继转发流量', style: TextStyle(fontSize: 12, color: p.textSecondary)),
              const SizedBox(height: 12),
              Row(
                children: [
                  Expanded(
                    flex: 3,
                    child: TextField(
                      controller: _hostCtrl,
                      style: TextStyle(fontSize: VantaType.footnote, fontFamily: 'monospace', color: p.textPrimary),
                      decoration: InputDecoration(
                        labelText: '中继 IP 或域名',
                        labelStyle: TextStyle(fontSize: 12, color: p.textMuted),
                        filled: true,
                        fillColor: p.cardElevated,
                        border: OutlineInputBorder(
                          borderRadius: BorderRadius.circular(12),
                          borderSide: BorderSide.none,
                        ),
                      ),
                    ),
                  ),
                  const SizedBox(width: 10),
                  Expanded(
                    flex: 1,
                    child: TextField(
                      controller: _portCtrl,
                      keyboardType: TextInputType.number,
                      style: TextStyle(fontSize: VantaType.footnote, fontFamily: 'monospace', color: p.textPrimary),
                      decoration: InputDecoration(
                        labelText: '端口',
                        labelStyle: TextStyle(fontSize: 12, color: p.textMuted),
                        filled: true,
                        fillColor: p.cardElevated,
                        border: OutlineInputBorder(
                          borderRadius: BorderRadius.circular(12),
                          borderSide: BorderSide.none,
                        ),
                      ),
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 12),
              Align(
                alignment: Alignment.centerRight,
                child: ElevatedButton(
                  onPressed: () async {
                    final port = int.tryParse(_portCtrl.text.trim()) ?? 9000;
                    await ctrl.saveNetworkSettings(_hostCtrl.text, port);
                    widget.onToast('中继服务器配置已保存');
                  },
                  style: ElevatedButton.styleFrom(
                    backgroundColor: p.accent,
                    foregroundColor: Colors.white,
                    elevation: 0,
                    shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(VantaRadius.sm)),
                  ),
                  child: const Text('保存网络配置', style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600)),
                ),
              ),
            ],
          ),
        ),

        const SizedBox(height: 14),

        // 画面编解码与外观设置
        Container(
          padding: const EdgeInsets.all(16),
          decoration: BoxDecoration(
            color: p.card,
            borderRadius: BorderRadius.circular(VantaRadius.md),
            border: Border.all(color: p.border),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text('视频解码与交互', style: TextStyle(fontSize: VantaType.subhead, fontWeight: FontWeight.w700, color: p.textPrimary)),
              const SizedBox(height: 14),
              Row(
                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                children: [
                  Text('首选视频编码器', style: TextStyle(fontSize: VantaType.footnote, color: p.textPrimary)),
                  CupertinoSlidingSegmentedControl<int>(
                    groupValue: ctrl.codecIndex,
                    children: const {
                      1: Padding(padding: EdgeInsets.symmetric(horizontal: 10), child: Text('H.265 省流', style: TextStyle(fontSize: 12))),
                      0: Padding(padding: EdgeInsets.symmetric(horizontal: 10), child: Text('H.264 兼容', style: TextStyle(fontSize: 12))),
                    },
                    onValueChanged: (val) {
                      if (val != null) ctrl.setCodec(val);
                    },
                  ),
                ],
              ),
              Divider(height: 24, color: p.border),
              Row(
                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                children: [
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text('外观主题模式', style: TextStyle(fontSize: VantaType.footnote, color: p.textPrimary)),
                        Text(widget.themeCtrl.isDark ? '当前：高级石墨黑' : '当前：柔和冷白',
                            style: TextStyle(fontSize: VantaType.caption2, color: p.textSecondary)),
                      ],
                    ),
                  ),
                  CupertinoSwitch(
                    value: widget.themeCtrl.isDark,
                    activeColor: p.accent,
                    onChanged: (_) => widget.themeCtrl.toggle(),
                  ),
                ],
              ),
              Divider(height: 24, color: p.border),
              Row(
                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                children: [
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text('会话结束后自动锁屏', style: TextStyle(fontSize: VantaType.footnote, color: p.textPrimary)),
                        Text('被控端断开连接时自动保护屏幕隐私',
                            style: TextStyle(fontSize: VantaType.caption2, color: p.textSecondary)),
                      ],
                    ),
                  ),
                  CupertinoSwitch(
                    value: ctrl.autoLockOnExit,
                    activeColor: p.accent,
                    onChanged: ctrl.setAutoLock,
                  ),
                ],
              ),
            ],
          ),
        ),
      ],
    );
  }
}

// ==================== TAB 4: 我的 ====================

class _ProfileTab extends StatelessWidget {
  final VantaPalette palette;
  final VantaThemeController themeCtrl;
  final VantaController ctrl;
  final ValueChanged<String> onToast;
  final VoidCallback onOpenSettings;
  final VoidCallback onOpenAccount;

  const _ProfileTab({
    required this.palette,
    required this.themeCtrl,
    required this.ctrl,
    required this.onToast,
    required this.onOpenSettings,
    required this.onOpenAccount,
  });

  @override
  Widget build(BuildContext context) {
    final p = palette;
    final String initial = ctrl.loggedIn && ctrl.username.isNotEmpty
        ? ctrl.username.substring(0, 1).toUpperCase()
        : 'V';

    return ListView(
      padding: VantaAdaptive.pageInsets(
        context,
        top: MediaQuery.of(context).padding.top + VantaControl.appBar + 14,
        bottom: 44,
      ),
      children: [
        Row(
          children: [
            Text(
              '我的',
              style: VantaType.pageTitle.copyWith(color: p.textPrimary),
            ),
            const Spacer(),
            // 设置入口搬到「我的」右上角
            GestureDetector(
              behavior: HitTestBehavior.opaque,
              onTap: onOpenSettings,
              child: Container(
                width: 38,
                height: 38,
                decoration: BoxDecoration(
                  color: p.card,
                  shape: BoxShape.circle,
                  border: Border.all(color: p.border),
                ),
                child: Icon(
                  CupertinoIcons.settings,
                  size: 18,
                  color: p.textPrimary,
                ),
              ),
            ),
          ],
        ),
        const SizedBox(height: 16),

        // 账号卡
        Container(
          padding: const EdgeInsets.all(18),
          decoration: BoxDecoration(
            color: p.card,
            borderRadius: BorderRadius.circular(20),
            border: Border.all(color: p.border),
          ),
          child: Column(
            children: [
              Row(
                children: [
                  Container(
                    width: 54,
                    height: 54,
                    decoration: BoxDecoration(
                      shape: BoxShape.circle,
                      gradient: LinearGradient(
                        begin: Alignment.topLeft,
                        end: Alignment.bottomRight,
                        colors: [p.accent, const Color(0xFF7B67D8)],
                      ),
                    ),
                    alignment: Alignment.center,
                    child: Text(
                      initial,
                      style: const TextStyle(
                        color: Colors.white,
                        fontSize: 21,
                        fontWeight: FontWeight.w700,
                      ),
                    ),
                  ),
                  const SizedBox(width: 14),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          ctrl.loggedIn ? ctrl.username : '未登录',
                          style: TextStyle(
                            fontSize: 17,
                            fontWeight: FontWeight.w700,
                            color: p.textPrimary,
                          ),
                        ),
                        const SizedBox(height: 3),
                        Text(
                          ctrl.loggedIn
                              ? (ctrl.uid.isEmpty ? '已登录' : 'UID ${ctrl.uid}')
                              : '登录后可在多台设备间同步',
                          style: TextStyle(
                            fontSize: 12,
                            color: p.textSecondary,
                          ),
                        ),
                      ],
                    ),
                  ),
                  OutlinedButton(
                    onPressed: onOpenAccount,
                    style: OutlinedButton.styleFrom(
                      foregroundColor: p.accent,
                      side: BorderSide(color: p.accent.withOpacity(0.45)),
                      shape: RoundedRectangleBorder(
                        borderRadius: BorderRadius.circular(VantaRadius.sm),
                      ),
                      padding: const EdgeInsets.symmetric(horizontal: 14),
                    ),
                    child: Text(
                      ctrl.loggedIn ? '管理' : '登录',
                      style: const TextStyle(
                        fontSize: 13,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                  ),
                ],
              ),
              if (ctrl.loggedIn) ...[
                const SizedBox(height: 16),
                Divider(height: 1, color: p.border),
                const SizedBox(height: 14),
                Row(
                  children: [
                    Icon(CupertinoIcons.desktopcomputer,
                        size: 16, color: p.textMuted),
                    const SizedBox(width: 8),
                    Expanded(
                      child: Text(
                        '已同步 ${ctrl.devices.length} 台设备 · '
                        '${ctrl.devices.where((d) => d.online).length} 台在线',
                        style: TextStyle(
                          fontSize: VantaType.caption1,
                          color: p.textSecondary,
                        ),
                      ),
                    ),
                  ],
                ),
              ],
            ],
          ),
        ),

        const SizedBox(height: 14),


        // 关于卡
        Container(
          padding: const EdgeInsets.fromLTRB(18, 6, 18, 6),
          decoration: BoxDecoration(
            color: p.card,
            borderRadius: BorderRadius.circular(20),
            border: Border.all(color: p.border),
          ),
          child: Column(
            children: [
              _LinkRow(
                palette: p,
                icon: CupertinoIcons.info_circle,
                title: '版本',
                value: kVantaVersion,
                onTap: () => onToast('VANTA 安卓端 '),
              ),
            ],
          ),
        ),
      ],
    );
  }
}

/// 「我的」页里的跳转行：标题 + 当前值 + 箭头。
class _LinkRow extends StatelessWidget {
  final VantaPalette palette;
  final IconData icon;
  final String title;
  final String value;
  final VoidCallback? onTap;

  const _LinkRow({
    required this.palette,
    required this.icon,
    required this.title,
    required this.value,
    this.onTap,
  });

  @override
  Widget build(BuildContext context) {
    final p = palette;
    return InkWell(
      onTap: onTap,
      child: Padding(
        padding: const EdgeInsets.symmetric(vertical: 14),
        child: Row(
          children: [
            Icon(icon, size: 17, color: p.textMuted),
            const SizedBox(width: 10),
            Expanded(
              child: Text(
                title,
                style: TextStyle(
                  fontSize: 14,
                  fontWeight: FontWeight.w600,
                  color: p.textPrimary,
                ),
              ),
            ),
            Text(
              value,
              style: TextStyle(fontSize: 12, color: p.textSecondary),
            ),
            const SizedBox(width: 4),
            Icon(CupertinoIcons.chevron_right, size: 14, color: p.textMuted),
          ],
        ),
      ),
    );
  }
}
