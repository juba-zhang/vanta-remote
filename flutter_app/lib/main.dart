import 'dart:async';
import 'dart:math';
import 'package:flutter/cupertino.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'vanta_liquid_dock.dart';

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

  Future<void> openLegacyHome() async {
    try {
      await _channel.invokeMethod('openLegacyHome');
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

// ==================== 色彩令牌 ====================

class VantaPalette {
  final bool isDark;
  const VantaPalette(this.isDark);

  Color get bg => isDark ? const Color(0xFF000000) : const Color(0xFFF4F5F8);
  Color get card => isDark ? const Color(0xFF1C1D22) : const Color(0xFFFFFFFF);
  Color get cardElevated => isDark ? const Color(0xFF25272E) : const Color(0xFFEEF1F7);
  Color get border => isDark ? const Color(0x18FFFFFF) : const Color(0x140F172A);
  Color get textPrimary => isDark ? const Color(0xFFF5F6F8) : const Color(0xFF14171F);
  Color get textSecondary => isDark ? const Color(0xFF9EA4B0) : const Color(0xFF535B6B);
  Color get textMuted => isDark ? const Color(0xFF686E7A) : const Color(0xFF8A93A4);
  Color get accent => isDark ? const Color(0xFF397EFF) : const Color(0xFF007AFF);
  Color get accentSoft => isDark ? const Color(0x28397EFF) : const Color(0x1A007AFF);
  Color get success => const Color(0xFF34C759);
  Color get danger => const Color(0xFFFF453A);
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

    return Scaffold(
      backgroundColor: p.bg,
      body: Stack(
        children: [
          // 环境光：页面底色之外的一层柔光，给底部玻璃一点可折射的"料"。
          // 没有它的话，纯黑背景下的玻璃只会退化成一块灰色板子。
          Positioned.fill(
            child: IgnorePointer(
              child: CustomPaint(
                painter: _AmbientGlowPainter(isDark: widget.themeCtrl.isDark),
              ),
            ),
          ),
          IndexedStack(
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
              ),
              _SettingsTab(
                palette: p,
                themeCtrl: widget.themeCtrl,
                ctrl: widget.ctrl,
                onToast: _showToast,
              ),
              _ProfileTab(
                palette: p,
                themeCtrl: widget.themeCtrl,
                ctrl: widget.ctrl,
                onToast: _showToast,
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
                const VantaDockItem(
                  icon: CupertinoIcons.slider_horizontal_3,
                  label: '设置',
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
  final TextEditingController _idCtrl = TextEditingController();
  final TextEditingController _pinCtrl = TextEditingController();
  bool _showPinField = false;

  @override
  void dispose() {
    _idCtrl.dispose();
    _pinCtrl.dispose();
    super.dispose();
  }

  void _copy(String text, String tip) {
    if (text.isEmpty || text == '—' || text == '------') {
      widget.onToast('暂无可复制内容，请先登录或启动被控服务');
      return;
    }
    Clipboard.setData(ClipboardData(text: text));
    HapticFeedback.lightImpact();
    widget.onToast(tip);
  }

  @override
  Widget build(BuildContext context) {
    final p = widget.palette;
    final ctrl = widget.ctrl;

    return RefreshIndicator(
      onRefresh: ctrl.syncNativeState,
      color: p.accent,
      child: ListView(
        padding: EdgeInsets.fromLTRB(
          18,
          MediaQuery.of(context).padding.top + 12,
          18,
             44,
        ),
        children: [
          // 顶部导航栏：品牌标题 + 账号状态胶囊 + 主题切换
          Row(
            children: [
              Container(
                width: 36,
                height: 36,
                decoration: BoxDecoration(
                  gradient: const LinearGradient(
                    colors: [Color(0xFF397EFF), Color(0xFF0055D4)],
                    begin: Alignment.topLeft,
                    end: Alignment.bottomRight,
                  ),
                  borderRadius: BorderRadius.circular(11),
                ),
                child: const Icon(CupertinoIcons.shield_lefthalf_fill, color: Colors.white, size: 19),
              ),
              const SizedBox(width: 10),
              Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    'VANTA Remote',
                    style: TextStyle(
                      fontSize: 17,
                      fontWeight: FontWeight.w700,
                      letterSpacing: -0.3,
                      color: p.textPrimary,
                    ),
                  ),
                  Text(
                    'ChaCha20-Poly1305 端到端加密',
                    style: TextStyle(fontSize: 11, color: p.textMuted),
                  ),
                ],
              ),
              const Spacer(),
              // 账号状态按钮
              GestureDetector(
                onTap: ctrl.openAccountPage,
                child: Container(
                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
                  decoration: BoxDecoration(
                    color: p.card,
                    borderRadius: BorderRadius.circular(20),
                    border: Border.all(color: p.border),
                  ),
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Container(
                        width: 7,
                        height: 7,
                        decoration: BoxDecoration(
                          color: ctrl.loggedIn ? p.success : p.textMuted,
                          shape: BoxShape.circle,
                        ),
                      ),
                      const SizedBox(width: 6),
                      Text(
                        ctrl.loggedIn ? ctrl.username : '登录账号',
                        style: TextStyle(
                          fontSize: 12,
                          fontWeight: FontWeight.w600,
                          color: p.textPrimary,
                        ),
                      ),
                    ],
                  ),
                ),
              ),
              const SizedBox(width: 8),
              // 主题切换按钮
              GestureDetector(
                onTap: () {
                  HapticFeedback.lightImpact();
                  widget.themeCtrl.toggle();
                },
                child: Container(
                  width: 34,
                  height: 34,
                  decoration: BoxDecoration(
                    color: p.card,
                    borderRadius: BorderRadius.circular(12),
                    border: Border.all(color: p.border),
                  ),
                  child: Icon(
                    widget.themeCtrl.isDark
                        ? CupertinoIcons.sun_max_fill
                        : CupertinoIcons.moon_stars_fill,
                    size: 16,
                    color: p.textPrimary,
                  ),
                ),
              ),
            ],
          ),

          const SizedBox(height: 18),

          // 卡片 1：快速发起远程控制 Hero 卡片
          Container(
            padding: const EdgeInsets.all(18),
            decoration: BoxDecoration(
              color: p.card,
              borderRadius: BorderRadius.circular(20),
              border: Border.all(color: p.border),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  mainAxisAlignment: MainAxisAlignment.spaceBetween,
                  children: [
                    Text(
                      '控制远程设备',
                      style: TextStyle(
                        fontSize: 15.5,
                        fontWeight: FontWeight.w700,
                        color: p.textPrimary,
                      ),
                    ),
                    GestureDetector(
                      onTap: () => setState(() => _showPinField = !_showPinField),
                      child: Text(
                        _showPinField ? '收起验证码' : '+ 填 6 位验证码',
                        style: TextStyle(
                          fontSize: 12,
                          fontWeight: FontWeight.w600,
                          color: p.accent,
                        ),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 4),
                Text(
                  '输入伙伴设备识别码，硬件解码低延迟接管屏幕',
                  style: TextStyle(fontSize: 12, color: p.textSecondary),
                ),
                const SizedBox(height: 14),
                Container(
                  decoration: BoxDecoration(
                    color: p.cardElevated,
                    borderRadius: BorderRadius.circular(14),
                    border: Border.all(color: p.border),
                  ),
                  child: TextField(
                    controller: _idCtrl,
                    style: TextStyle(
                      fontSize: 14,
                      fontFamily: 'monospace',
                      fontWeight: FontWeight.w600,
                      color: p.textPrimary,
                    ),
                    decoration: InputDecoration(
                      hintText: '粘贴或输入对方设备识别码...',
                      hintStyle: TextStyle(fontSize: 13, color: p.textMuted, fontFamily: null),
                      border: InputBorder.none,
                      contentPadding: const EdgeInsets.symmetric(horizontal: 14, vertical: 13),
                      suffixIcon: IconButton(
                        icon: Icon(CupertinoIcons.doc_on_clipboard, size: 18, color: p.textSecondary),
                        tooltip: '粘贴识别码',
                        onPressed: () async {
                          final data = await Clipboard.getData(Clipboard.kTextPlain);
                          if (data?.text != null && data!.text!.trim().isNotEmpty) {
                            _idCtrl.text = data.text!.trim();
                            widget.onToast('已从剪贴板粘贴识别码');
                          }
                        },
                      ),
                    ),
                  ),
                ),
                if (_showPinField) ...[
                  const SizedBox(height: 10),
                  Container(
                    decoration: BoxDecoration(
                      color: p.cardElevated,
                      borderRadius: BorderRadius.circular(14),
                      border: Border.all(color: p.border),
                    ),
                    child: TextField(
                      controller: _pinCtrl,
                      keyboardType: TextInputType.number,
                      maxLength: 6,
                      style: TextStyle(
                        fontSize: 15,
                        fontFamily: 'monospace',
                        letterSpacing: 3,
                        fontWeight: FontWeight.w700,
                        color: p.textPrimary,
                      ),
                      decoration: InputDecoration(
                        counterText: '',
                        hintText: '输入 6 位动态验证码（同账号可留空）',
                        hintStyle: TextStyle(
                          fontSize: 12.5,
                          letterSpacing: 0,
                          color: p.textMuted,
                          fontFamily: null,
                        ),
                        border: InputBorder.none,
                        contentPadding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
                      ),
                    ),
                  ),
                ],
                const SizedBox(height: 14),
                SizedBox(
                  width: double.infinity,
                  height: 46,
                  child: ElevatedButton.icon(
                    onPressed: () {
                      final target = _idCtrl.text.trim();
                      if (target.isEmpty) {
                        widget.onToast('请先输入对方设备识别码');
                        return;
                      }
                      HapticFeedback.mediumImpact();
                      ctrl.connectToTarget(
                        deviceId: target,
                        pin: _pinCtrl.text.trim(),
                      );
                    },
                    icon: const Icon(CupertinoIcons.arrow_right_circle_fill, size: 18),
                    label: const Text(
                      '立即发起连接',
                      style: TextStyle(fontSize: 14.5, fontWeight: FontWeight.w600),
                    ),
                    style: ElevatedButton.styleFrom(
                      backgroundColor: p.accent,
                      foregroundColor: Colors.white,
                      elevation: 0,
                      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(14)),
                    ),
                  ),
                ),
              ],
            ),
          ),

          const SizedBox(height: 14),

          // 卡片 2：允许控制本机（被控端状态与动态验证码）
          Container(
            padding: const EdgeInsets.all(18),
            decoration: BoxDecoration(
              color: p.card,
              borderRadius: BorderRadius.circular(20),
              border: Border.all(color: p.border),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            '允许控制本机',
                            style: TextStyle(
                              fontSize: 15.5,
                              fontWeight: FontWeight.w700,
                              color: p.textPrimary,
                            ),
                          ),
                          const SizedBox(height: 2),
                          Text(
                            ctrl.hostRunning ? '被控守护运行中 · 等待远程连接' : '服务未启动 · 点击右侧开关开启',
                            style: TextStyle(
                              fontSize: 12,
                              color: ctrl.hostRunning ? p.success : p.textSecondary,
                            ),
                          ),
                        ],
                      ),
                    ),
                    CupertinoSwitch(
                      value: ctrl.hostRunning,
                      activeColor: p.accent,
                      onChanged: (_) async {
                        HapticFeedback.lightImpact();
                        await ctrl.toggleHostService();
                      },
                    ),
                  ],
                ),
                const SizedBox(height: 14),
                // 本机设备识别码栏
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 11),
                  decoration: BoxDecoration(
                    color: p.cardElevated,
                    borderRadius: BorderRadius.circular(14),
                  ),
                  child: Row(
                    children: [
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text('本机设备识别码', style: TextStyle(fontSize: 11, color: p.textMuted)),
                            const SizedBox(height: 2),
                            Text(
                              ctrl.localDeviceId,
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: TextStyle(
                                fontSize: 14,
                                fontFamily: 'monospace',
                                fontWeight: FontWeight.w700,
                                color: p.textPrimary,
                              ),
                            ),
                          ],
                        ),
                      ),
                      IconButton(
                        icon: Icon(CupertinoIcons.doc_on_doc, size: 17, color: p.accent),
                        onPressed: () => _copy(ctrl.localDeviceId, '已复制本机完整识别码'),
                      ),
                    ],
                  ),
                ),
                const SizedBox(height: 10),
                // 6 位动态验证码栏
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
                  decoration: BoxDecoration(
                    color: p.cardElevated,
                    borderRadius: BorderRadius.circular(14),
                  ),
                  child: Row(
                    children: [
                      Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text('6 位安全验证码', style: TextStyle(fontSize: 11, color: p.textMuted)),
                          const SizedBox(height: 2),
                          Text(
                            ctrl.hostRunning ? ctrl.verifyCode : '未启动',
                            style: TextStyle(
                              fontSize: 17,
                              fontFamily: 'monospace',
                              letterSpacing: 2.5,
                              fontWeight: FontWeight.w700,
                              color: ctrl.hostRunning ? p.accent : p.textMuted,
                            ),
                          ),
                        ],
                      ),
                      const Spacer(),
                      TextButton.icon(
                        onPressed: () {
                          HapticFeedback.lightImpact();
                          ctrl.refreshVerifyCode();
                          widget.onToast('已生成新的动态验证码');
                        },
                        icon: Icon(CupertinoIcons.refresh, size: 14, color: p.textSecondary),
                        label: Text('刷新', style: TextStyle(fontSize: 12, color: p.textSecondary)),
                      ),
                      TextButton.icon(
                        onPressed: () {
                          if (ctrl.localDeviceId == '—') {
                            widget.onToast('请先登录账号获取本机识别码');
                            return;
                          }
                          final invite =
                              'VANTA 远程协助邀请\n设备识别码：${ctrl.localDeviceId}\n验证码：${ctrl.verifyCode}';
                          _copy(invite, '已复制识别码与验证码，可直接发送');
                        },
                        icon: Icon(CupertinoIcons.share, size: 14, color: p.accent),
                        label: Text('分享邀请', style: TextStyle(fontSize: 12, color: p.accent)),
                      ),
                    ],
                  ),
                ),
              ],
            ),
          ),

          const SizedBox(height: 14),

          // 快捷遥测指标条
          Row(
            children: [
              Expanded(
                child: _MetricTile(
                  palette: p,
                  label: '在线节点',
                  value: '${ctrl.devices.where((d) => d.online).length}',
                  unit: '/ ${ctrl.devices.length} 台',
                ),
              ),
              const SizedBox(width: 10),
              Expanded(
                child: _MetricTile(
                  palette: p,
                  label: '硬件解码',
                  value: ctrl.codecIndex == 1 ? 'H.265' : 'H.264',
                  unit: '零拷贝',
                ),
              ),
              const SizedBox(width: 10),
              Expanded(
                child: GestureDetector(
                  onTap: ctrl.openHostPage,
                  child: _MetricTile(
                    palette: p,
                    label: '高级被控',
                    value: '配置',
                    unit: 'Root/权限 →',
                    highlight: true,
                  ),
                ),
              ),
            ],
          ),

          // 最近连接记录
          if (ctrl.recents.isNotEmpty) ...[
            const SizedBox(height: 20),
            Row(
              mainAxisAlignment: MainAxisAlignment.spaceBetween,
              children: [
                Text(
                  '最近连接',
                  style: TextStyle(
                    fontSize: 14.5,
                    fontWeight: FontWeight.w700,
                    color: p.textPrimary,
                  ),
                ),
                GestureDetector(
                  onTap: () => widget.onSwitchTab(1),
                  child: Text(
                    '全部设备 →',
                    style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w600, color: p.accent),
                  ),
                ),
              ],
            ),
            const SizedBox(height: 10),
            ...ctrl.recents.take(3).map(
                  (rec) => Container(
                    margin: const EdgeInsets.only(bottom: 8),
                    padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
                    decoration: BoxDecoration(
                      color: p.card,
                      borderRadius: BorderRadius.circular(16),
                      border: Border.all(color: p.border),
                    ),
                    child: Row(
                      children: [
                        Container(
                          width: 36,
                          height: 36,
                          decoration: BoxDecoration(
                            color: p.accentSoft,
                            borderRadius: BorderRadius.circular(10),
                          ),
                          child: Icon(CupertinoIcons.desktopcomputer, size: 18, color: p.accent),
                        ),
                        const SizedBox(width: 12),
                        Expanded(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(
                                rec.name,
                                style: TextStyle(
                                  fontSize: 13.5,
                                  fontWeight: FontWeight.w600,
                                  color: p.textPrimary,
                                ),
                              ),
                              Text(
                                '${rec.id.substring(0, min(12, rec.id.length))}… · ${rec.timeLabel}',
                                style: TextStyle(fontSize: 11.5, color: p.textMuted),
                              ),
                            ],
                          ),
                        ),
                        ElevatedButton(
                          onPressed: () => ctrl.connectToTarget(deviceId: rec.id, deviceName: rec.name),
                          style: ElevatedButton.styleFrom(
                            backgroundColor: p.accentSoft,
                            foregroundColor: p.accent,
                            elevation: 0,
                            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
                            shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(10)),
                          ),
                          child: const Text('重连', style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w600)),
                        ),
                      ],
                    ),
                  ),
                ),
          ],
        ],
      ),
    );
  }
}

class _MetricTile extends StatelessWidget {
  final VantaPalette palette;
  final String label;
  final String value;
  final String unit;
  final bool highlight;

  const _MetricTile({
    required this.palette,
    required this.label,
    required this.value,
    required this.unit,
    this.highlight = false,
  });

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.all(13),
      decoration: BoxDecoration(
        color: palette.card,
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: palette.border),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(label, style: TextStyle(fontSize: 11, color: palette.textSecondary)),
          const SizedBox(height: 5),
          Text(
            value,
            style: TextStyle(
              fontSize: 17,
              fontWeight: FontWeight.w700,
              color: highlight ? palette.accent : palette.textPrimary,
            ),
          ),
          const SizedBox(height: 1),
          Text(
            unit,
            style: TextStyle(fontSize: 10.5, color: palette.textMuted),
          ),
        ],
      ),
    );
  }
}

// ==================== TAB 2: 我的设备 ====================

class _DevicesTab extends StatefulWidget {
  final VantaPalette palette;
  final VantaController ctrl;
  final ValueChanged<String> onToast;

  const _DevicesTab({
    required this.palette,
    required this.ctrl,
    required this.onToast,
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
        padding: EdgeInsets.fromLTRB(
          18,
          MediaQuery.of(context).padding.top + 14,
          18,
             44,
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
              onAction: ctrl.openAccountPage,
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
                  borderRadius: BorderRadius.circular(18),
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
                            borderRadius: BorderRadius.circular(13),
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
                                  fontSize: 11.5,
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
                                style: const TextStyle(fontSize: 13.5, fontWeight: FontWeight.w600),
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
                            child: const Text('仅观看', style: TextStyle(fontSize: 12.5)),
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
            style: TextStyle(fontSize: 12.5, height: 1.5, color: palette.textSecondary),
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
            child: Text(actionLabel, style: const TextStyle(fontSize: 13.5, fontWeight: FontWeight.w600)),
          ),
        ],
      ),
    );
  }
}

// ==================== TAB 3: 偏好设置 ====================

class _SettingsTab extends StatefulWidget {
  final VantaPalette palette;
  final VantaThemeController themeCtrl;
  final VantaController ctrl;
  final ValueChanged<String> onToast;

  const _SettingsTab({
    required this.palette,
    required this.themeCtrl,
    required this.ctrl,
    required this.onToast,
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
      padding: EdgeInsets.fromLTRB(
        18,
        MediaQuery.of(context).padding.top + 14,
        18,
             44,
      ),
      children: [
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

        // 账号与云同步卡片
        Container(
          padding: const EdgeInsets.all(16),
          decoration: BoxDecoration(
            color: p.card,
            borderRadius: BorderRadius.circular(18),
            border: Border.all(color: p.border),
          ),
          child: Row(
            children: [
              CircleAvatar(
                radius: 22,
                backgroundColor: p.accent,
                child: Text(
                  ctrl.loggedIn && ctrl.username.isNotEmpty
                      ? ctrl.username.substring(0, 1).toUpperCase()
                      : 'V',
                  style: const TextStyle(color: Colors.white, fontWeight: FontWeight.w700, fontSize: 16),
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      ctrl.loggedIn ? ctrl.username : '未登录 VANTA 账号',
                      style: TextStyle(fontSize: 15, fontWeight: FontWeight.w700, color: p.textPrimary),
                    ),
                    const SizedBox(height: 2),
                    Text(
                      ctrl.loggedIn ? 'UID ${ctrl.uid} · 云端节点已同步' : '登录以同步多端设备列表与免密访问',
                      style: TextStyle(fontSize: 12, color: p.textSecondary),
                    ),
                  ],
                ),
              ),
              ElevatedButton(
                onPressed: ctrl.openAccountPage,
                style: ElevatedButton.styleFrom(
                  backgroundColor: p.accentSoft,
                  foregroundColor: p.accent,
                  elevation: 0,
                  shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(11)),
                ),
                child: Text(ctrl.loggedIn ? '管理' : '登录'),
              ),
            ],
          ),
        ),

        const SizedBox(height: 14),

        // 中继网络设置卡片
        Container(
          padding: const EdgeInsets.all(16),
          decoration: BoxDecoration(
            color: p.card,
            borderRadius: BorderRadius.circular(18),
            border: Border.all(color: p.border),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text('中继服务器节点', style: TextStyle(fontSize: 14.5, fontWeight: FontWeight.w700, color: p.textPrimary)),
              const SizedBox(height: 4),
              Text('跨网穿透控制时通过 TLS 加密中继转发流量', style: TextStyle(fontSize: 12, color: p.textSecondary)),
              const SizedBox(height: 12),
              Row(
                children: [
                  Expanded(
                    flex: 3,
                    child: TextField(
                      controller: _hostCtrl,
                      style: TextStyle(fontSize: 13.5, fontFamily: 'monospace', color: p.textPrimary),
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
                      style: TextStyle(fontSize: 13.5, fontFamily: 'monospace', color: p.textPrimary),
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
                    shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(11)),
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
            borderRadius: BorderRadius.circular(18),
            border: Border.all(color: p.border),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text('视频解码与交互', style: TextStyle(fontSize: 14.5, fontWeight: FontWeight.w700, color: p.textPrimary)),
              const SizedBox(height: 14),
              Row(
                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                children: [
                  Text('首选视频编码器', style: TextStyle(fontSize: 13.5, color: p.textPrimary)),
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
                        Text('外观主题模式', style: TextStyle(fontSize: 13.5, color: p.textPrimary)),
                        Text(widget.themeCtrl.isDark ? '当前：高级石墨黑' : '当前：柔和冷白',
                            style: TextStyle(fontSize: 11.5, color: p.textSecondary)),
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
                        Text('会话结束后自动锁屏', style: TextStyle(fontSize: 13.5, color: p.textPrimary)),
                        Text('被控端断开连接时自动保护屏幕隐私',
                            style: TextStyle(fontSize: 11.5, color: p.textSecondary)),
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

        const SizedBox(height: 14),

        // 诊断与旧版入口
        Center(
          child: TextButton(
            onPressed: ctrl.openLegacyHome,
            child: Text(
              '切换至原生经典诊断界面 (v1.11)',
              style: TextStyle(fontSize: 12, color: p.textMuted),
            ),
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

  const _ProfileTab({
    required this.palette,
    required this.themeCtrl,
    required this.ctrl,
    required this.onToast,
  });

  void _copy(String text, String tip) {
    if (text.isEmpty || text == '—' || text == '------') {
      onToast('暂无可复制内容，请先登录或启动被控服务');
      return;
    }
    Clipboard.setData(ClipboardData(text: text));
    HapticFeedback.lightImpact();
    onToast(tip);
  }

  @override
  Widget build(BuildContext context) {
    final p = palette;
    final String initial = ctrl.loggedIn && ctrl.username.isNotEmpty
        ? ctrl.username.substring(0, 1).toUpperCase()
        : 'V';

    return ListView(
      padding: EdgeInsets.fromLTRB(
        18,
        MediaQuery.of(context).padding.top + 14,
        18,
        44,
      ),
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
                    onPressed: ctrl.openAccountPage,
                    style: OutlinedButton.styleFrom(
                      foregroundColor: p.accent,
                      side: BorderSide(color: p.accent.withOpacity(0.45)),
                      shape: RoundedRectangleBorder(
                        borderRadius: BorderRadius.circular(11),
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
                          fontSize: 12.5,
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

        // 本机信息卡
        Container(
          padding: const EdgeInsets.fromLTRB(18, 6, 18, 6),
          decoration: BoxDecoration(
            color: p.card,
            borderRadius: BorderRadius.circular(20),
            border: Border.all(color: p.border),
          ),
          child: Column(
            children: [
              _InfoRow(
                palette: p,
                icon: CupertinoIcons.device_phone_portrait,
                title: '设备识别码',
                value: ctrl.localDeviceId,
                mono: true,
                onTap: () => _copy(ctrl.localDeviceId, '设备识别码已复制'),
              ),
              Divider(height: 1, color: p.border),
              _InfoRow(
                palette: p,
                icon: CupertinoIcons.lock_shield,
                title: '连接验证码',
                value: ctrl.hostRunning ? ctrl.verifyCode : '未启动被控',
                mono: true,
                onTap: () => _copy(ctrl.verifyCode, '验证码已复制'),
                trailing: IconButton(
                  icon: Icon(CupertinoIcons.refresh,
                      size: 17, color: p.textMuted),
                  onPressed: () async {
                    await ctrl.refreshVerifyCode();
                    onToast('验证码已刷新');
                  },
                ),
              ),
              Divider(height: 1, color: p.border),
              Padding(
                padding: const EdgeInsets.symmetric(vertical: 10),
                child: Row(
                  children: [
                    Icon(CupertinoIcons.waveform_path_ecg,
                        size: 17, color: p.textMuted),
                    const SizedBox(width: 10),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            '本机被控服务',
                            style: TextStyle(
                              fontSize: 14,
                              fontWeight: FontWeight.w600,
                              color: p.textPrimary,
                            ),
                          ),
                          const SizedBox(height: 2),
                          Text(
                            ctrl.hostRunning
                                ? '运行中 · 对方凭验证码接入'
                                : '已关闭 · 无人能连接本机',
                            style: TextStyle(
                              fontSize: 11.5,
                              color: p.textSecondary,
                            ),
                          ),
                        ],
                      ),
                    ),
                    CupertinoSwitch(
                      value: ctrl.hostRunning,
                      activeColor: p.success,
                      onChanged: (_) async {
                        final bool ok = await ctrl.toggleHostService();
                        onToast(ok
                            ? (ctrl.hostRunning ? '被控服务已启动' : '被控服务已关闭')
                            : '请在弹出的页面中操作');
                      },
                    ),
                  ],
                ),
              ),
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
                value: '2.3.4',
                onTap: () => onToast('VANTA 安卓端 2.3.4'),
              ),
              Divider(height: 1, color: p.border),
              _LinkRow(
                palette: p,
                icon: CupertinoIcons.paintbrush,
                title: '外观',
                value: themeCtrl.isDark ? '深色' : '浅色',
                onTap: () => themeCtrl.toggle(),
              ),
              Divider(height: 1, color: p.border),
              _LinkRow(
                palette: p,
                icon: CupertinoIcons.square_stack_3d_up,
                title: '原生诊断界面',
                value: 'v1.11',
                onTap: ctrl.openLegacyHome,
              ),
            ],
          ),
        ),
      ],
    );
  }
}

/// 「我的」页里的信息行：标题 + 值，可点击复制。
class _InfoRow extends StatelessWidget {
  final VantaPalette palette;
  final IconData icon;
  final String title;
  final String value;
  final bool mono;
  final VoidCallback? onTap;
  final Widget? trailing;

  const _InfoRow({
    required this.palette,
    required this.icon,
    required this.title,
    required this.value,
    this.mono = false,
    this.onTap,
    this.trailing,
  });

  @override
  Widget build(BuildContext context) {
    final p = palette;
    return InkWell(
      onTap: onTap,
      child: Padding(
        padding: const EdgeInsets.symmetric(vertical: 10),
        child: Row(
          children: [
            Icon(icon, size: 17, color: p.textMuted),
            const SizedBox(width: 10),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    title,
                    style: TextStyle(
                      fontSize: 14,
                      fontWeight: FontWeight.w600,
                      color: p.textPrimary,
                    ),
                  ),
                  const SizedBox(height: 3),
                  Text(
                    value,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(
                      fontSize: 11.5,
                      fontFamily: mono ? 'monospace' : null,
                      color: p.textSecondary,
                    ),
                  ),
                ],
              ),
            ),
            if (trailing != null)
              trailing!
            else if (onTap != null)
              Icon(CupertinoIcons.doc_on_doc, size: 16, color: p.textMuted),
          ],
        ),
      ),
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
/// 页面柔光层：深色模式在底部铺两团冷色光、顶部一团淡光。
/// 底部玻璃靠它才"有东西可折射"，否则在纯黑底上只是一块灰板。
class _AmbientGlowPainter extends CustomPainter {
  final bool isDark;
  const _AmbientGlowPainter({required this.isDark});

  @override
  void paint(Canvas canvas, Size size) {
    final double w = size.width;
    final double h = size.height;

    void glow(Offset center, double radius, Color color) {
      final Rect rect = Rect.fromCircle(center: center, radius: radius);
      final Paint paint = Paint()
        ..shader = RadialGradient(
          colors: <Color>[color, color.withOpacity(0)],
          stops: const <double>[0.0, 1.0],
        ).createShader(rect);
      canvas.drawCircle(center, radius, paint);
    }

    if (isDark) {
      glow(Offset(w * 0.06, h * 1.08), w * 0.74,
          const Color(0xFF2E6BFF).withOpacity(0.26));
      glow(Offset(w * 1.02, h * 0.90), w * 0.64,
          const Color(0xFF7B67D8).withOpacity(0.20));
      glow(Offset(w * 0.46, -h * 0.05), w * 0.82,
          const Color(0xFF2A5BD8).withOpacity(0.11));
    } else {
      glow(Offset(w * 0.06, h * 1.08), w * 0.74,
          const Color(0xFF3E8BFF).withOpacity(0.17));
      glow(Offset(w * 1.02, h * 0.90), w * 0.64,
          const Color(0xFF8B7BE8).withOpacity(0.13));
    }
  }

  @override
  bool shouldRepaint(covariant _AmbientGlowPainter oldDelegate) =>
      oldDelegate.isDark != isDark;
}