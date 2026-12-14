/// VANTA 安卓端 · iOS 风格基础控件（2.6.0 设计重构）
///
/// 目的：把「卡片套卡片 + 半档字号 + 硬编码颜色」收敛成一组有约束的原子控件。
/// 所有颜色/字号/圆角/间距都来自 `design/vanta_tokens.dart`，本文件不出现任何色值字面量。
///
/// 结构对应 iOS 设置页：
///   VantaSectionHeader  —— 分组标题（13pt 三级文字，可带「全部设备 →」这类动作）
///   VantaGroup          —— 分组容器（圆角 14 的内容面，子项之间自动加分隔线）
///   VantaRow            —— 标准行（≥52pt 高，左标题 + 可选中副标题 + 尾随控件）
///   VantaSwitchRow      —— 行 + CupertinoSwitch
///   VantaInfoRow        —— 左标签 / 右值（等宽），用于验证码、编码器、延迟
///   VantaButton         —— 主/次/纯文字按钮（50 / 44 / 32 高，按压有缩放反馈）
///
/// 规则：一个分组里**不要**再放卡片；层级只靠「底色差 + 分隔线 + 字号跨度」表达。
library vanta_ui;

import 'package:flutter/cupertino.dart';
import 'package:flutter/material.dart';

import 'vanta_tokens.dart';

/* ========================= 页头 ========================= */

/// 页面标题：大标题 + 一行说明 + 右侧动作（iOS 大标题规范 34pt，此处 28 适配手机宽度）。
class VantaPageTitle extends StatelessWidget {
  const VantaPageTitle({
    super.key,
    required this.title,
    this.subtitle,
    this.trailing,
    this.leading,
    this.compact = false,
  });

  final String title;
  final String? subtitle;
  final Widget? trailing;
  final Widget? leading;
  final bool compact;

  @override
  Widget build(BuildContext context) {
    final t = VantaTokens.of(Theme.of(context).brightness == Brightness.dark);
    return Padding(
      padding: const EdgeInsets.only(bottom: VantaSpace.s5),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.center,
        children: [
          if (leading != null) ...[leading!, const SizedBox(width: VantaSpace.s3)],
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  title,
                  style: (compact ? VantaType.sectionTitle : VantaType.pageTitle)
                      .copyWith(color: t.label),
                ),
                if (subtitle != null) ...[
                  const SizedBox(height: 2),
                  Text(
                    subtitle!,
                    style: VantaType.footnoteText.copyWith(color: t.label3),
                  ),
                ],
              ],
            ),
          ),
          if (trailing != null) trailing!,
        ],
      ),
    );
  }
}

/* ========================= 分组 ========================= */

/// 分组标题行。`action` 是右侧的文字按钮（如「全部设备 →」）。
class VantaSectionHeader extends StatelessWidget {
  const VantaSectionHeader({
    super.key,
    required this.title,
    this.footer,
    this.action,
    this.onAction,
  });

  final String title;
  final String? footer;
  final String? action;
  final VoidCallback? onAction;

  @override
  Widget build(BuildContext context) {
    final t = VantaTokens.of(Theme.of(context).brightness == Brightness.dark);
    return Padding(
      padding: const EdgeInsets.fromLTRB(VantaSpace.s4, 0, VantaSpace.s4, VantaSpace.s2),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Expanded(
                child: Text(
                  title,
                  style: VantaType.footnoteText.copyWith(color: t.label3),
                ),
              ),
              if (action != null)
                GestureDetector(
                  behavior: HitTestBehavior.opaque,
                  onTap: onAction,
                  child: Padding(
                    padding: const EdgeInsets.symmetric(vertical: VantaSpace.s1, horizontal: 2),
                    child: Text(
                      action!,
                      style: VantaType.footnoteText.copyWith(
                        color: t.accentText,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                  ),
                ),
            ],
          ),
          if (footer != null) ...[
            const SizedBox(height: 2),
            Text(footer!, style: VantaType.caption.copyWith(color: t.label3)),
          ],
        ],
      ),
    );
  }
}

/// 分组容器：圆角 14 的内容面，子项之间自动插入分隔线（行内缩进 16，满宽子项不缩进）。
class VantaGroup extends StatelessWidget {
  const VantaGroup({super.key, required this.children, this.insetDividers = true});

  final List<Widget> children;
  final bool insetDividers;

  @override
  Widget build(BuildContext context) {
    final t = VantaTokens.of(Theme.of(context).brightness == Brightness.dark);
    final rows = <Widget>[];
    for (var i = 0; i < children.length; i++) {
      if (i > 0) rows.add(VantaDivider(inset: insetDividers ? VantaSpace.s4 : 0));
      rows.add(children[i]);
    }
    return Container(
      decoration: BoxDecoration(
        color: t.card,
        borderRadius: VantaRadius.brMd,
      ),
      clipBehavior: Clip.antiAlias,
      child: Column(children: rows),
    );
  }
}

/// 分隔线：0.5 逻辑像素，颜色取 `separator`。
class VantaDivider extends StatelessWidget {
  const VantaDivider({super.key, this.inset = 0});

  final double inset;

  @override
  Widget build(BuildContext context) {
    final t = VantaTokens.of(Theme.of(context).brightness == Brightness.dark);
    return Container(
      height: 0.5,
      margin: EdgeInsets.only(left: inset),
      color: t.separator,
    );
  }
}

/* ========================= 行 ========================= */

/// 标准行：左标题 + 可选副标题 + 尾随控件；`onTap` 提供 44pt 以上命中区。
class VantaRow extends StatelessWidget {
  const VantaRow({
    super.key,
    required this.title,
    this.subtitle,
    this.subtitleColor,
    this.leading,
    this.trailing,
    this.onTap,
    this.danger = false,
    this.titleStyle,
    this.padding,
    this.minHeight = VantaControl.row,
  });

  final String title;
  final String? subtitle;
  final Color? subtitleColor;
  final Widget? leading;
  final Widget? trailing;
  final VoidCallback? onTap;
  final bool danger;
  final TextStyle? titleStyle;
  final EdgeInsets? padding;
  final double minHeight;

  @override
  Widget build(BuildContext context) {
    final t = VantaTokens.of(Theme.of(context).brightness == Brightness.dark);
    final content = Container(
      constraints: BoxConstraints(minHeight: minHeight),
      padding: padding ??
          const EdgeInsets.symmetric(horizontal: VantaSpace.s4, vertical: VantaSpace.s3),
      child: Row(
        children: [
          if (leading != null) ...[leading!, const SizedBox(width: VantaSpace.s3)],
          Expanded(
            child: Column(
              mainAxisAlignment: MainAxisAlignment.center,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  title,
                  style: (titleStyle ?? VantaType.rowTitle)
                      .copyWith(color: danger ? t.danger : t.label),
                ),
                if (subtitle != null) ...[
                  const SizedBox(height: 2),
                  Text(
                    subtitle!,
                    style: VantaType.footnoteText.copyWith(color: subtitleColor ?? t.label2),
                  ),
                ],
              ],
            ),
          ),
          if (trailing != null) ...[
            const SizedBox(width: VantaSpace.s2),
            trailing!,
          ],
        ],
      ),
    );

    if (onTap == null) return content;
    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTap: onTap,
      child: content,
    );
  }
}

/// 开关行：整行可点（不需要精确点中小开关），视觉开关尺寸保持 42×24。
class VantaSwitchRow extends StatelessWidget {
  const VantaSwitchRow({
    super.key,
    required this.title,
    required this.value,
    required this.onChanged,
    this.subtitle,
    this.subtitleColor,
  });

  final String title;
  final String? subtitle;
  final Color? subtitleColor;
  final bool value;
  final ValueChanged<bool> onChanged;

  @override
  Widget build(BuildContext context) {
    final t = VantaTokens.of(Theme.of(context).brightness == Brightness.dark);
    return VantaRow(
      title: title,
      subtitle: subtitle,
      subtitleColor: subtitleColor,
      trailing: CupertinoSwitch(
        value: value,
        activeColor: t.accentFill,
        onChanged: onChanged,
      ),
      onTap: () => onChanged(!value),
    );
  }
}

/// 左标签 / 右值：值支持等宽（识别码、验证码、编码器名）。
class VantaInfoRow extends StatelessWidget {
  const VantaInfoRow({
    super.key,
    required this.label,
    required this.value,
    this.mono = false,
    this.valueColor,
    this.trailing,
    this.onTap,
    this.minHeight = 46,
  });

  final String label;
  final String value;
  final bool mono;
  final Color? valueColor;
  final Widget? trailing;
  final VoidCallback? onTap;
  final double minHeight;

  @override
  Widget build(BuildContext context) {
    final t = VantaTokens.of(Theme.of(context).brightness == Brightness.dark);
    return VantaRow(
      title: label,
      minHeight: minHeight,
      onTap: onTap,
      titleStyle: VantaType.rowTitle.copyWith(fontSize: VantaType.subhead),
      trailing: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 190),
            child: Text(
              value,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              textAlign: TextAlign.right,
              style: (mono ? VantaType.mono : VantaType.secondary).copyWith(
                color: valueColor ?? t.label2,
                fontWeight: mono ? FontWeight.w600 : FontWeight.w400,
              ),
            ),
          ),
          if (trailing != null) ...[const SizedBox(width: VantaSpace.s2), trailing!],
        ],
      ),
    );
  }
}

/// 小徽标：状态、版本、模式。
class VantaBadge extends StatelessWidget {
  const VantaBadge({super.key, required this.text, this.tone = VantaTone.neutral});

  final String text;
  final VantaTone tone;

  @override
  Widget build(BuildContext context) {
    final t = VantaTokens.of(Theme.of(context).brightness == Brightness.dark);
    final (bg, fg) = switch (tone) {
      VantaTone.neutral => (t.fill2, t.label2),
      VantaTone.accent => (t.accentSoft, t.accentText),
      VantaTone.ok => (t.okSoft, t.ok),
      VantaTone.warn => (t.warnSoft, t.warn),
      VantaTone.danger => (t.dangerSoft, t.danger),
    };
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: VantaSpace.s2, vertical: 3),
      decoration: BoxDecoration(color: bg, borderRadius: BorderRadius.circular(VantaRadius.sm)),
      child: Text(
        text,
        style: VantaType.caption.copyWith(color: fg, fontWeight: FontWeight.w600),
      ),
    );
  }
}

enum VantaTone { neutral, accent, ok, warn, danger }

/* ========================= 按钮 ========================= */

enum VantaButtonVariant { primary, secondary, plain, danger }
enum VantaButtonSize { large, regular, small }

/// 按钮：primary = 50pt 实心（唯一强调色块）；secondary = 填充块；plain = 纯文字。
/// 按压用 0.98 缩放 + 亮度变化，不使用外发光（装饰 > 信息 的边界）。
class VantaButton extends StatefulWidget {
  const VantaButton({
    super.key,
    required this.label,
    this.onPressed,
    this.icon,
    this.variant = VantaButtonVariant.primary,
    this.size = VantaButtonSize.large,
    this.expand = true,
  });

  final String label;
  final VoidCallback? onPressed;
  final IconData? icon;
  final VantaButtonVariant variant;
  final VantaButtonSize size;
  final bool expand;

  @override
  State<VantaButton> createState() => _VantaButtonState();
}

class _VantaButtonState extends State<VantaButton> {
  bool _down = false;

  @override
  Widget build(BuildContext context) {
    final t = VantaTokens.of(Theme.of(context).brightness == Brightness.dark);
    final enabled = widget.onPressed != null;
    final height = switch (widget.size) {
      VantaButtonSize.large => VantaControl.buttonLarge,
      VantaButtonSize.regular => VantaControl.buttonRegular,
      VantaButtonSize.small => VantaControl.buttonSmall,
    };
    final radius = switch (widget.size) {
      VantaButtonSize.large => VantaRadius.brMd,
      VantaButtonSize.regular => VantaRadius.brSm,
      VantaButtonSize.small => VantaRadius.brSm,
    };
    final (bg, fg, borderCol) = switch (widget.variant) {
      VantaButtonVariant.primary => (t.accentFill, t.onAccent, null),
      VantaButtonVariant.secondary => (t.fill2, t.label, null),
      VantaButtonVariant.plain => (t.bg.withAlpha(0), t.accentText, null),
      VantaButtonVariant.danger => (t.dangerSoft, t.danger, null),
    };
    final textStyle = switch (widget.size) {
      VantaButtonSize.large => VantaType.cardTitle,
      VantaButtonSize.regular => VantaType.secondary.copyWith(fontWeight: FontWeight.w600),
      VantaButtonSize.small => VantaType.footnoteText.copyWith(fontWeight: FontWeight.w600),
    };

    final child = Container(
      height: height,
      alignment: Alignment.center,
      padding: EdgeInsets.symmetric(
        horizontal: widget.size == VantaButtonSize.small ? VantaSpace.s3 : VantaSpace.s4,
      ),
      decoration: BoxDecoration(
        color: enabled ? (_down ? Color.alphaBlend(t.pressOverlay, bg) : bg) : bg.withAlpha(115),
        borderRadius: radius,
        border: borderCol == null ? null : Border.all(color: borderCol),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        mainAxisAlignment: MainAxisAlignment.center,
        children: [
          if (widget.icon != null) ...[
            Icon(widget.icon, size: widget.size == VantaButtonSize.large ? 19 : 16, color: fg),
            const SizedBox(width: VantaSpace.s2),
          ],
          Text(widget.label, style: textStyle.copyWith(color: fg)),
        ],
      ),
    );

    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTapDown: enabled ? (_) => setState(() => _down = true) : null,
      onTapCancel: enabled ? () => setState(() => _down = false) : null,
      onTapUp: enabled ? (_) => setState(() => _down = false) : null,
      onTap: widget.onPressed,
      child: AnimatedScale(
        scale: _down ? 0.98 : 1,
        duration: VantaMotion.fast,
        curve: VantaMotion.out,
        child: widget.expand ? SizedBox(width: double.infinity, child: child) : child,
      ),
    );
  }
}

/* ========================= 输入 ========================= */

/// 输入框容器：iOS 分组内输入行的统一外观（fill1 底、无边框、14 圆角）。
class VantaInputField extends StatelessWidget {
  const VantaInputField({super.key, required this.child, this.trailing});

  final Widget child;
  final Widget? trailing;

  @override
  Widget build(BuildContext context) {
    final t = VantaTokens.of(Theme.of(context).brightness == Brightness.dark);
    return Container(
      decoration: BoxDecoration(
        color: t.fill1,
        borderRadius: BorderRadius.circular(VantaRadius.sm),
      ),
      padding: const EdgeInsets.symmetric(horizontal: VantaSpace.s3),
      child: Row(
        children: [
          Expanded(child: child),
          if (trailing != null) trailing!,
        ],
      ),
    );
  }
}

/// 等宽数字样式快捷入口。
TextStyle vantaMono(Color color, {double size = VantaType.subhead, double spacing = 0}) =>
    TextStyle(
      fontSize: size,
      height: 20 / size,
      fontFamily: 'monospace',
      letterSpacing: spacing,
      fontWeight: FontWeight.w600,
      color: color,
      fontFeatures: const [FontFeature.tabularFigures()],
    );
