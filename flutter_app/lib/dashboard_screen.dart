/// VANTA 安卓端 · 控制中心（2.6.0 参考实现）
///
/// 结构改为 iOS 设置页式的分组列表：
///   大标题 → 「发起连接」分组 + 主按钮 → 「本机被控」分组 → 「运行状态」分组 → 「最近连接」分组
/// 关键改动：
///   1. 取消「卡片套卡片」：连接表单与本机信息各自只有一个内容面，靠分隔线切分。
///   2. 字号只用 VantaType 档位（17 / 15 / 13 / 12），不再出现 11.5 / 12.5 / 13.5 / 15.5。
///   3. 圆角只用 VantaRadius（分组 14，按钮 14，输入 10），不再出现 11 / 16 / 20 混排。
///   4. 品牌图标由渐变改实色（与 2.4.5「不铺渐变柔光」一致）。
///   5. 强调色只出现两次：主按钮 + 验证码数字，其余状态用 ok/danger 语义色。
library vanta_dashboard;

import 'dart:math' as math;

import 'package:flutter/cupertino.dart';
import 'package:flutter/material.dart' show Icon, TextField, InputDecoration,
    InputBorder, TextInputAction, TextInputType, RefreshIndicator;
import 'package:flutter/services.dart';

import 'main.dart' show VantaController;
import 'design/vanta_tokens.dart';
import 'design/vanta_ui.dart';
import 'ui/adaptive.dart';

class VantaDashboardTab extends StatefulWidget {
  const VantaDashboardTab({
    super.key,
    required this.isDark,
    required this.ctrl,
    required this.onToast,
    required this.onSwitchTab,
  });

  final bool isDark;
  final VantaController ctrl;
  final ValueChanged<String> onToast;
  final ValueChanged<int> onSwitchTab;

  @override
  State<VantaDashboardTab> createState() => _VantaDashboardTabState();
}

class _VantaDashboardTabState extends State<VantaDashboardTab> {
  final TextEditingController _idCtrl = TextEditingController();
  final TextEditingController _pinCtrl = TextEditingController();
  bool _showPinField = false;

  VantaTokens get t => VantaTokens.of(widget.isDark);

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

  Future<void> _paste() async {
    final data = await Clipboard.getData(Clipboard.kTextPlain);
    final text = data?.text?.trim();
    if (text == null || text.isEmpty) {
      widget.onToast('剪贴板里没有可用的识别码');
      return;
    }
    _idCtrl.text = text;
    HapticFeedback.selectionClick();
    widget.onToast('已粘贴识别码');
  }

  void _connect() {
    final target = _idCtrl.text.trim();
    if (target.isEmpty) {
      widget.onToast('请先输入对方设备识别码');
      return;
    }
    HapticFeedback.mediumImpact();
    widget.ctrl.connectToTarget(deviceId: target, pin: _pinCtrl.text.trim());
  }

  @override
  Widget build(BuildContext context) {
    final ctrl = widget.ctrl;
    final online = ctrl.devices.where((d) => d.online).length;
    final twoPane = VantaAdaptive.isWide(context);

    /* ---------------- 发起连接 ---------------- */
    final connectBlock = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        VantaSectionHeader(
          title: '发起连接',
          action: _showPinField ? '收起验证码' : '填 6 位验证码',
          onAction: () => setState(() => _showPinField = !_showPinField),
        ),
        VantaGroup(
          children: [
            Padding(
              padding: const EdgeInsets.all(VantaSpace.s3),
              child: VantaInputField(
                trailing: CupertinoButton(
                  padding: EdgeInsets.zero,
                  minSize: 0,
                  onPressed: _paste,
                  child: Padding(
                    padding: const EdgeInsets.only(left: VantaSpace.s2),
                    child: Icon(CupertinoIcons.doc_on_clipboard,
                        size: 19, color: t.label2),
                  ),
                ),
                child: TextField(
                  controller: _idCtrl,
                  autocorrect: false,
                  textInputAction:
                      _showPinField ? TextInputAction.next : TextInputAction.done,
                  onSubmitted: (_) => _connect(),
                  style: vantaMono(t.label, size: VantaType.callout),
                  decoration: InputDecoration(
                    isDense: true,
                    border: InputBorder.none,
                    hintText: '对方设备识别码',
                    hintStyle: VantaType.secondary.copyWith(color: t.label3),
                    contentPadding: const EdgeInsets.symmetric(vertical: 13),
                  ),
                ),
              ),
            ),
            if (_showPinField)
              Padding(
                padding: const EdgeInsets.fromLTRB(
                    VantaSpace.s3, 0, VantaSpace.s3, VantaSpace.s3),
                child: VantaInputField(
                  child: TextField(
                    controller: _pinCtrl,
                    keyboardType: TextInputType.number,
                    maxLength: 6,
                    onSubmitted: (_) => _connect(),
                    style: vantaMono(t.label,
                        size: VantaType.cardTitle.fontSize!, spacing: 4),
                    decoration: InputDecoration(
                      isDense: true,
                      counterText: '',
                      border: InputBorder.none,
                      hintText: '6 位动态验证码（同账号可留空）',
                      hintStyle:
                          VantaType.footnoteText.copyWith(color: t.label3),
                      contentPadding: const EdgeInsets.symmetric(vertical: 13),
                    ),
                  ),
                ),
              ),
          ],
        ),
        const SizedBox(height: VantaSpace.s3),
        VantaButton(
          label: '立即发起连接',
          icon: CupertinoIcons.arrow_right_circle_fill,
          onPressed: _connect,
        ),
      ],
    );

    /* ---------------- 本机被控 + 运行状态 + 最近连接 ---------------- */
    final hostBlock = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        const VantaSectionHeader(title: '本机被控'),
        VantaGroup(
          children: [
            VantaSwitchRow(
              title: '允许远程控制本机',
              subtitle: ctrl.hostRunning ? '守护进程运行中，等待接入' : '服务未启动',
              subtitleColor: ctrl.hostRunning ? t.ok : t.label2,
              value: ctrl.hostRunning,
              onChanged: (_) async {
                HapticFeedback.lightImpact();
                await ctrl.toggleHostService();
              },
            ),
            VantaInfoRow(
              label: '本机识别码',
              value: ctrl.localDeviceId,
              mono: true,
              valueColor: t.label,
              onTap: () => _copy(ctrl.localDeviceId, '已复制本机识别码'),
              trailing: Icon(CupertinoIcons.doc_on_doc, size: 17, color: t.accentText),
            ),
            VantaInfoRow(
              label: '安全验证码',
              value: ctrl.hostRunning ? ctrl.verifyCode : '未启动',
              mono: true,
              valueColor: ctrl.hostRunning ? t.accentText : t.label3,
              trailing: Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  _iconAction(
                    CupertinoIcons.refresh,
                    t.label2,
                    () {
                      HapticFeedback.lightImpact();
                      ctrl.refreshVerifyCode();
                      widget.onToast('已生成新的动态验证码');
                    },
                  ),
                  const SizedBox(width: VantaSpace.s2),
                  _iconAction(
                    CupertinoIcons.share,
                    t.accentText,
                    () {
                      if (ctrl.localDeviceId == '—') {
                        widget.onToast('请先登录账号获取本机识别码');
                        return;
                      }
                      _copy(
                        'VANTA 远程协助邀请\n设备识别码：${ctrl.localDeviceId}\n验证码：${ctrl.verifyCode}',
                        '已复制识别码与验证码',
                      );
                    },
                  ),
                ],
              ),
            ),
            _ModeRow(
              tokens: t,
              mode: ctrl.hostMode,
              onChanged: (v) {
                HapticFeedback.selectionClick();
                ctrl.setHostMode(v);
              },
            ),
          ],
        ),
        const SizedBox(height: VantaSpace.s7),

        /* ---------------- 运行状态 ---------------- */
        const VantaSectionHeader(title: '运行状态'),
        VantaGroup(
          children: [
            VantaInfoRow(
              label: '在线设备',
              value: '$online / ${ctrl.devices.length} 台',
              valueColor: t.label,
            ),
            VantaInfoRow(
              label: '硬件解码',
              value: ctrl.codecIndex == 1 ? 'H.265 · 零拷贝' : 'H.264 · 零拷贝',
            ),
            VantaInfoRow(
              label: '账号',
              value: ctrl.loggedIn ? '已登录' : '未登录',
              valueColor: ctrl.loggedIn ? t.ok : t.label3,
              trailing: Icon(CupertinoIcons.chevron_right, size: 15, color: t.label3),
              onTap: () => widget.onSwitchTab(2),
            ),
          ],
        ),

        /* ---------------- 最近连接 ---------------- */
        if (ctrl.recents.isNotEmpty) ...[
          const SizedBox(height: VantaSpace.s7),
          VantaSectionHeader(
            title: '最近连接',
            action: '全部设备',
            onAction: () => widget.onSwitchTab(1),
          ),
          VantaGroup(
            children: [
              for (final rec in ctrl.recents.take(3))
                VantaRow(
                  minHeight: 58,
                  title: rec.name,
                  subtitle:
                      '${rec.id.substring(0, math.min(12, rec.id.length))}…  ·  ${rec.timeLabel}',
                  leading: _glyphTile(CupertinoIcons.desktopcomputer),
                  onTap: () => ctrl.connectToTarget(
                    deviceId: rec.id,
                    deviceName: rec.name,
                  ),
                  trailing: VantaButton(
                    label: '重连',
                    size: VantaButtonSize.small,
                    variant: VantaButtonVariant.secondary,
                    expand: false,
                    onPressed: () => ctrl.connectToTarget(
                      deviceId: rec.id,
                      deviceName: rec.name,
                    ),
                  ),
                ),
            ],
          ),
        ],
      ],
    );

    return RefreshIndicator(
      onRefresh: ctrl.syncNativeState,
      color: t.accent,
      backgroundColor: t.card,
      child: ListView(
        padding: VantaAdaptive.pageInsets(
          context,
          top: MediaQuery.of(context).padding.top + VantaControl.appBar + 8,
          bottom: 120,
          twoPane: twoPane,
        ),
        children: [
          /* ---------------- 页头 ---------------- */
          VantaPageTitle(
            title: '远程控制',
            subtitle: 'ChaCha20-Poly1305 端到端加密',
            trailing: VantaBadge(
              text: ctrl.hostRunning ? '被控中' : '待机',
              tone: ctrl.hostRunning ? VantaTone.ok : VantaTone.neutral,
            ),
          ),

          // 宽屏（≥900dp）左右两栏：左发起连接，右本机被控 + 运行状态 + 最近连接；
          // 手机 / 窄屏保持原单栏顺序。
          if (twoPane)
            Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Expanded(child: connectBlock),
                const SizedBox(width: 20),
                Expanded(child: hostBlock),
              ],
            )
          else ...[
            connectBlock,
            const SizedBox(height: VantaSpace.s7),
            hostBlock,
          ],
        ],
      ),
    );
  }

  /* ---------------- 小组件 ---------------- */

  Widget _glyphTile(IconData icon) => Container(
        width: 34,
        height: 34,
        decoration: BoxDecoration(
          color: t.fill2,
          borderRadius: BorderRadius.circular(VantaRadius.sm - 1),
        ),
        child: Icon(icon, size: 18, color: t.label2),
      );

  Widget _iconAction(IconData icon, Color color, VoidCallback onTap) => GestureDetector(
        behavior: HitTestBehavior.opaque,
        onTap: onTap,
        child: Padding(
          padding: const EdgeInsets.all(VantaSpace.s2),
          child: Icon(icon, size: 18, color: color),
        ),
      );
}

/// 传输方式行：标签 + 说明在左，分段控件占满整行（iOS 里叫 selection control）。
class _ModeRow extends StatelessWidget {
  const _ModeRow({required this.tokens, required this.mode, required this.onChanged});

  final VantaTokens tokens;
  final String mode;
  final ValueChanged<String> onChanged;

  @override
  Widget build(BuildContext context) {
    final t = tokens;
    final groupValue = mode == 'lan' ? 1 : (mode == 'relay' ? 2 : 0);
    final hint = switch (mode) {
      'lan' => '仅局域网直连',
      'relay' => '公网中继',
      _ => '局域网优先，失败走中继',
    };
    return Padding(
      padding: const EdgeInsets.fromLTRB(
          VantaSpace.s4, VantaSpace.s3, VantaSpace.s4, VantaSpace.s3),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Text('传输方式', style: VantaType.rowTitle.copyWith(color: t.label)),
              const Spacer(),
              Text(hint, style: VantaType.footnoteText.copyWith(color: t.label3)),
            ],
          ),
          const SizedBox(height: VantaSpace.s2),
          CupertinoSlidingSegmentedControl<int>(
            groupValue: groupValue,
            backgroundColor: t.fill1,
            thumbColor: t.card,
            padding: const EdgeInsets.all(2),
            children: {
              0: _segLabel('自动', groupValue == 0, t),
              1: _segLabel('局域网', groupValue == 1, t),
              2: _segLabel('中继', groupValue == 2, t),
            },
            onValueChanged: (v) {
              if (v == null) return;
              onChanged(v == 1 ? 'lan' : (v == 2 ? 'relay' : 'auto'));
            },
          ),
        ],
      ),
    );
  }

  Widget _segLabel(String text, bool selected, VantaTokens t) => Padding(
        padding: const EdgeInsets.symmetric(horizontal: VantaSpace.s2, vertical: 6),
        child: Text(
          text,
          style: VantaType.footnoteText.copyWith(
            fontWeight: FontWeight.w600,
            color: selected ? t.label : t.label2,
          ),
        ),
      );
}
