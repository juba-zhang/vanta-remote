import 'package:flutter/cupertino.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'ui/adaptive.dart';
import 'design/vanta_tokens.dart';

import 'main.dart' show VantaController, VantaPalette, VantaThemeController;

/// 账号页（2.4.3 起界面从原生 AccountActivity 搬到这里）。
///
/// 网络、token、验证码仍然只在 Kotlin 侧（AccountClient / AccountStore），
/// Flutter 只负责画界面，通过 vanta/native 的 account* 方法读写 —— 两边共用一份
/// token，避免出现「Flutter 登录了、被控服务还不知道」这种状态分裂。
class AccountScreen extends StatefulWidget {
  final VantaThemeController themeCtrl;
  final VantaController ctrl;
  final ValueChanged<String> onToast;

  const AccountScreen({
    super.key,
    required this.themeCtrl,
    required this.ctrl,
    required this.onToast,
  });

  @override
  State<AccountScreen> createState() => _AccountScreenState();
}

class _AccountScreenState extends State<AccountScreen> {
  static const MethodChannel _channel = MethodChannel('vanta/native');

  final TextEditingController _user = TextEditingController();
  final TextEditingController _pass = TextEditingController();

  Map<String, dynamic>? _state;
  List<Map<String, dynamic>> _devices = [];
  bool _busy = false;
  bool _devicesLoading = false;
  String _err = '';
  int _mode = 0; // 0 = 登录, 1 = 注册

  @override
  void initState() {
    super.initState();
    _load();
  }

  @override
  void dispose() {
    _user.dispose();
    _pass.dispose();
    super.dispose();
  }

  /* ------------------------------ 数据 ------------------------------ */

  Future<void> _load() async {
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('accountState');
      if (!mounted) return;
      final st = raw == null ? <String, dynamic>{} : Map<String, dynamic>.from(raw);
      setState(() {
        _state = st;
        if (_user.text.isEmpty && (st['username'] ?? '').toString().isNotEmpty) {
          _user.text = st['username'].toString();
        }
      });
      if (st['loggedIn'] == true) await _loadDevices();
    } catch (e) {
      if (!mounted) return;
      setState(() => _err = e.toString());
    }
  }

  Future<void> _loadDevices() async {
    setState(() => _devicesLoading = true);
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('accountDevices');
      if (!mounted) return;
      final list = (raw?['devices'] as List?) ?? const [];
      setState(() {
        _devices = list
            .whereType<Map>()
            .map((e) => Map<String, dynamic>.from(e))
            .toList();
      });
    } catch (_) {
      // 离线时保留上一次的列表
    } finally {
      if (mounted) setState(() => _devicesLoading = false);
    }
  }

  Future<void> _submit() async {
    if (_busy) return;
    final u = _user.text.trim();
    final pwd = _pass.text;
    if (u.isEmpty) {
      setState(() => _err = '请填用户名');
      return;
    }
    if (pwd.length < 6) {
      setState(() => _err = '密码至少 6 位');
      return;
    }
    FocusScope.of(context).unfocus();
    setState(() {
      _busy = true;
      _err = '';
    });
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('accountSubmit', {
        'username': u,
        'password': pwd,
        'register': _mode == 1,
      });
      final ok = raw?['ok'] == true;
      if (!mounted) return;
      if (!ok) {
        setState(() => _err = (raw?['err'] ?? '登录失败').toString());
        return;
      }
      _pass.clear();
      HapticFeedback.mediumImpact();
      widget.onToast(_mode == 1 ? '注册成功，已登录' : '已登录');
      await widget.ctrl.syncNativeState();
      await _load();
    } catch (e) {
      if (mounted) setState(() => _err = e.toString());
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _logout() async {
    final yes = await _confirm('退出登录', '退出后本机会停止被控服务，设备列表不再同步。', '退出');
    if (!yes) return;
    try {
      await _channel.invokeMethod<Map<dynamic, dynamic>>('accountLogout');
      await widget.ctrl.syncNativeState();
      await _load();
      if (mounted) widget.onToast('已退出登录');
    } catch (e) {
      if (mounted) widget.onToast('退出失败：$e');
    }
  }

  Future<void> _toggleHost(bool enable) async {
    HapticFeedback.selectionClick();
    await widget.ctrl.toggleHostService();
    await _load();
  }

  Future<void> _connect(Map<String, dynamic> d) async {
    final id = (d['deviceId'] ?? '').toString();
    if (id.isEmpty) return;
    HapticFeedback.lightImpact();
    await _doConnect(id, '');
  }

  Future<void> _doConnect(String deviceId, String code) async {
    setState(() => _busy = true);
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>('accountConnect', {
        'deviceId': deviceId,
        'code': code,
      });
      if (!mounted) return;
      if (raw?['ok'] == true) return;
      final err = (raw?['err'] ?? '连接失败').toString();
      if (code.isEmpty) {
        // 同账号免验证码；走这一步说明服务端要求验证码
        final entered = await _askCode(deviceId, err);
        if (entered != null && entered.isNotEmpty) await _doConnect(deviceId, entered);
      } else {
        widget.onToast('校验失败：$err');
      }
    } catch (e) {
      if (mounted) widget.onToast('连接失败：$e');
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _rename(Map<String, dynamic> d) async {
    final ctrl = TextEditingController(text: (d['name'] ?? '').toString());
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => CupertinoAlertDialog(
        title: const Text('重命名设备'),
        content: Padding(
          padding: const EdgeInsets.only(top: 12),
          child: CupertinoTextField(
            controller: ctrl,
            autofocus: true,
            placeholder: '设备名',
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
          ),
        ),
        actions: [
          CupertinoDialogAction(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('取消'),
          ),
          CupertinoDialogAction(
            isDefaultAction: true,
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('保存'),
          ),
        ],
      ),
    );
    if (ok != true) return;
    final name = ctrl.text.trim();
    if (name.isEmpty) return;
    await _op('accountRename', {
      'deviceId': (d['deviceId'] ?? '').toString(),
      'name': name,
    }, '已改名');
  }

  Future<void> _delete(Map<String, dynamic> d) async {
    final label = (d['name'] ?? '').toString().isEmpty
        ? (d['deviceId'] ?? '').toString()
        : d['name'].toString();
    final yes = await _confirm('删除设备', '确认从账号里删除「$label」？', '删除', danger: true);
    if (!yes) return;
    await _op('accountDelete', {'deviceId': (d['deviceId'] ?? '').toString()}, '已删除');
  }

  Future<void> _op(String method, Map<String, dynamic> args, String okTip) async {
    try {
      final raw = await _channel.invokeMethod<Map<dynamic, dynamic>>(method, args);
      if (raw?['ok'] != true) {
        widget.onToast((raw?['err'] ?? '操作失败').toString());
        return;
      }
      HapticFeedback.selectionClick();
      widget.onToast(okTip);
      await widget.ctrl.syncNativeState();
      await _loadDevices();
    } catch (e) {
      widget.onToast('操作失败：$e');
    }
  }

  /* ------------------------------ 弹窗 ------------------------------ */

  Future<bool> _confirm(String title, String msg, String ok,
      {bool danger = false}) async {
    final r = await showDialog<bool>(
      context: context,
      builder: (ctx) => CupertinoAlertDialog(
        title: Text(title),
        content: Padding(
          padding: const EdgeInsets.only(top: 8),
          child: Text(msg),
        ),
        actions: [
          CupertinoDialogAction(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('取消'),
          ),
          CupertinoDialogAction(
            isDestructiveAction: danger,
            isDefaultAction: !danger,
            onPressed: () => Navigator.pop(ctx, true),
            child: Text(ok),
          ),
        ],
      ),
    );
    return r == true;
  }

  Future<String?> _askCode(String deviceId, String reason) async {
    final ctrl = TextEditingController();
    final r = await showDialog<String>(
      context: context,
      builder: (ctx) => CupertinoAlertDialog(
        title: const Text('输入验证码'),
        content: Padding(
          padding: const EdgeInsets.only(top: 10),
          child: Column(
            children: [
              const Text(
                '同账号一般免验证码，这次需要对方报一下被控页上的 6 位数字。',
                style: TextStyle(fontSize: 13),
              ),
              const SizedBox(height: 12),
              CupertinoTextField(
                controller: ctrl,
                autofocus: true,
                keyboardType: TextInputType.number,
                maxLength: 6,
                textAlign: TextAlign.center,
                placeholder: '· · · · · ·',
                style: const TextStyle(
                  fontSize: 22,
                  letterSpacing: 8,
                  fontWeight: FontWeight.w600,
                ),
                padding: const EdgeInsets.symmetric(vertical: 10),
              ),
            ],
          ),
        ),
        actions: [
          CupertinoDialogAction(
            onPressed: () => Navigator.pop(ctx),
            child: const Text('取消'),
          ),
          CupertinoDialogAction(
            isDefaultAction: true,
            onPressed: () => Navigator.pop(ctx, ctrl.text.replaceAll(RegExp(r'\D'), '')),
            child: const Text('连接'),
          ),
        ],
      ),
    );
    return r;
  }

  Future<void> _copy(String text, String tip) async {
    if (text.isEmpty) return;
    await Clipboard.setData(ClipboardData(text: text));
    HapticFeedback.selectionClick();
    widget.onToast(tip);
  }

  /* ------------------------------ 界面 ------------------------------ */

  @override
  Widget build(BuildContext context) {
    return AnimatedBuilder(
      animation: Listenable.merge([widget.themeCtrl, widget.ctrl]),
      builder: (context, _) {
        final p = VantaPalette(widget.themeCtrl.isDark);
        final st = _state;
        return Scaffold(
          backgroundColor: p.bg,
          body: Column(
            children: [
              _navBar(p),
              Expanded(
                child: st == null
                    ? Center(child: CupertinoActivityIndicator(radius: 12, color: p.textMuted))
                    : (st['loggedIn'] == true
                        ? _loggedInBody(p, st)
                        : _loginBody(p, st)),
              ),
            ],
          ),
        );
      },
    );
  }

  Widget _navBar(VantaPalette p) {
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
                '账号',
                textAlign: TextAlign.center,
                style: TextStyle(
                  fontSize: 17,
                  fontWeight: FontWeight.w700,
                  color: p.textPrimary,
                ),
              ),
            ),
            CupertinoButton(
              padding: const EdgeInsets.only(left: 6, right: 12),
              pressedOpacity: _devicesLoading ? 1 : 0.4,
              onPressed: _devicesLoading || _state?['loggedIn'] != true
                  ? null
                  : () async {
                      HapticFeedback.lightImpact();
                      await _load();
                    },
              child: _devicesLoading
                  ? SizedBox(
                      width: 15,
                      height: 15,
                      child: CupertinoActivityIndicator(radius: 7, color: p.textMuted),
                    )
                  : Icon(CupertinoIcons.arrow_clockwise, size: 18, color: p.textSecondary),
            ),
          ],
        ),
      ),
    );
  }

  /* ------------------------------ 未登录 ------------------------------ */

  Widget _loginBody(VantaPalette p, Map<String, dynamic> st) {
    final apiBase = (st['apiBase'] ?? '').toString();
    return ListView(
      padding: VantaAdaptive.pageInsets(context, top: 24, bottom: 40),
      children: [
        Text(
          '登录 VANTA 账号',
          style: TextStyle(
            fontSize: 26,
            fontWeight: FontWeight.w800,
            letterSpacing: -0.6,
            color: p.textPrimary,
          ),
        ),
        const SizedBox(height: 6),
        Text(
          '设备列表跟着账号走，换手机登进来就能看到原来那几台。',
          style: TextStyle(fontSize: 13, height: 1.45, color: p.textSecondary),
        ),
        const SizedBox(height: 22),
        Container(
          padding: const EdgeInsets.all(16),
          decoration: BoxDecoration(
            color: p.card,
            borderRadius: BorderRadius.circular(20),
            border: Border.all(color: p.border),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              CupertinoSlidingSegmentedControl<int>(
                groupValue: _mode,
                backgroundColor: p.cardElevated,
                thumbColor: p.isDark ? const Color(0xFF3A3D46) : Colors.white,
                padding: const EdgeInsets.all(3),
                children: {
                  0: _segLabel('登录', _mode == 0, p),
                  1: _segLabel('注册', _mode == 1, p),
                },
                onValueChanged: (v) {
                  if (v == null) return;
                  HapticFeedback.selectionClick();
                  setState(() {
                    _mode = v;
                    _err = '';
                  });
                },
              ),
              const SizedBox(height: 18),
              _fieldLabel('用户名', p),
              const SizedBox(height: 7),
              CupertinoTextField(
                controller: _user,
                placeholder: '3-32 位字母 / 数字 / _ - @ .',
                placeholderStyle: TextStyle(fontSize: 14, color: p.textMuted),
                padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 13),
                style: TextStyle(fontSize: 15, color: p.textPrimary),
                decoration: BoxDecoration(
                  color: p.cardElevated,
                  borderRadius: BorderRadius.circular(14),
                  border: Border.all(color: p.border),
                ),
                autocorrect: false,
                enableSuggestions: false,
                textInputAction: TextInputAction.next,
              ),
              const SizedBox(height: 14),
              _fieldLabel('密码', p),
              const SizedBox(height: 7),
              CupertinoTextField(
                controller: _pass,
                placeholder: '至少 6 位',
                placeholderStyle: TextStyle(fontSize: 14, color: p.textMuted),
                padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 13),
                style: TextStyle(fontSize: 15, color: p.textPrimary),
                decoration: BoxDecoration(
                  color: p.cardElevated,
                  borderRadius: BorderRadius.circular(14),
                  border: Border.all(color: p.border),
                ),
                obscureText: true,
                onSubmitted: (_) => _submit(),
              ),
              if (_err.isNotEmpty) ...[
                const SizedBox(height: 12),
                Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Icon(CupertinoIcons.exclamationmark_circle_fill,
                        size: 14, color: p.danger),
                    const SizedBox(width: 6),
                    Expanded(
                      child: Text(
                        _err,
                        style: TextStyle(fontSize: VantaType.caption1, height: 1.4, color: p.danger),
                      ),
                    ),
                  ],
                ),
              ],
              const SizedBox(height: 18),
              _primaryButton(
                p,
                _mode == 1 ? '注册并登录' : '登录',
                _busy ? null : _submit,
                busy: _busy,
              ),
            ],
          ),
        ),
        const SizedBox(height: 16),
        Row(
          children: [
            Icon(CupertinoIcons.lock_shield, size: 13, color: p.textMuted),
            const SizedBox(width: 6),
            Expanded(
              child: Text(
                '密码只用于换取 7 天有效的 token，服务地址内置（$apiBase）。',
                style: TextStyle(fontSize: VantaType.caption2, height: 1.45, color: p.textMuted),
              ),
            ),
          ],
        ),
      ],
    );
  }

  Widget _segLabel(String t, bool selected, VantaPalette p) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 7, horizontal: 4),
      child: Text(
        t,
        textAlign: TextAlign.center,
        style: TextStyle(
          fontSize: VantaType.footnote,
          fontWeight: selected ? FontWeight.w700 : FontWeight.w500,
          color: selected ? p.textPrimary : p.textSecondary,
        ),
      ),
    );
  }

  Widget _fieldLabel(String t, VantaPalette p) {
    return Text(
      t,
      style: TextStyle(
        fontSize: 12,
        fontWeight: FontWeight.w600,
        color: p.textSecondary,
      ),
    );
  }

  /* ------------------------------ 已登录 ------------------------------ */

  Widget _loggedInBody(VantaPalette p, Map<String, dynamic> st) {
    final name = (st['username'] ?? '').toString();
    final uid = (st['uid'] ?? '').toString();
    final deviceId = (st['deviceId'] ?? '').toString();
    final code = (st['verifyCode'] ?? '').toString();
    final hostRunning = st['hostRunning'] == true;
    final remain = (st['remainSecs'] is num) ? (st['remainSecs'] as num).toInt() : 0;
    final initial = name.isEmpty ? 'V' : name.substring(0, 1).toUpperCase();

    return ListView(
      padding: VantaAdaptive.pageInsets(context, top: 18, bottom: 40),
      children: [
        // 账号卡
        Container(
          padding: const EdgeInsets.all(18),
          decoration: BoxDecoration(
            color: p.card,
            borderRadius: BorderRadius.circular(20),
            border: Border.all(color: p.border),
          ),
          child: Row(
            children: [
              Container(
                width: 56,
                height: 56,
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
                    fontSize: 22,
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
                      name.isEmpty ? 'VANTA 用户' : name,
                      style: TextStyle(
                        fontSize: 18,
                        fontWeight: FontWeight.w700,
                        letterSpacing: -0.2,
                        color: p.textPrimary,
                      ),
                    ),
                    const SizedBox(height: 3),
                    Text(
                      'UID ${uid.isEmpty ? '—' : uid} · ${_remainText(remain)}',
                      style: TextStyle(fontSize: 12, color: p.textSecondary),
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),

        const SizedBox(height: 14),
        _sectionTitle('本机', p),
        const SizedBox(height: 8),

        // 本机卡
        Container(
          decoration: BoxDecoration(
            color: p.card,
            borderRadius: BorderRadius.circular(20),
            border: Border.all(color: p.border),
          ),
          child: Column(
            children: [
              _tile(
                p,
                icon: CupertinoIcons.device_phone_portrait,
                title: '设备识别码',
                value: deviceId.isEmpty ? '—' : deviceId,
                mono: true,
                onTap: () => _copy(deviceId, '识别码已复制'),
              ),
              _divider(p),
              _verifyTile(p, code.isEmpty ? '------' : code),
              _divider(p),
              _tile(
                p,
                icon: CupertinoIcons.dot_radiowaves_left_right,
                title: '被控服务',
                trailing: CupertinoSwitch(
                  value: hostRunning,
                  activeColor: p.success,
                  onChanged: (v) => _toggleHost(v),
                ),
                subtitle: hostRunning ? '已开启 · 别人可以用上面的验证码连进来' : '关闭状态，本机不会被连',
              ),
            ],
          ),
        ),

        const SizedBox(height: 14),
        Row(
          children: [
            _sectionTitle('账号设备', p),
            const SizedBox(width: 6),
            Text(
              '${_devices.length}',
              style: TextStyle(
                fontSize: 13,
                fontWeight: FontWeight.w600,
                color: p.textMuted,
              ),
            ),
          ],
        ),
        const SizedBox(height: 8),

        if (_devices.isEmpty)
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 22),
            decoration: BoxDecoration(
              color: p.card,
              borderRadius: BorderRadius.circular(20),
              border: Border.all(color: p.border),
            ),
            child: Column(
              children: [
                Icon(CupertinoIcons.desktopcomputer, size: 26, color: p.textMuted),
                const SizedBox(height: 10),
                Text(
                  _devicesLoading ? '正在读取设备列表…' : '账号下还没有设备',
                  style: TextStyle(fontSize: VantaType.footnote, color: p.textSecondary),
                ),
                const SizedBox(height: 4),
                Text(
                  '在被控的手机或电脑上打开 VANTA 并开启被控服务，就会出现在这里。',
                  textAlign: TextAlign.center,
                  style: TextStyle(fontSize: VantaType.caption2, height: 1.45, color: p.textMuted),
                ),
              ],
            ),
          )
        else
          Container(
            decoration: BoxDecoration(
              color: p.card,
              borderRadius: BorderRadius.circular(20),
              border: Border.all(color: p.border),
            ),
            child: Column(
              children: [
                for (int i = 0; i < _devices.length; i++) ...[
                  if (i > 0) _divider(p),
                  _deviceTile(p, _devices[i]),
                ],
              ],
            ),
          ),

        const SizedBox(height: 10),
        Text(
          '点设备直接连；长按可改名或从账号里删除。',
          style: TextStyle(fontSize: VantaType.caption2, color: p.textMuted),
        ),

        const SizedBox(height: 22),
        _dangerButton(p, '退出登录', _logout),
        const SizedBox(height: 10),
        Center(
          child: Text(
            'token 7 天有效，过期需重新登录',
            style: TextStyle(fontSize: 11, color: p.textMuted),
          ),
        ),
      ],
    );
  }

  Widget _deviceTile(VantaPalette p, Map<String, dynamic> d) {
    final self = d['self'] == true;
    final online = d['online'] == true;
    final name = (d['name'] ?? '').toString();
    final id = (d['deviceId'] ?? '').toString();
    final code = (d['verifyCode'] ?? '').toString();
    final title = name.isEmpty ? id : name;

    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTap: self ? null : () => _connect(d),
      onLongPress: () {
        HapticFeedback.mediumImpact();
        _deviceMenu(d, self);
      },
      child: Padding(
        padding: const EdgeInsets.fromLTRB(16, 13, 14, 13),
        child: Row(
          children: [
            Container(
              width: 9,
              height: 9,
              decoration: BoxDecoration(
                shape: BoxShape.circle,
                color: online ? p.success : p.textMuted,
              ),
            ),
            const SizedBox(width: 12),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      Flexible(
                        child: Text(
                          title,
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: TextStyle(
                            fontSize: 15,
                            fontWeight: FontWeight.w600,
                            color: p.textPrimary,
                          ),
                        ),
                      ),
                      if (self) ...[
                        const SizedBox(width: 6),
                        _chip('本机', p),
                      ],
                    ],
                  ),
                  const SizedBox(height: 3),
                  Text(
                    '${online ? '在线' : '离线'} · $id'
                    '${code.isEmpty ? '' : ' · 验证码 $code'}',
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(fontSize: VantaType.caption2, color: p.textMuted),
                  ),
                ],
              ),
            ),
            const SizedBox(width: 8),
            self
                ? Text('—', style: TextStyle(fontSize: 13, color: p.textMuted))
                : Row(
                    children: [
                      Text(
                        '连接',
                        style: TextStyle(
                          fontSize: 13,
                          fontWeight: FontWeight.w600,
                          color: p.accent,
                        ),
                      ),
                      Icon(CupertinoIcons.chevron_forward, size: 13, color: p.accent),
                    ],
                  ),
          ],
        ),
      ),
    );
  }

  void _deviceMenu(Map<String, dynamic> d, bool self) {
    showCupertinoModalPopup<void>(
      context: context,
      builder: (ctx) => Padding(
        padding: EdgeInsets.symmetric(
          horizontal: VantaAdaptive.sheetSideInset(ctx, maxWidth: 460),
        ),
        child: CupertinoActionSheet(
        title: Text((d['name'] ?? '').toString().isEmpty
            ? (d['deviceId'] ?? '').toString()
            : d['name'].toString()),
        actions: [
          CupertinoActionSheetAction(
            onPressed: () {
              Navigator.pop(ctx);
              _rename(d);
            },
            child: const Text('重命名'),
          ),
          if (!self)
            CupertinoActionSheetAction(
              isDestructiveAction: true,
              onPressed: () {
                Navigator.pop(ctx);
                _delete(d);
              },
              child: const Text('从账号删除'),
            ),
        ],
        cancelButton: CupertinoActionSheetAction(
          onPressed: () => Navigator.pop(ctx),
          child: const Text('取消'),
        ),
        ),
      ),
    );
  }

  /* ------------------------------ 小组件 ------------------------------ */

  Widget _sectionTitle(String t, VantaPalette p) {
    return Text(
      t,
      style: TextStyle(
        fontSize: 13,
        fontWeight: FontWeight.w600,
        color: p.textSecondary,
      ),
    );
  }

  Widget _divider(VantaPalette p) {
    return Container(
      height: 0.5,
      margin: const EdgeInsets.only(left: 16),
      color: p.border,
    );
  }

  Widget _chip(String t, VantaPalette p) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
      decoration: BoxDecoration(
        color: p.accentSoft,
        borderRadius: BorderRadius.circular(6),
      ),
      child: Text(
        t,
        style: TextStyle(
          fontSize: 10,
          fontWeight: FontWeight.w600,
          color: p.accent,
        ),
      ),
    );
  }

  Widget _tile(
    VantaPalette p, {
    required IconData icon,
    required String title,
    String? value,
    String? subtitle,
    bool mono = false,
    Widget? trailing,
    VoidCallback? onTap,
  }) {
    final row = Padding(
      padding: const EdgeInsets.fromLTRB(16, 13, 16, 13),
      child: Row(
        children: [
          Icon(icon, size: 17, color: p.textSecondary),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  title,
                  style: TextStyle(
                    fontSize: VantaType.subhead,
                    fontWeight: FontWeight.w500,
                    color: p.textPrimary,
                  ),
                ),
                if (subtitle != null) ...[
                  const SizedBox(height: 3),
                  Text(
                    subtitle,
                    style: TextStyle(fontSize: VantaType.caption2, height: 1.35, color: p.textMuted),
                  ),
                ],
                if (value != null) ...[
                  const SizedBox(height: 3),
                  Text(
                    value,
                    style: TextStyle(
                      fontSize: mono ? 12.5 : 12.5,
                      height: 1.3,
                      letterSpacing: mono ? 0.4 : 0,
                      fontFeatures: mono ? const [FontFeature.tabularFigures()] : null,
                      color: p.textSecondary,
                    ),
                  ),
                ],
              ],
            ),
          ),
          if (trailing != null) ...[const SizedBox(width: 8), trailing],
          if (onTap != null && trailing == null)
            Icon(CupertinoIcons.doc_on_doc, size: 15, color: p.textMuted),
        ],
      ),
    );
    if (onTap == null) return row;
    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTap: onTap,
      child: row,
    );
  }

  Widget _verifyTile(VantaPalette p, String code) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 12, 12, 12),
      child: Row(
        children: [
          Icon(CupertinoIcons.number, size: 17, color: p.textSecondary),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  '被控验证码',
                  style: TextStyle(
                    fontSize: VantaType.subhead,
                    fontWeight: FontWeight.w500,
                    color: p.textPrimary,
                  ),
                ),
                const SizedBox(height: 2),
                Text(
                  '对方连本机时需要',
                  style: TextStyle(fontSize: VantaType.caption2, color: p.textMuted),
                ),
              ],
            ),
          ),
          Text(
            code,
            style: TextStyle(
              fontSize: 20,
              fontWeight: FontWeight.w700,
              letterSpacing: 2.4,
              color: code == '------' ? p.textMuted : p.textPrimary,
              fontFeatures: const [FontFeature.tabularFigures()],
            ),
          ),
          const SizedBox(width: 4),
          CupertinoButton(
            padding: EdgeInsets.zero,
            pressedOpacity: 0.4,
            onPressed: () async {
              await widget.ctrl.refreshVerifyCode();
              await _load();
            },
            child: Icon(CupertinoIcons.arrow_2_circlepath, size: 16, color: p.accent),
          ),
        ],
      ),
    );
  }

  Widget _primaryButton(VantaPalette p, String label, VoidCallback? onTap,
      {bool busy = false}) {
    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTap: onTap,
      child: Container(
        height: 48,
        alignment: Alignment.center,
        decoration: BoxDecoration(
          color: onTap == null ? p.accent.withOpacity(0.45) : p.accent,
          borderRadius: BorderRadius.circular(14),
        ),
        child: busy
            ? const SizedBox(
                width: 18,
                height: 18,
                child: CupertinoActivityIndicator(radius: 9, color: Colors.white),
              )
            : Text(
                label,
                style: const TextStyle(
                  fontSize: VantaType.callout,
                  fontWeight: FontWeight.w600,
                  color: Colors.white,
                ),
              ),
      ),
    );
  }

  Widget _dangerButton(VantaPalette p, String label, VoidCallback onTap) {
    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTap: onTap,
      child: Container(
        height: 48,
        alignment: Alignment.center,
        decoration: BoxDecoration(
          color: p.card,
          borderRadius: BorderRadius.circular(16),
          border: Border.all(color: p.border),
        ),
        child: Text(
          label,
          style: TextStyle(
            fontSize: 15,
            fontWeight: FontWeight.w600,
            color: p.danger,
          ),
        ),
      ),
    );
  }

  String _remainText(int secs) {
    if (secs <= 0) return '已过期';
    final d = secs ~/ 86400;
    final h = (secs % 86400) ~/ 3600;
    if (d > 0) return '有效期剩 $d 天';
    return '有效期剩 ${h < 1 ? 1 : h} 小时';
  }
}