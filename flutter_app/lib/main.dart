import 'dart:async';
import 'dart:math';
import 'package:flutter/cupertino.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'vanta_liquid_dock.dart';
import 'design/vanta_tokens.dart';
import 'dashboard_screen.dart';
import 'motion/route_motion.dart';
import 'motion/tab_cross_fade.dart';
import 'account_screen.dart';
import 'host_screen.dart';
import 'ui/adaptive.dart';

/// 客户端版本号（与 pubspec / build.gradle 同步维护）。
const String kVantaVersion = '2.5.0';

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

  void _showToast(String msg) {
    if (!mounted) return;
    ScaffoldMessenger.of(context).clearSnackBars();
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(msg, style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w500)),
        behavior: SnackBarBehavior.floating,
        duration: const Duration(seconds: 2),
        margin: const EdgeInsets.fromLTRB(20, 0, 20, 88),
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
          // 背景就是 iOS 那层纯色，不再铺渐变柔光——纯色背景才是苹果的样子，
          // 底部玻璃的层次改由它自己的高光边和内阴影给。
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
              ),
              _ProfileTab(
                palette: p,
                themeCtrl: widget.themeCtrl,
                ctrl: widget.ctrl,
                onToast: _showToast,
                onOpenAccount: _openAccount,
                onOpenSettings: () {
                  HapticFeedback.selectionClick();
                  Navigator.of(context).push(
                    vantaSlideRoute<void>(
                      (_) => _SettingsScreen(
                        themeCtrl: widget.themeCtrl,
                        ctrl: widget.ctrl,
                        onToast: _showToast,
                        onOpenHost: _openHost,
                      ),
                    ),
                  );
                },
              ),
            ],
          ),

          // 底部液态玻璃导航（vanta_liquid_dock.dart）
          Positioned(
            left: 0,
            right: 0,
            bottom: 0,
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
        ],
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

  const _DevicesTab({
    required this.palette,
    required this.ctrl,
    required this.onToast,
    required this.onOpenAccount,
  });

  @override
  State<_DevicesTab> createState() => _DevicesTabState();
}

class _DevicesTabState extends State<_DevicesTab> {
  bool _onlyOnline = false;

  @override
  Widget build(BuildContext context) {
    final p = widget.palette;
    final ctrl = widget.ctrl;
    final list = _onlyOnline ? ctrl.devices.where((d) => d.online).toList() : ctrl.devices;

    return RefreshIndicator(
      onRefresh: ctrl.syncNativeState,
      color: p.accent,
      child: ListView(
        padding: VantaAdaptive.pageInsets(
          context,
          top: MediaQuery.of(context).padding.top + 14,
          bottom: 44,
        ),
        children: [
          Row(
            children: [
              Text(
                '我的设备',
                style: TextStyle(
                  fontSize: 22,
                  fontWeight: FontWeight.w700,
                  letterSpacing: -0.4,
                  color: p.textPrimary,
                ),
              ),
              const Spacer(),
              GestureDetector(
                onTap: () {
                  HapticFeedback.selectionClick();
                  setState(() => _onlyOnline = !_onlyOnline);
                },
                child: Container(
                  padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 7),
                  decoration: BoxDecoration(
                    color: _onlyOnline ? p.accent : p.card,
                    borderRadius: BorderRadius.circular(20),
                    border: Border.all(color: p.border),
                  ),
                  child: Text(
                    _onlyOnline ? '仅看在线 ✓' : '全部 (${ctrl.devices.length})',
                    style: TextStyle(
                      fontSize: 12,
                      fontWeight: FontWeight.w600,
                      color: _onlyOnline ? Colors.white : p.textSecondary,
                    ),
                  ),
                ),
              ),
              const SizedBox(width: 8),
              GestureDetector(
                onTap: () async {
                  HapticFeedback.lightImpact();
                  await ctrl.syncNativeState();
                  widget.onToast('设备列表已同步');
                },
                child: Container(
                  width: 34,
                  height: 34,
                  decoration: BoxDecoration(
                    color: p.card,
                    borderRadius: BorderRadius.circular(12),
                    border: Border.all(color: p.border),
                  ),
                  child: Icon(CupertinoIcons.refresh, size: 16, color: p.textPrimary),
                ),
              ),
            ],
          ),
          const SizedBox(height: 16),

          if (!ctrl.loggedIn)
            _EmptyStateCard(
              palette: p,
              icon: CupertinoIcons.person_crop_circle_badge_exclam,
              title: '尚未登录 VANTA 账号',
              subtitle: '登录后可自动云同步名下所有 Windows、macOS 与 Android 设备并免密直连',
              actionLabel: '立即登录 / 注册',
              onAction: widget.onOpenAccount,
            )
          else if (list.isEmpty)
            _EmptyStateCard(
              palette: p,
              icon: CupertinoIcons.desktopcomputer,
              title: _onlyOnline ? '暂无在线设备' : '账号下暂无绑定设备',
              subtitle: '在任意电脑或手机端登录同一账号并开启「允许控制本机」即可自动出现',
              actionLabel: '刷新列表',
              onAction: ctrl.syncNativeState,
            )
          else
            ...list.map(
              (dev) => Container(
                margin: const EdgeInsets.only(bottom: 12),
                padding: const EdgeInsets.all(16),
                decoration: BoxDecoration(
                  color: p.card,
                  borderRadius: BorderRadius.circular(VantaRadius.md),
                  border: Border.all(color: p.border),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        Container(
                          width: 42,
                          height: 42,
                          decoration: BoxDecoration(
                            color: dev.online ? p.accentSoft : p.cardElevated,
                            borderRadius: BorderRadius.circular(VantaRadius.sm),
                          ),
                          child: Icon(
                            dev.os.toLowerCase().contains('android')
                                ? CupertinoIcons.device_phone_portrait
                                : CupertinoIcons.desktopcomputer,
                            size: 20,
                            color: dev.online ? p.accent : p.textMuted,
                          ),
                        ),
                        const SizedBox(width: 12),
                        Expanded(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(
                                dev.name,
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: TextStyle(
                                  fontSize: 15,
                                  fontWeight: FontWeight.w700,
                                  color: p.textPrimary,
                                ),
                              ),
                              const SizedBox(height: 2),
                              Text(
                                '${dev.os} · ${dev.id.substring(0, min(10, dev.id.length))}…',
                                style: TextStyle(fontSize: 12, color: p.textSecondary),
                              ),
                            ],
                          ),
                        ),
                        Container(
                          padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 4),
                          decoration: BoxDecoration(
                            color: dev.online
                                ? p.success.withOpacity(0.15)
                                : p.textMuted.withOpacity(0.15),
                            borderRadius: BorderRadius.circular(12),
                          ),
                          child: Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              Container(
                                width: 6,
                                height: 6,
                                decoration: BoxDecoration(
                                  color: dev.online ? p.success : p.textMuted,
                                  shape: BoxShape.circle,
                                ),
                              ),
                              const SizedBox(width: 5),
                              Text(
                                dev.online ? '${dev.pingMs}ms' : '离线',
                                style: TextStyle(
                                  fontSize: VantaType.caption2,
                                  fontWeight: FontWeight.w600,
                                  color: dev.online ? p.success : p.textMuted,
                                ),
                              ),
                            ],
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 14),
                    Row(
                      children: [
                        Expanded(
                          child: SizedBox(
                            height: 40,
                            child: ElevatedButton(
                              onPressed: dev.online
                                  ? () {
                                      HapticFeedback.mediumImpact();
                                      ctrl.connectToTarget(
                                        deviceId: dev.id,
                                        deviceName: dev.name,
                                        pin: dev.verifyCode,
                                      );
                                    }
                                  : null,
                              style: ElevatedButton.styleFrom(
                                backgroundColor: p.accent,
                                disabledBackgroundColor: p.cardElevated,
                                foregroundColor: Colors.white,
                                disabledForegroundColor: p.textMuted,
                                elevation: 0,
                                shape: RoundedRectangleBorder(
                                  borderRadius: BorderRadius.circular(12),
                                ),
                              ),
                              child: Text(
                                dev.online ? '连接桌面' : '设备离线',
                                style: const TextStyle(fontSize: VantaType.footnote, fontWeight: FontWeight.w600),
                              ),
                            ),
                          ),
                        ),
                        const SizedBox(width: 8),
                        SizedBox(
                          height: 40,
                          child: OutlinedButton(
                            onPressed: dev.online
                                ? () => ctrl.connectToTarget(
                                      deviceId: dev.id,
                                      deviceName: '${dev.name} (仅观看)',
                                      pin: dev.verifyCode,
                                      readOnly: true,
                                    )
                                : null,
                            style: OutlinedButton.styleFrom(
                              side: BorderSide(color: p.border),
                              foregroundColor: p.textPrimary,
                              shape: RoundedRectangleBorder(
                                borderRadius: BorderRadius.circular(12),
                              ),
                            ),
                            child: const Text('仅观看', style: TextStyle(fontSize: VantaType.caption1)),
                          ),
                        ),
                      ],
                    ),
                  ],
                ),
              ),
            ),
        ],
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
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 36),
      decoration: BoxDecoration(
        color: palette.card,
        borderRadius: BorderRadius.circular(20),
        border: Border.all(color: palette.border),
      ),
      child: Column(
        children: [
          Container(
            width: 52,
            height: 52,
            decoration: BoxDecoration(
              color: palette.accentSoft,
              borderRadius: BorderRadius.circular(16),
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
            style: TextStyle(fontSize: VantaType.caption1, height: 1.5, color: palette.textSecondary),
          ),
          const SizedBox(height: 18),
          ElevatedButton(
            onPressed: onAction,
            style: ElevatedButton.styleFrom(
              backgroundColor: palette.accent,
              foregroundColor: Colors.white,
              elevation: 0,
              padding: const EdgeInsets.symmetric(horizontal: 22, vertical: 11),
              shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(12)),
            ),
            child: Text(actionLabel, style: const TextStyle(fontSize: VantaType.footnote, fontWeight: FontWeight.w600)),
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
        top: MediaQuery.of(context).padding.top + 14,
        bottom: 44,
      ),
      children: [
        Row(
          children: [
            Text(
              '我的',
              style: TextStyle(
                fontSize: 22,
                fontWeight: FontWeight.w700,
                letterSpacing: -0.4,
                color: p.textPrimary,
              ),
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
