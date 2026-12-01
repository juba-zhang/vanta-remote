import 'package:flutter/cupertino.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:shared_preferences/shared_preferences.dart';

void main() => runApp(const VantaApp());

const _native = MethodChannel('vanta/native');

class VantaApp extends StatefulWidget {
  const VantaApp({super.key});
  @override
  State<VantaApp> createState() => _VantaAppState();
}

class _VantaAppState extends State<VantaApp> {
  ThemeMode _mode = ThemeMode.dark;

  @override
  void initState() {
    super.initState();
    _loadTheme();
  }

  Future<void> _loadTheme() async {
    final p = await SharedPreferences.getInstance();
    setState(() => _mode = p.getBool('darkTheme') == false
        ? ThemeMode.light
        : ThemeMode.dark);
  }

  Future<void> _setDark(bool value) async {
    final p = await SharedPreferences.getInstance();
    await p.setBool('darkTheme', value);
    setState(() => _mode = value ? ThemeMode.dark : ThemeMode.light);
  }

  @override
  Widget build(BuildContext context) {
    const blue = Color(0xFF397EFF);
    return MaterialApp(
      debugShowCheckedModeBanner: false,
      title: 'VANTA Remote',
      themeMode: _mode,
      theme: ThemeData(
        brightness: Brightness.light,
        scaffoldBackgroundColor: const Color(0xFFF4F5F8),
        colorScheme: const ColorScheme.light(
          primary: blue, surface: Color(0xFFFFFFFF),
          secondary: Color(0xFF5C9BFF),
        ),
        fontFamily: 'Roboto',
        useMaterial3: true,
      ),
      darkTheme: ThemeData(
        brightness: Brightness.dark,
        scaffoldBackgroundColor: Colors.black,
        colorScheme: const ColorScheme.dark(
          primary: Color(0xFF6EA8FF), surface: Color(0xFF222222),
          secondary: Color(0xFF6EA8FF),
        ),
        fontFamily: 'Roboto',
        useMaterial3: true,
      ),
      home: VantaShell(
        isDark: _mode != ThemeMode.light,
        onThemeChanged: _setDark,
      ),
    );
  }
}

class VantaShell extends StatefulWidget {
  const VantaShell({super.key, required this.isDark, required this.onThemeChanged});
  final bool isDark;
  final ValueChanged<bool> onThemeChanged;

  @override
  State<VantaShell> createState() => _VantaShellState();
}

class _VantaShellState extends State<VantaShell> {
  int _tab = 0;
  final _pages = const ['首页', '设备', '传输', '设置'];

  Future<void> _openNative(String method, [Map<String, Object?> args = const {}]) async {
    try {
      await _native.invokeMethod(method, args);
    } on PlatformException catch (e) {
      if (!mounted) return;
      _message(e.message ?? '无法打开原生页面');
    } on MissingPluginException {
      if (!mounted) return;
      _message('原生桥接尚未配置，请按 README 完成 Android 集成');
    }
  }

  void _message(String s) {
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(s)));
  }

  @override
  Widget build(BuildContext context) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    final fg = dark ? Colors.white : const Color(0xFF17191E);
    final muted = dark ? const Color(0xFF999BA1) : const Color(0xFF777B84);
    final card = dark ? const Color(0xFF222222) : Colors.white;

    final pages = [
      _HomePage(dark: dark, card: card, muted: muted,
        onControl: () => _showConnect(context, _openNative),
        onHost: () => _openNative('openHost'),
        onDevices: () => setState(() => _tab = 1)),
      _DevicesPage(card: card, muted: muted,
        onConnect: () => _showConnect(context, _openNative),
        onHost: () => _openNative('openHost')),
      _TransferPage(card: card, muted: muted,
        onOpen: () => _openNative('openController')),
      _SettingsPage(card: card, muted: muted, dark: dark,
        onTheme: widget.onThemeChanged,
        onAccount: () => _openNative('openAccount')),
    ];

    return Scaffold(
      body: SafeArea(
        bottom: false,
        child: Column(
          children: [
            Expanded(child: IndexedStack(index: _tab, children: pages)),
            Padding(
              padding: const EdgeInsets.fromLTRB(18, 8, 18, 12),
              child: Container(
                height: 68,
                decoration: BoxDecoration(
                  color: card,
                  borderRadius: BorderRadius.circular(36),
                  border: Border.all(color: dark ? const Color(0xFF383838) : const Color(0xFFE5E6EA)),
                  boxShadow: dark ? [] : [BoxShadow(color: Colors.black.withOpacity(.06), blurRadius: 18, offset: const Offset(0, 5))],
                ),
                child: Row(
                  children: List.generate(4, (i) {
                    final selected = _tab == i;
                    final icons = [CupertinoIcons.house_fill, CupertinoIcons.device_laptop, CupertinoIcons.folder_fill, CupertinoIcons.settings];
                    return Expanded(
                      child: GestureDetector(
                        behavior: HitTestBehavior.opaque,
                        onTap: () => setState(() => _tab = i),
                        child: AnimatedContainer(
                          duration: const Duration(milliseconds: 180),
                          margin: const EdgeInsets.all(4),
                          decoration: BoxDecoration(
                            color: selected ? (dark ? const Color(0xFF454545) : const Color(0xFFE7EEFC)) : Colors.transparent,
                            borderRadius: BorderRadius.circular(32),
                          ),
                          child: Column(
                            mainAxisAlignment: MainAxisAlignment.center,
                            children: [
                              Icon(icons[i], size: 23, color: selected ? const Color(0xFF397EFF) : muted),
                              const SizedBox(height: 3),
                              Text(_pages[i], style: TextStyle(fontSize: 11, fontWeight: selected ? FontWeight.w700 : FontWeight.w500, color: selected ? const Color(0xFF397EFF) : muted)),
                            ],
                          ),
                        ),
                      ),
                    );
                  }),
                ),
              ),
            ),
            Container(height: 6, alignment: Alignment.topCenter,
              child: Container(width: 108, height: 4,
                decoration: BoxDecoration(color: dark ? Colors.white70 : Colors.black54, borderRadius: BorderRadius.circular(8)))),
            const SizedBox(height: 5),
          ],
        ),
      ),
    );
  }

  Future<void> _showConnect(BuildContext context, Future<void> Function(String, [Map<String, Object?>]) openNative) async {
    final host = TextEditingController();
    final port = TextEditingController(text: '8899');
    final pin = TextEditingController();
    bool relay = false;
    await showCupertinoModalPopup<void>(
      context: context,
      builder: (ctx) => StatefulBuilder(builder: (ctx, setSheet) {
        final dark = Theme.of(ctx).brightness == Brightness.dark;
        final bg = dark ? const Color(0xFF202020) : const Color(0xFFF8F8FA);
        return Material(
          color: bg,
          borderRadius: const BorderRadius.vertical(top: Radius.circular(26)),
          child: SafeArea(
            top: false,
            child: Padding(
              padding: const EdgeInsets.fromLTRB(22, 14, 22, 24),
              child: Column(mainAxisSize: MainAxisSize.min, children: [
                Container(width: 38, height: 4, decoration: BoxDecoration(color: Colors.grey, borderRadius: BorderRadius.circular(4))),
                const SizedBox(height: 22),
                const Align(alignment: Alignment.centerLeft, child: Text('连接设备', style: TextStyle(fontSize: 26, fontWeight: FontWeight.w700))),
                const SizedBox(height: 18),
                _Field(controller: host, label: relay ? '中继地址 / 设备 ID' : '设备 IP / 地址'),
                const SizedBox(height: 10),
                Row(children: [
                  Expanded(child: _Field(controller: port, label: '端口', keyboard: TextInputType.number)),
                  const SizedBox(width: 10),
                  Expanded(child: _Field(controller: pin, label: 'PIN 验证码', keyboard: TextInputType.number)),
                ]),
                const SizedBox(height: 14),
                CupertinoSlidingSegmentedControl<bool>(
                  groupValue: relay,
                  children: const {false: Padding(padding: EdgeInsets.symmetric(vertical: 9), child: Text('局域网直连')), true: Padding(padding: EdgeInsets.symmetric(vertical: 9), child: Text('公网中继'))},
                  onValueChanged: (v) => setSheet(() => relay = v ?? false),
                ),
                const SizedBox(height: 18),
                SizedBox(width: double.infinity, child: CupertinoButton.filled(
                  onPressed: () async {
                    Navigator.pop(ctx);
                    await openNative('openController', {'host': host.text, 'port': int.tryParse(port.text) ?? 8899, 'pin': pin.text, 'relay': relay});
                  },
                  child: const Text('继续连接'),
                )),
              ]),
            ),
          ),
        );
      }),
    );
  }
}

class _HomePage extends StatelessWidget {
  const _HomePage({required this.dark, required this.card, required this.muted, required this.onControl, required this.onHost, required this.onDevices});
  final bool dark; final Color card; final Color muted;
  final VoidCallback onControl, onHost, onDevices;

  @override
  Widget build(BuildContext context) => _ScrollPage(children: [
    const SizedBox(height: 22),
    _BrandHeader(muted: muted),
    const SizedBox(height: 22),
    _HeroCard(dark: dark, onTap: onControl),
    const SizedBox(height: 16),
    Row(children: [
      Expanded(child: _ActionCard(icon: CupertinoIcons.desktopcomputer, title: '开始远程控制', subtitle: '控制另一台设备', color: const Color(0xFF397EFF), onTap: onControl)),
      const SizedBox(width: 12),
      Expanded(child: _ActionCard(icon: CupertinoIcons.dot_radiowaves_left_right, title: '被控模式', subtitle: '允许设备连接本机', color: const Color(0xFF32B989), onTap: onHost)),
    ]),
    const SizedBox(height: 24),
    _SectionTitle('设备状态', trailing: '查看设备', onTap: onDevices),
    const SizedBox(height: 10),
    Row(children: [
      Expanded(child: _MetricCard(icon: CupertinoIcons.device_laptop, value: '—', label: '全部设备', color: const Color(0xFF397EFF))),
      const SizedBox(width: 10),
      Expanded(child: _MetricCard(icon: CupertinoIcons.wifi, value: '—', label: '在线设备', color: const Color(0xFF32B989))),
    ]),
    const SizedBox(height: 24),
    const _SectionTitle('最近连接'),
    const SizedBox(height: 10),
    _EmptyCard(icon: CupertinoIcons.clock, title: '还没有连接记录', subtitle: '连接过的设备会显示在这里'),
    const SizedBox(height: 20),
  ]);
}

class _DevicesPage extends StatelessWidget {
  const _DevicesPage({required this.card, required this.muted, required this.onConnect, required this.onHost});
  final Color card, muted; final VoidCallback onConnect, onHost;
  @override
  Widget build(BuildContext context) => _ScrollPage(children: [
    const SizedBox(height: 24), const _PageTitle('设备'),
    const SizedBox(height: 18),
    _SectionTitle('设备管理'),
    const SizedBox(height: 10),
    _SettingsGroup(children: [
      _RowTile(icon: CupertinoIcons.add_circled, title: '添加设备', subtitle: '通过 IP 或设备码连接', onTap: onConnect),
      _RowTile(icon: CupertinoIcons.dot_radiowaves_left_right, title: '开启被控模式', subtitle: '让其他设备远程访问本机', onTap: onHost),
    ]),
    const SizedBox(height: 22),
    const _SectionTitle('我的设备'),
    const SizedBox(height: 10),
    _EmptyCard(icon: CupertinoIcons.device_laptop, title: '暂无账号设备', subtitle: '登录账号后可同步设备列表'),
  ]);
}

class _TransferPage extends StatelessWidget {
  const _TransferPage({required this.card, required this.muted, required this.onOpen});
  final Color card, muted; final VoidCallback onOpen;
  @override
  Widget build(BuildContext context) => _ScrollPage(children: [
    const SizedBox(height: 24), const _PageTitle('文件传输'),
    const SizedBox(height: 18),
    _SettingsGroup(children: [
      _RowTile(icon: CupertinoIcons.arrow_up_doc, title: '发送文件', subtitle: '将本机文件发送到远程设备', onTap: onOpen),
      _RowTile(icon: CupertinoIcons.folder, title: '浏览远程文件', subtitle: '查看并下载远程设备文件', onTap: onOpen),
    ]),
    const SizedBox(height: 18),
    _EmptyCard(icon: CupertinoIcons.doc, title: '暂无传输任务', subtitle: '文件传输记录将在这里显示'),
  ]);
}

class _SettingsPage extends StatelessWidget {
  const _SettingsPage({required this.card, required this.muted, required this.dark, required this.onTheme, required this.onAccount});
  final Color card, muted; final bool dark; final ValueChanged<bool> onTheme; final VoidCallback onAccount;
  @override
  Widget build(BuildContext context) => _ScrollPage(children: [
    const SizedBox(height: 24),
    const _PageTitle('设置', subtitle: 'VANTA Remote'),
    const SizedBox(height: 22),
    const _SectionTitle('账户'),
    const SizedBox(height: 9),
    _SettingsGroup(children: [
      _RowTile(icon: CupertinoIcons.person_crop_circle, title: '账号与设备同步', subtitle: '登录、注册和管理账号', onTap: onAccount),
    ]),
    const SizedBox(height: 20),
    const _SectionTitle('偏好设置'),
    const SizedBox(height: 9),
    _SettingsGroup(children: [
      _RowTile(icon: CupertinoIcons.paintbrush_fill, title: '外观', subtitle: dark ? '深色模式' : '浅色模式', trailing: CupertinoSwitch(value: dark, onChanged: onTheme)),
      _RowTile(icon: CupertinoIcons.globe, title: '语言', subtitle: '跟随系统'),
      _RowTile(icon: CupertinoIcons.lock_shield, title: '安全与隐私', subtitle: '连接验证与权限'),
      _RowTile(icon: CupertinoIcons.info_circle, title: '关于 VANTA', subtitle: '版本 2.0'),
    ]),
    const SizedBox(height: 22),
  ]);
}

class _BrandHeader extends StatelessWidget {
  const _BrandHeader({required this.muted}); final Color muted;
  @override
  Widget build(BuildContext context) => Row(children: [
    Container(width: 44, height: 44, decoration: BoxDecoration(color: const Color(0xFF397EFF), borderRadius: BorderRadius.circular(15)), child: const Icon(CupertinoIcons.bolt_fill, color: Colors.white, size: 24)),
    const SizedBox(width: 12),
    const Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      Text('VANTA Remote', style: TextStyle(fontSize: 18, fontWeight: FontWeight.w700)),
      Text('连接世界 · 触手可及', style: TextStyle(fontSize: 12, color: Colors.grey)),
    ]),
    const Spacer(),
    const Icon(CupertinoIcons.bell, size: 22),
  ]);
}

class _HeroCard extends StatelessWidget {
  const _HeroCard({required this.dark, required this.onTap}); final bool dark; final VoidCallback onTap;
  @override
  Widget build(BuildContext context) => GestureDetector(
    onTap: onTap,
    child: Container(
      padding: const EdgeInsets.all(20), height: 150,
      decoration: BoxDecoration(
        borderRadius: BorderRadius.circular(24),
        gradient: const LinearGradient(colors: [Color(0xFF123A83), Color(0xFF397EFF), Color(0xFF7B67D8)], begin: Alignment.topLeft, end: Alignment.bottomRight),
      ),
      child: Stack(children: [
        Positioned(right: -8, bottom: -30, child: Icon(CupertinoIcons.globe, size: 140, color: Colors.white.withOpacity(.12))),
        Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          const Text('跨越距离，触手可及', style: TextStyle(color: Colors.white, fontSize: 19, fontWeight: FontWeight.w700)),
          const SizedBox(height: 6),
          const Text('安全、稳定地连接你的设备', style: TextStyle(color: Colors.white70, fontSize: 12)),
          const Spacer(),
          Container(padding: const EdgeInsets.symmetric(horizontal: 15, vertical: 9), decoration: BoxDecoration(color: Colors.white, borderRadius: BorderRadius.circular(22)), child: const Text('开始连接  →', style: TextStyle(color: Color(0xFF245BC5), fontWeight: FontWeight.w700, fontSize: 12))),
        ]),
      ]),
    ),
  );
}

class _ActionCard extends StatelessWidget {
  const _ActionCard({required this.icon, required this.title, required this.subtitle, required this.color, required this.onTap});
  final IconData icon; final String title, subtitle; final Color color; final VoidCallback onTap;
  @override
  Widget build(BuildContext context) => GestureDetector(
    onTap: onTap,
    child: Container(padding: const EdgeInsets.all(16), decoration: BoxDecoration(color: Theme.of(context).colorScheme.surface, borderRadius: BorderRadius.circular(22)),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Icon(icon, color: color, size: 26), const SizedBox(height: 13),
        Text(title, style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 13)),
        const SizedBox(height: 4), Text(subtitle, style: TextStyle(color: Theme.of(context).hintColor, fontSize: 11)),
      ]),
    ),
  );
}

class _MetricCard extends StatelessWidget {
  const _MetricCard({required this.icon, required this.value, required this.label, required this.color});
  final IconData icon; final String value, label; final Color color;
  @override
  Widget build(BuildContext context) => Container(padding: const EdgeInsets.all(15), decoration: BoxDecoration(color: Theme.of(context).colorScheme.surface, borderRadius: BorderRadius.circular(20)),
    child: Row(children: [Icon(icon, color: color, size: 23), const SizedBox(width: 10), Column(crossAxisAlignment: CrossAxisAlignment.start, children: [Text(value, style: const TextStyle(fontSize: 19, fontWeight: FontWeight.w700)), Text(label, style: TextStyle(color: Theme.of(context).hintColor, fontSize: 11))])]));
}

class _SectionTitle extends StatelessWidget {
  const _SectionTitle(this.title, {this.trailing, this.onTap}); final String title; final String? trailing; final VoidCallback? onTap;
  @override
  Widget build(BuildContext context) => Row(children: [Text(title, style: const TextStyle(fontSize: 17, fontWeight: FontWeight.w700)), const Spacer(), if (trailing != null) GestureDetector(onTap: onTap, child: Text('$trailing  ›', style: const TextStyle(color: Color(0xFF397EFF), fontSize: 12)))]);
}

class _PageTitle extends StatelessWidget {
  const _PageTitle(this.title, {this.subtitle}); final String title; final String? subtitle;
  @override
  Widget build(BuildContext context) => Column(crossAxisAlignment: CrossAxisAlignment.start, children: [Text(title, style: const TextStyle(fontSize: 32, fontWeight: FontWeight.w800, letterSpacing: -.7)), if (subtitle != null) Text(subtitle!, style: TextStyle(color: Theme.of(context).hintColor, fontSize: 13))]);
}

class _SettingsGroup extends StatelessWidget {
  const _SettingsGroup({required this.children}); final List<Widget> children;
  @override
  Widget build(BuildContext context) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    return Container(decoration: BoxDecoration(color: Theme.of(context).colorScheme.surface, borderRadius: BorderRadius.circular(23)),
      child: Column(children: [
        for (int i = 0; i < children.length; i++) ...[
          Padding(padding: const EdgeInsets.symmetric(horizontal: 17), child: children[i]),
          if (i != children.length - 1) Padding(padding: const EdgeInsets.only(left: 55), child: Divider(height: 1, color: dark ? const Color(0xFF3A3A3A) : const Color(0xFFE5E5E8))),
        ],
      ]),
    );
  }
}

class _RowTile extends StatelessWidget {
  const _RowTile({required this.icon, required this.title, this.subtitle, this.trailing, this.onTap});
  final IconData icon; final String title; final String? subtitle; final Widget? trailing; final VoidCallback? onTap;
  @override
  Widget build(BuildContext context) => CupertinoButton(
    padding: const EdgeInsets.symmetric(vertical: 14),
    onPressed: onTap,
    child: Row(children: [
      Icon(icon, color: Theme.of(context).hintColor, size: 22), const SizedBox(width: 15),
      Expanded(child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(title, style: TextStyle(color: Theme.of(context).textTheme.bodyLarge?.color, fontSize: 15, fontWeight: FontWeight.w600)),
        if (subtitle != null) Text(subtitle!, style: TextStyle(color: Theme.of(context).hintColor, fontSize: 11)),
      ])),
      if (trailing != null) trailing! else Icon(CupertinoIcons.chevron_right, color: Theme.of(context).hintColor, size: 17),
    ]),
  );
}

class _EmptyCard extends StatelessWidget {
  const _EmptyCard({required this.icon, required this.title, required this.subtitle});
  final IconData icon; final String title, subtitle;
  @override
  Widget build(BuildContext context) => Container(width: double.infinity, padding: const EdgeInsets.symmetric(vertical: 28, horizontal: 20),
    decoration: BoxDecoration(color: Theme.of(context).colorScheme.surface, borderRadius: BorderRadius.circular(22)),
    child: Column(children: [Icon(icon, color: Theme.of(context).hintColor, size: 28), const SizedBox(height: 10), Text(title, style: const TextStyle(fontWeight: FontWeight.w700)), const SizedBox(height: 4), Text(subtitle, style: TextStyle(color: Theme.of(context).hintColor, fontSize: 12))]));
}

class _Field extends StatelessWidget {
  const _Field({required this.controller, required this.label, this.keyboard});
  final TextEditingController controller; final String label; final TextInputType? keyboard;
  @override
  Widget build(BuildContext context) => CupertinoTextField(
    controller: controller, keyboardType: keyboard, placeholder: label, padding: const EdgeInsets.all(15),
    decoration: BoxDecoration(color: Theme.of(context).brightness == Brightness.dark ? const Color(0xFF303030) : const Color(0xFFEDEEF2), borderRadius: BorderRadius.circular(14)),
  );
}

class _ScrollPage extends StatelessWidget {
  const _ScrollPage({required this.children}); final List<Widget> children;
  @override
  Widget build(BuildContext context) => ListView(padding: const EdgeInsets.fromLTRB(20, 8, 20, 12), children: children);
}
