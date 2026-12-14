import 'dart:async';

import 'package:flutter/cupertino.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'main.dart' show VantaController, VantaPalette, VantaThemeController;

/// 被控端页（2.4.4 起界面从原生 HostActivity 搬到这里）。
///
/// 服务本身、root 抓屏、日志、接收文件历史全在 Kotlin 侧（HostService / HostCore /
/// RootShell / FileHistory），Flutter 只负责画界面，通过 vanta/native 的 host* 方法读写。
/// 这样桌面端「我的设备 → 连接」拿到的验证码，和这里显示的永远是同一个。
class HostScreen extends StatefulWidget {
  final VantaThemeController themeCtrl;
  final VantaController ctrl;
  final ValueChanged<String> onToast;

  const HostScreen({
    super.key,
    required this.themeCtrl,
    required this.ctrl,
    required this.onToast,
  });

  @override
  State<HostScreen> createState() => _HostScreenState();
}

class _HostScreenState extends State<HostScreen> {
  static const MethodChannel _channel = MethodChannel('vanta/native');

  static const List<List<Object>> _ttlPresets = [
    ['永久（不设置有效期）', 0],
    ['5 分钟', 5],
    ['30 分钟', 30],
    ['1 小时', 60],
    ['8 小时', 480],
    ['24 小时', 1440],
  ];

  final TextEditingController _pinCtl = TextEditingController();
  final TextEditingController _portCtl = TextEditingController();
  final TextEditingController _relayHostCtl = TextEditingController();
  final TextEditingController _relayPortCtl = TextEditingController();
  final TextEditingController _deviceCtl = TextEditingController();
  final FocusNode _deviceFocus = FocusNode();

  Map<String, dynamic>? _st;
  Timer? _timer;
  bool _busy = false;
  bool _rootChecking = false;
  bool _formReady = false;

  String _mode = 'auto';
  bool _tls = true;
  bool _oneTime = false;
  bool _useHevc = false;
  bool _audio = true;
  int _ttl = 0;

  @override
  void initState() {
    super.initState();
    _pinCtl.addListener(() {
      if (mounted) setState(() {});
    });
    _load(initial: true);
    _timer = Timer.periodic(const Duration(seconds: 1), (_) => _load());
  }

  @override
  void dispose() {
    _timer?.cancel();
    _pinCtl.dispose();
    _portCtl.dispose();
    _relayHostCtl.dispose();
    _relayPortCtl.dispose();
    _deviceCtl.dispose();
    _deviceFocus.dispose();
    super.dispose();
  }

  /* ------------------------------ 数据 ------------------------------ */

  Future<void> _load({bool initial = false}) async {
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('hostState');
      if (!mounted) return;
      final st = raw == null ? <String, dynamic>{} : Map<String, dynamic>.from(raw);
      setState(() {
        _st = st;
        if (initial || !_formReady) _applyForm(st);
        // 服务在跑时设备码可能被「一次性码」换新，没在输入框里才跟着变
        if (!_deviceFocus.hasFocus) {
          final code = (st['deviceCode'] ?? '').toString();
          if (code.isNotEmpty && _deviceCtl.text != code) _deviceCtl.text = code;
        }
      });
    } catch (e) {
      if (!mounted) return;
      if (initial) setState(() => _st = const {});
    }
  }

  void _applyForm(Map<String, dynamic> st) {
    _formReady = true;
    _mode = (st['mode'] ?? 'auto').toString();
    if (_mode != 'lan' && _mode != 'relay') _mode = 'auto';
    _tls = st['tls'] != false;
    _oneTime = st['oneTime'] == true;
    _useHevc = st['useHevc'] == true;
    _audio = st['audioEnabled'] != false;
    _ttl = _int(st['pinTtlMin'], 0);
    _pinCtl.text = (st['customPin'] ?? '').toString();
    _portCtl.text = (st['port'] ?? 8899).toString();
    _relayHostCtl.text = (st['relayHost'] ?? '').toString();
    _relayPortCtl.text = (st['relayPort'] ?? 9000).toString();
    _deviceCtl.text = (st['deviceCode'] ?? '').toString();
  }

  int _int(Object? v, int def) {
    if (v is int) return v;
    if (v is num) return v.toInt();
    return int.tryParse(v?.toString() ?? '') ?? def;
  }

  Future<void> _call(String method, [Map<String, dynamic>? args]) async {
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(method, args);
      if (!mounted) return;
      if (raw == null) return;
      final r = Map<String, dynamic>.from(raw);
      if (r['ok'] == false) {
        _toast((r['err'] ?? '操作失败').toString());
        return;
      }
      setState(() => _st = r);
    } catch (e) {
      _toast(e is PlatformException ? (e.message ?? e.code) : '操作失败');
    }
  }

  /// 表单里改一下存一下；批量字段用 replace=false 只传变化的键。
  void _save() {
    _call('hostSave', {
      'mode': _mode,
      'port': int.tryParse(_portCtl.text.trim()) ?? 8899,
      'relayHost': _relayHostCtl.text.trim(),
      'relayPort': int.tryParse(_relayPortCtl.text.trim()) ?? 9000,
      'deviceCode': _deviceCtl.text.trim(),
      'tls': _tls,
      'oneTime': _oneTime,
      'useHevc': _useHevc,
      'audioEnabled': _audio,
      'customPin': _pinCtl.text.trim(),
      'ttlMin': _ttl,
    });
  }

  Future<void> _toggleService() async {
    if (_busy) return;
    final running = _st?['running'] == true;
    HapticFeedback.mediumImpact();
    if (running) {
      setState(() => _busy = true);
      await _call('hostStop');
      if (!mounted) return;
      setState(() => _busy = false);
      _toast('已停止被控服务');
      widget.ctrl.syncNativeState();
      return;
    }
    setState(() => _busy = true);
    final raw = await _invoke('hostStart', {
      'mode': _mode,
      'port': int.tryParse(_portCtl.text.trim()) ?? 8899,
      'relayHost': _relayHostCtl.text.trim(),
      'relayPort': int.tryParse(_relayPortCtl.text.trim()) ?? 9000,
      'deviceCode': _deviceCtl.text.trim(),
      'tls': _tls,
      'oneTime': _oneTime,
      'useHevc': _useHevc,
      'audioEnabled': _audio,
      'customPin': _pinCtl.text.trim(),
      'ttlMin': _ttl,
    });
    if (!mounted) return;
    setState(() => _busy = false);
    if (raw == null) {
      _toast('启动失败');
      return;
    }
    if (raw['ok'] == false) {
      _toast((raw['err'] ?? '启动失败').toString());
      return;
    }
    setState(() => _st = raw);
    _toast('被控服务已启动');
    widget.ctrl.syncNativeState();
  }

  Future<Map<String, dynamic>?> _invoke(String method, [Map<String, dynamic>? args]) async {
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(method, args);
      if (raw == null) return null;
      return Map<String, dynamic>.from(raw);
    } catch (_) {
      return null;
    }
  }

  Future<void> _openAccessibility() async {
    HapticFeedback.lightImpact();
    await _channel.invokeMethod<bool>('hostOpenAccessibility');
    _toast('在系统设置里打开「VANTA 免 root 控制」，返回后自动刷新');
    await Future<void>.delayed(const Duration(seconds: 2));
    if (mounted) await _load();
  }

  Future<void> _requestProjection() async {
    HapticFeedback.lightImpact();
    await _channel.invokeMethod<bool>('hostRequestProjection');
    _toast('请在系统弹窗里选择「立即开始」');
    await Future<void>.delayed(const Duration(milliseconds: 1800));
    if (mounted) await _load();
  }

  Future<void> _recheckRoot() async {
    if (_rootChecking) return;
    setState(() => _rootChecking = true);
    final r = await _invoke('hostRecheckRoot');
    if (!mounted) return;
    setState(() => _rootChecking = false);
    final ok = r?['rootOk'] == true;
    if (ok) {
      _toast('已获得 root 权限');
      await _load(initial: true);
    } else {
      _toast('仍未获得 root 权限');
    }
  }

  Future<void> _renewPin() async {
    HapticFeedback.lightImpact();
    await _call('hostRenew');
    _toast('PIN 已重新生效');
  }

  void _toast(String msg) {
    if (!mounted) return;
    widget.onToast(msg);
  }

  void _copy(String text, String tip) {
    if (text.trim().isEmpty || text == '—') return;
    Clipboard.setData(ClipboardData(text: text));
    HapticFeedback.selectionClick();
    _toast(tip);
  }

  /* ------------------------------ 界面 ------------------------------ */

  @override
  Widget build(BuildContext context) {
    return AnimatedBuilder(
      animation: Listenable.merge([widget.themeCtrl, widget.ctrl]),
      builder: (context, _) {
        final p = VantaPalette(widget.themeCtrl.isDark);
        final st = _st;
        // 免 root 模式（无障碍 + 投屏授权）不再用 root 挡住整页
    const gated = false;
        return Scaffold(
          backgroundColor: p.bg,
          body: Column(
            children: [
              _navBar(p, st),
              Expanded(
                child: st == null
                    ? Center(child: CupertinoActivityIndicator(radius: 12, color: p.textMuted))
                    : (gated ? _rootGate(p) : _body(p, st)),
              ),
              if (st != null && !gated) _bottomBar(p, st),
            ],
          ),
        );
      },
    );
  }

  Widget _navBar(VantaPalette p, Map<String, dynamic>? st) {
    final running = st?['running'] == true;
    final busyClient = st?['clientConnected'] == true;
    final dot = busyClient ? p.success : (running ? p.accent : p.textMuted);
    return Container(
      padding: EdgeInsets.only(top: MediaQuery.of(context).padding.top),
      decoration: BoxDecoration(
        color: p.bg,
        border: Border(bottom: BorderSide(color: p.border, width: 0.5)),
      ),
      child: SizedBox(
        height: 48,
        child: Row(
          children: [
            CupertinoButton(
              padding: const EdgeInsets.only(left: 6, right: 6),
              pressedOpacity: 0.4,
              onPressed: () => Navigator.pop(context),
              child: Icon(CupertinoIcons.chevron_back, size: 22, color: p.textPrimary),
            ),
            Expanded(
              child: Text(
                '被控端',
                textAlign: TextAlign.center,
                style: TextStyle(
                  fontSize: 17,
                  fontWeight: FontWeight.w700,
                  color: p.textPrimary,
                ),
              ),
            ),
            Padding(
              padding: const EdgeInsets.only(right: 16),
              child: Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Container(
                    width: 7,
                    height: 7,
                    decoration: BoxDecoration(color: dot, shape: BoxShape.circle),
                  ),
                  const SizedBox(width: 5),
                  Text(
                    busyClient
                        ? '被控制中'
                        : (running ? '运行中' : '未启动'),
                    style: TextStyle(fontSize: 12, color: p.textSecondary),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _body(VantaPalette p, Map<String, dynamic> st) {
    final running = st['running'] == true;
    final pin = (st['pin'] ?? '------').toString();
    final expired = st['pinExpired'] == true;
    return ListView(
      padding: const EdgeInsets.fromLTRB(18, 14, 18, 24),
      children: [
        _pinCard(p, st, pin, expired),
        const SizedBox(height: 12),
        _statusCard(p, st, running),
        const SizedBox(height: 12),
        _rootlessCard(p, st),
        const SizedBox(height: 12),
        _modeCard(p, st),
        const SizedBox(height: 12),
        _securityCard(p, st),
        const SizedBox(height: 12),
        _videoCard(p),
        const SizedBox(height: 12),
        _logCard(p, st),
        const SizedBox(height: 12),
        _fileCard(p, st),
        const SizedBox(height: 16),
        Text(
          '首次启动会弹 root 授权，请选择「允许」并勾选记住。\n'
          '服务运行期间可锁屏/切后台，通知栏常驻显示是否正在被控制。',
          style: TextStyle(fontSize: 11.5, color: p.textMuted, height: 1.5),
        ),
      ],
    );
  }

  /* ---------------- PIN ---------------- */

  Widget _pinCard(VantaPalette p, Map<String, dynamic> st, String pin, bool expired) {
    final remain = _remainText(st);
    return GestureDetector(
      onTap: () {
        if (expired) {
          _renewPin();
        } else {
          _copy(pin, 'PIN 已复制');
        }
      },
      child: Container(
        padding: const EdgeInsets.fromLTRB(18, 16, 18, 14),
        decoration: BoxDecoration(
          color: p.card,
          borderRadius: BorderRadius.circular(20),
          border: Border.all(color: p.border),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Row(
              children: [
                Text(
                  '命令 PIN',
                  style: TextStyle(fontSize: 12, color: p.textMuted, letterSpacing: 0.4),
                ),
                const Spacer(),
                Text(
                  expired ? '已过期 · 点按重新生效' : '点按复制',
                  style: TextStyle(fontSize: 11.5, color: expired ? p.danger : p.textMuted),
                ),
              ],
            ),
            const SizedBox(height: 6),
            Text(
              pin,
              textAlign: TextAlign.center,
              style: TextStyle(
                fontSize: 38,
                height: 1.15,
                letterSpacing: 9,
                fontFamily: 'monospace',
                fontWeight: FontWeight.w700,
                color: expired ? p.danger : p.accent,
              ),
            ),
            const SizedBox(height: 2),
            Text(
              remain,
              textAlign: TextAlign.center,
              style: TextStyle(
                fontSize: 12,
                color: expired ? p.danger : p.textSecondary,
              ),
            ),
            if (st['pinFromAccount'] == true) ...[
              const SizedBox(height: 6),
              Text(
                '该 PIN 由账号验证码下发，桌面端「我的设备」可以直接连',
                textAlign: TextAlign.center,
                style: TextStyle(fontSize: 10.5, color: p.textMuted),
              ),
            ],
          ],
        ),
      ),
    );
  }

  String _remainText(Map<String, dynamic> st) {
    if (st['pinExpired'] == true) return 'PIN 已失效，点一下重新生效';
    final ttl = _int(st['pinTtlMin'], 0);
    if (ttl <= 0) return '无有效期限制';
    final expiresAt = _int(st['pinExpiresAt'], 0);
    if (st['running'] == true && expiresAt > 0) {
      final left = expiresAt - DateTime.now().millisecondsSinceEpoch;
      if (left <= 0) return 'PIN 已失效，点一下重新生效';
      final m = left ~/ 60000;
      final s = (left % 60000) ~/ 1000;
      return '剩余 $m:${s.toString().padLeft(2, '0')} · 到时自动更换新 PIN';
    }
    return '$ttl 分钟后过期（启动后生效）';
  }

  /* ---------------- 状态 ---------------- */

  Widget _statusCard(VantaPalette p, Map<String, dynamic> st, bool running) {
    final clientConnected = st['clientConnected'] == true;
    final stateText = clientConnected
        ? '正在被控制'
        : (running
            ? (_mode == 'lan'
                ? '运行中 · 等待连接'
                : (_mode == 'relay' ? '已登记中继 · 等待接入' : '运行中 · 局域网 + 中继都在等'))
            : '未启动');
    final stateColor = clientConnected ? p.success : (running ? p.accent : p.textMuted);
    return _card(
      p,
      children: [
        _cardTitle('本机状态', p),
        _kv('状态', stateText, p, valueColor: stateColor),
        _divider(p),
        _kv('本机地址', (st['addr'] ?? '—').toString(), p, mono: true),
        _divider(p),
        _kv('传输方式', (st['modeText'] ?? '—').toString(), p),
        _divider(p),
        _kv(
          'root 权限',
          st['rootOk'] == true ? '已获得' : (st['rootChecked'] == true ? '未获得' : '检测中…'),
          p,
          valueColor: st['rootOk'] == true ? p.success : p.danger,
        ),
        _divider(p),
        _switchRow(
          p,
          '允许控制端收听本机声音',
          '采集 REMOTE_SUBMIX，需要 root',
          _audio,
          (v) {
            HapticFeedback.selectionClick();
            setState(() => _audio = v);
            _save();
          },
        ),
      ],
    );
  }

  /* ---------------- 网络与端口（传输方式的选择 2.4.11 起搬到了首页） ---------------- */

  Widget _modeCard(VantaPalette p, Map<String, dynamic> st) {
    final showLan = _mode != 'relay';
    final showRelay = _mode != 'lan';
    final fp = (st['fingerprint'] ?? '').toString();
    return _card(
      p,
      children: [
        _cardTitle('网络与端口', p),
        const SizedBox(height: 6),
        Text(
          '传输方式改在首页「允许控制本机」卡片里选择，当前：${(st['modeText'] ?? '—').toString()}',
          style: TextStyle(fontSize: 10.5, color: p.textMuted, height: 1.5),
        ),
        if (showLan) ...[
          const SizedBox(height: 14),
          _fieldLabel('监听端口', p),
          _field(_portCtl, '8899', p, number: true),
        ],
        if (showRelay) ...[
          const SizedBox(height: 14),
          _fieldLabel('中继地址（默认与账号服务同一台机器）', p),
          _field(_relayHostCtl, 'relay.example.com', p),
          const SizedBox(height: 10),
          _fieldLabel('中继端口', p),
          _field(_relayPortCtl, '9000', p, number: true),
          const SizedBox(height: 10),
          _fieldLabel('设备码（控制端填同样的码）', p),
          _field(_deviceCtl, '6 位数字', p, focus: _deviceFocus),
          const SizedBox(height: 6),
          _switchRow(
            p,
            '一次性设备码',
            '连接成功一次就自动换新码，控制端每次要看屏上的新码',
            _oneTime,
            (v) {
              HapticFeedback.selectionClick();
              setState(() => _oneTime = v);
              _save();
            },
            compact: true,
          ),
          _switchRow(
            p,
            '使用 TLS 加密',
            '建议开启；首次连接会自动记住中继证书指纹',
            _tls,
            (v) {
              HapticFeedback.selectionClick();
              setState(() => _tls = v);
              _save();
            },
            compact: true,
          ),
          const SizedBox(height: 4),
          Text(
            fp.isEmpty ? '尚未记录中继证书指纹（首次连接自动记住）' : '证书指纹\n$fp',
            style: TextStyle(
              fontSize: 10.5,
              fontFamily: 'monospace',
              color: p.textMuted,
              height: 1.45,
            ),
          ),
          if (fp.isNotEmpty)
            Align(
              alignment: Alignment.centerLeft,
              child: CupertinoButton(
                padding: const EdgeInsets.only(top: 6, bottom: 0, left: 0, right: 0),
                onPressed: () async {
                  await _call('hostClearFingerprint');
                  _toast('已清除记住的证书指纹');
                },
                child: Text(
                  '清除已记住的中继证书指纹',
                  style: TextStyle(fontSize: 12, color: p.accent),
                ),
              ),
            ),
        ],
      ],
    );
  }

  /* ---------------- PIN 与安全 ---------------- */

  Widget _securityCard(VantaPalette p, Map<String, dynamic> st) {
    final ttlLabel = _ttlLabelFor(_ttl, st);
    return _card(
      p,
      children: [
        _cardTitle('PIN 与安全', p),
        const SizedBox(height: 12),
        Row(
          children: [
            Expanded(child: _fieldLabel('自定义 PIN', p)),
            CupertinoButton(
              padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 2),
              onPressed: () async {
                HapticFeedback.selectionClick();
                await _call('hostNewPin');
                if (!mounted) return;
                setState(() => _pinCtl.text = '');
                _toast(_st?['pinFromAccount'] == true
                    ? 'PIN 由账号验证码决定，可在「账号」页刷新'
                    : '已改为随机 PIN');
              },
              child: Text('随机', style: TextStyle(fontSize: 12.5, color: p.accent)),
            ),
          ],
        ),
        _field(_pinCtl, '留空 = 每次启动随机生成', p, number: true, maxLen: 8),
        const SizedBox(height: 6),
        Text(
          _pinCtl.text.trim().isEmpty
              ? '来源：随机生成（更安全）'
              : '来源：自定义 PIN（固定不变）· 改回「随机」更安全',
          style: TextStyle(
            fontSize: 11,
            color: _pinCtl.text.trim().isEmpty ? p.textMuted : const Color(0xFFE0A030),
          ),
        ),
        _divider(p),
        GestureDetector(
          behavior: HitTestBehavior.opaque,
          onTap: _pickTtl,
          child: Padding(
            padding: const EdgeInsets.symmetric(vertical: 12),
            child: Row(
              children: [
                Expanded(
                  child: Text('PIN 有效期', style: TextStyle(fontSize: 13.5, color: p.textPrimary)),
                ),
                Text(ttlLabel, style: TextStyle(fontSize: 12.5, color: p.accent)),
                const SizedBox(width: 4),
                Icon(CupertinoIcons.chevron_forward, size: 13, color: p.textMuted),
              ],
            ),
          ),
        ),
      ],
    );
  }

  String _ttlLabelFor(int ttl, Map<String, dynamic> st) {
    if (st['pinExpired'] == true) return '已过期';
    if (ttl <= 0) return '永久';
    final expiresAt = _int(st['pinExpiresAt'], 0);
    if (st['running'] == true && expiresAt > 0) {
      var left = expiresAt - DateTime.now().millisecondsSinceEpoch;
      if (left < 0) left = 0;
      final m = left ~/ 60000;
      final s = (left % 60000) ~/ 1000;
      return '剩余 $m:${s.toString().padLeft(2, '0')}';
    }
    return '$ttl 分钟（启动后生效）';
  }

  Future<void> _pickTtl() async {
    final p = VantaPalette(widget.themeCtrl.isDark);
    HapticFeedback.selectionClick();
    final picked = await showCupertinoModalPopup<int>(
      context: context,
      builder: (ctx) => CupertinoActionSheet(
        title: const Text('PIN 有效期', style: TextStyle(fontSize: 15)),
        message: Text(
          '到期后 PIN 自动失效，需要点一下 PIN 重新生效',
          style: TextStyle(fontSize: 12, color: p.textSecondary),
        ),
        actions: [
          for (final preset in _ttlPresets)
            CupertinoActionSheetAction(
              onPressed: () => Navigator.pop(ctx, preset[1] as int),
              child: Text(
                (preset[1] as int) == _ttl ? '✓ ${preset[0]}' : preset[0].toString(),
                style: TextStyle(
                  fontSize: 15,
                  fontWeight: (preset[1] as int) == _ttl ? FontWeight.w700 : FontWeight.w400,
                  color: p.accent,
                ),
              ),
            ),
        ],
        cancelButton: CupertinoActionSheetAction(
          onPressed: () => Navigator.pop(ctx),
          child: const Text('取消'),
        ),
      ),
    );
    if (picked == null || !mounted) return;
    setState(() => _ttl = picked);
    await _call('hostSave', {'ttlMin': picked});
    if (!mounted) return;
    if (_st?['running'] == true) {
      _toast('已保存，重启被控服务后按新有效期生效');
    }
  }

  /* ---------------- 画面 ---------------- */

  Widget _videoCard(VantaPalette p) {
    return _card(
      p,
      children: [
        _cardTitle('画面', p),
        _switchRow(
          p,
          'H.265 编码',
          '更省带宽，需要 root；没有 H.265 编码器的机型会自动回退 H.264',
          _useHevc,
          (v) {
            HapticFeedback.selectionClick();
            setState(() => _useHevc = v);
            _save();
          },
          compact: true,
        ),
      ],
    );
  }

  /* ---------------- 日志 ---------------- */

  Widget _logCard(VantaPalette p, Map<String, dynamic> st) {
    final log = (st['log'] ?? '').toString().trim();
    return _card(
      p,
      children: [
        _cardTitle('运行日志', p),
        const SizedBox(height: 10),
        Container(
          height: 150,
          width: double.infinity,
          padding: const EdgeInsets.all(12),
          decoration: BoxDecoration(
            color: p.isDark ? const Color(0xFF0B0C0F) : const Color(0xFF1B1D22),
            borderRadius: BorderRadius.circular(14),
          ),
          child: SingleChildScrollView(
            child: Text(
              log.isEmpty ? '暂无日志 · 启动服务后这里会打印连接、编码、中继状态' : log,
              style: const TextStyle(
                fontSize: 10.5,
                height: 1.5,
                fontFamily: 'monospace',
                color: Color(0xFF9EA4B0),
              ),
            ),
          ),
        ),
      ],
    );
  }

  /* ---------------- 接收文件 ---------------- */

  Widget _fileCard(VantaPalette p, Map<String, dynamic> st) {
    final files = (st['files'] as List?) ?? const [];
    return _card(
      p,
      children: [
        Row(
          children: [
            Expanded(child: _cardTitle('最近接收的文件', p)),
            if (files.isNotEmpty)
              CupertinoButton(
                padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
                onPressed: () async {
                  await _call('hostClearFiles');
                  _toast('已清空接收记录');
                },
                child: Text('清空', style: TextStyle(fontSize: 12.5, color: p.textSecondary)),
              ),
          ],
        ),
        if (files.isEmpty)
          Padding(
            padding: const EdgeInsets.only(top: 8),
            child: Text(
              '还没有收到文件 · 控制端「更多 → 发送文件」可推送',
              style: TextStyle(fontSize: 12.5, color: p.textMuted),
            ),
          )
        else
          for (var i = 0; i < files.length; i++) ...[
            if (i > 0) _divider(p),
            _fileRow(p, Map<String, dynamic>.from(files[i] as Map)),
          ],
      ],
    );
  }

  Widget _fileRow(VantaPalette p, Map<String, dynamic> f) {
    final path = (f['path'] ?? '').toString();
    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTap: () => _copy(path, '已复制文件路径'),
      child: Padding(
        padding: const EdgeInsets.symmetric(vertical: 10),
        child: Row(
          children: [
            Icon(CupertinoIcons.doc, size: 18, color: p.textSecondary),
            const SizedBox(width: 10),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    (f['name'] ?? '').toString(),
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(fontSize: 13.5, color: p.textPrimary),
                  ),
                  const SizedBox(height: 2),
                  Text(
                    '${f['sizeText'] ?? ''} · 点按复制路径',
                    style: TextStyle(fontSize: 10.5, color: p.textMuted),
                  ),
                ],
              ),
            ),
            Text(
              _whenText(_int(f['at'], 0)),
              style: TextStyle(fontSize: 10.5, color: p.textMuted),
            ),
          ],
        ),
      ),
    );
  }

  String _whenText(int ms) {
    if (ms <= 0) return '';
    final d = DateTime.fromMillisecondsSinceEpoch(ms);
    final now = DateTime.now();
    final sameDay = d.year == now.year && d.month == now.month && d.day == now.day;
    final hh = d.hour.toString().padLeft(2, '0');
    final mm = d.minute.toString().padLeft(2, '0');
    return sameDay ? '$hh:$mm' : '${d.month}/${d.day} $hh:$mm';
  }

  /* ---------------- 底部按钮 ---------------- */

  Widget _bottomBar(VantaPalette p, Map<String, dynamic> st) {
    final running = st['running'] == true;
    return Container(
      padding: EdgeInsets.only(top: 10, bottom: MediaQuery.of(context).padding.bottom + 14),
      decoration: BoxDecoration(
        color: p.bg,
        border: Border(top: BorderSide(color: p.border, width: 0.5)),
      ),
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 18),
        child: SizedBox(
          height: 50,
          child: CupertinoButton(
            padding: EdgeInsets.zero,
            pressedOpacity: 0.75,
            onPressed: _busy ? null : _toggleService,
            child: Container(
              decoration: BoxDecoration(
                color: running ? p.danger.withOpacity(0.14) : p.accent,
                borderRadius: BorderRadius.circular(16),
                border: running ? Border.all(color: p.danger.withOpacity(0.5)) : null,
              ),
              alignment: Alignment.center,
              child: _busy
                  ? CupertinoActivityIndicator(radius: 9, color: running ? p.danger : Colors.white)
                  : Text(
                      running ? '停止被控服务' : '启动被控服务',
                      style: TextStyle(
                        fontSize: 15.5,
                        fontWeight: FontWeight.w700,
                        color: running ? p.danger : Colors.white,
                      ),
                    ),
            ),
          ),
        ),
      ),
    );
  }

  /* ---------------- root 门禁 ---------------- */

  Widget _rootGate(VantaPalette p) {
    return SingleChildScrollView(
      padding: const EdgeInsets.fromLTRB(26, 60, 26, 26),
      child: Column(
        children: [
          Container(
            width: 68,
            height: 68,
            decoration: BoxDecoration(
              color: p.accentSoft,
              shape: BoxShape.circle,
            ),
            child: Icon(CupertinoIcons.lock_shield, size: 30, color: p.accent),
          ),
          const SizedBox(height: 20),
          Text(
            '需要 root 权限',
            style: TextStyle(fontSize: 24, fontWeight: FontWeight.w800, color: p.textPrimary),
          ),
          const SizedBox(height: 12),
          Text(
            '这台手机没拿到 root，被控端用不了。\n'
            '抓屏编码、触摸注入、虚拟屏（H.265）、系统声音、读取本机文件，全都依赖 root。\n\n'
            '请在被控手机上允许 VANTA 的 root 请求（KernelSU / Magisk 弹窗点「允许」），'
            '然后点下面的按钮重新检测。',
            textAlign: TextAlign.center,
            style: TextStyle(fontSize: 13, height: 1.65, color: p.textSecondary),
          ),
          const SizedBox(height: 26),
          SizedBox(
            width: double.infinity,
            height: 50,
            child: CupertinoButton(
              padding: EdgeInsets.zero,
              color: p.accent,
              borderRadius: BorderRadius.circular(16),
              onPressed: _rootChecking ? null : _recheckRoot,
              child: _rootChecking
                  ? const CupertinoActivityIndicator(radius: 9, color: Colors.white)
                  : const Text(
                      '重新检测 root',
                      style: TextStyle(fontSize: 15.5, fontWeight: FontWeight.w700, color: Colors.white),
                    ),
            ),
          ),
          const SizedBox(height: 10),
          SizedBox(
            width: double.infinity,
            height: 46,
            child: CupertinoButton(
              padding: EdgeInsets.zero,
              onPressed: () => Navigator.pop(context),
              child: Text('返回首页', style: TextStyle(fontSize: 14, color: p.textSecondary)),
            ),
          ),
        ],
      ),
    );
  }

  /* ---------------- 小组件 ---------------- */

  /// 免 root 控制卡片：无障碍负责输入注入，投屏授权负责画面采集。
  Widget _rootlessCard(VantaPalette p, Map<String, dynamic> st) {
    final rootOk = st['rootOk'] == true;
    final accOn = st['accEnabled'] == true;
    final accConn = st['accConnected'] == true;
    final projOn = st['projectionReady'] == true;
    final inject = (st['injectMode'] ?? '未就绪').toString();
    final capture = (st['captureMode'] ?? '').toString();
    return _card(p, children: [
      Row(
        children: [
          _cardTitle('免 root 控制', p),
          const Spacer(),
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
            decoration: BoxDecoration(
              color: rootOk || (accOn && projOn) ? p.accentSoft : p.cardElevated,
              borderRadius: BorderRadius.circular(8),
            ),
            child: Text(
              rootOk ? 'root 可用' : (accOn && projOn ? '已就绪' : '未就绪'),
              style: TextStyle(
                fontSize: 11,
                fontWeight: FontWeight.w600,
                color: rootOk || (accOn && projOn) ? p.accent : p.textMuted,
              ),
            ),
          ),
        ],
      ),
      const SizedBox(height: 4),
      _kv('输入注入', accConn ? inject : (accOn ? '无障碍待连接' : inject), p,
          valueColor: accConn || rootOk ? p.success : p.danger),
      _kv('画面采集', capture.isEmpty ? (projOn ? '投屏授权已就绪' : '未授权') : capture, p,
          valueColor: rootOk || projOn ? p.success : p.danger),
      if (!rootOk) ...[
        const SizedBox(height: 4),
        Text(
          '没 root 也能被控：开启无障碍服务（模拟触摸/按键）+ 允许投屏（采集画面）。'
          '两项各开一次，之后每次连接都走它们，不需要 ADB。',
          style: TextStyle(fontSize: 11.5, color: p.textMuted, height: 1.5),
        ),
      ],
      const SizedBox(height: 10),
      Row(
        children: [
          Expanded(
            child: _miniBtn(
              p,
              accOn ? (accConn ? '无障碍已开启' : '等待系统连接') : '开启无障碍服务',
              accOn,
              _openAccessibility,
            ),
          ),
          const SizedBox(width: 10),
          Expanded(
            child: _miniBtn(
              p,
              projOn ? '已授权投屏' : '允许投屏',
              projOn,
              _requestProjection,
            ),
          ),
        ],
      ),
    ]);
  }

  Widget _miniBtn(VantaPalette p, String text, bool done, VoidCallback onTap) {
    return SizedBox(
      height: 40,
      child: CupertinoButton(
        padding: EdgeInsets.zero,
        color: p.cardElevated,
        borderRadius: BorderRadius.circular(12),
        onPressed: onTap,
        child: Row(
          mainAxisAlignment: MainAxisAlignment.center,
          children: [
            Icon(
              done ? CupertinoIcons.check_mark_circled_solid : CupertinoIcons.arrow_right_circle,
              size: 15,
              color: done ? p.success : p.accent,
            ),
            const SizedBox(width: 6),
            Text(
              text,
              style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w600, color: p.textPrimary),
            ),
          ],
        ),
      ),
    );
  }

  Widget _card(VantaPalette p, {required List<Widget> children}) {
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.fromLTRB(18, 16, 18, 14),
      decoration: BoxDecoration(
        color: p.card,
        borderRadius: BorderRadius.circular(20),
        border: Border.all(color: p.border),
      ),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: children),
    );
  }

  Widget _cardTitle(String t, VantaPalette p) {
    return Text(
      t,
      style: TextStyle(fontSize: 14.5, fontWeight: FontWeight.w700, color: p.textPrimary),
    );
  }

  Widget _kv(String k, String v, VantaPalette p, {Color? valueColor, bool mono = false}) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 11),
      child: Row(
        children: [
          Text(k, style: TextStyle(fontSize: 13.5, color: p.textSecondary)),
          const Spacer(),
          Flexible(
            child: Text(
              v,
              textAlign: TextAlign.right,
              overflow: TextOverflow.ellipsis,
              style: TextStyle(
                fontSize: mono ? 12.5 : 13.5,
                fontFamily: mono ? 'monospace' : null,
                fontWeight: FontWeight.w600,
                color: valueColor ?? p.textPrimary,
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _divider(VantaPalette p) {
    return Container(height: 0.5, color: p.border);
  }

  Widget _fieldLabel(String t, VantaPalette p) {
    return Padding(
      padding: const EdgeInsets.only(left: 2, bottom: 6),
      child: Text(t, style: TextStyle(fontSize: 11.5, color: p.textMuted)),
    );
  }

  Widget _field(
    TextEditingController c,
    String hint,
    VantaPalette p, {
    bool number = false,
    int maxLen = 24,
    FocusNode? focus,
  }) {
    return CupertinoTextField(
      controller: c,
      focusNode: focus,
      keyboardType: number ? TextInputType.number : TextInputType.text,
      inputFormatters: [
        if (number) FilteringTextInputFormatter.digitsOnly,
        LengthLimitingTextInputFormatter(maxLen),
      ],
      placeholder: hint,
      placeholderStyle: TextStyle(fontSize: 13.5, color: p.textMuted),
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
      style: TextStyle(fontSize: 13.5, color: p.textPrimary),
      cursorColor: p.accent,
      decoration: BoxDecoration(
        color: p.cardElevated,
        borderRadius: BorderRadius.circular(14),
      ),
      onSubmitted: (_) => _save(),
      onEditingComplete: _save,
    );
  }

  Widget _switchRow(
    VantaPalette p,
    String title,
    String sub,
    bool value,
    ValueChanged<bool> onChanged, {
    bool compact = false,
  }) {
    return Padding(
      padding: EdgeInsets.symmetric(vertical: compact ? 9 : 8),
      child: Row(
        children: [
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(title, style: TextStyle(fontSize: 13.5, color: p.textPrimary)),
                const SizedBox(height: 2),
                Text(sub, style: TextStyle(fontSize: 10.5, color: p.textMuted, height: 1.4)),
              ],
            ),
          ),
          const SizedBox(width: 12),
          CupertinoSwitch(
            value: value,
            activeColor: p.accent,
            onChanged: onChanged,
          ),
        ],
      ),
    );
  }
}