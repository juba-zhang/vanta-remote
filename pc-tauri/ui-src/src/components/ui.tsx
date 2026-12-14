/* 基础 UI 原子组件 —— 0.13.0 Apple 语义重构
 *
 * 约束（改这个文件前先读完）：
 * 1. 只用 tokens.css 的 --sys-* 令牌，禁止裸色值、禁止彩色光晕阴影。
 * 2. 字号只用 Tailwind 的 text-large-title / title / headline / body / callout / footnote 六档。
 * 3. 圆角只用 rounded-xs/sm/md/lg/xl/2xl 六档。
 * 4. 命中区：桌面端 ≥28×28，行 ≥44 高；Switch 视觉 42×24，靠 -m-2 p-2 把命中区撑到 58×40。
 * 5. 组件文件名与导出名保持不变（pages/* 依赖），新增能力只做加法。
 */
import {
  type ButtonHTMLAttributes,
  type InputHTMLAttributes,
  type ReactNode,
  useEffect,
} from 'react';
import { X } from 'lucide-react';
import { cls } from '../lib/utils';

/* ---------------- 按钮 ---------------- */
type Variant = 'primary' | 'glass' | 'ghost' | 'danger' | 'plain';
type Size = 'sm' | 'md' | 'lg' | 'icon';

const variantClass: Record<Variant, string> = {
  // 实心主操作：Apple 用「填充色 + 白字」，不用外发光
  primary:
    'bg-accentFill text-white hover:brightness-110 active:brightness-95 disabled:bg-accentFill',
  // 次级：填充 1 + 发丝描边
  glass:
    'bg-fill1 text-label border border-sep hover:bg-fill2 active:bg-fill3',
  ghost: 'text-label2 hover:bg-fill1 hover:text-label active:bg-fill2',
  danger: 'bg-danger text-white hover:brightness-110 active:brightness-95',
  plain: 'text-label hover:bg-fill1 active:bg-fill2',
};

const sizeClass: Record<Size, string> = {
  sm: 'h-[28px] px-3 text-callout font-medium rounded-md gap-1.5',
  md: 'h-[32px] px-3.5 text-body font-medium rounded-md gap-2',
  lg: 'h-[40px] px-5 text-headline rounded-md gap-2',
  icon: 'h-[28px] w-[28px] rounded-md justify-center',
};

export function Button({
  variant = 'glass',
  size = 'md',
  className,
  children,
  ...rest
}: ButtonHTMLAttributes<HTMLButtonElement> & { variant?: Variant; size?: Size }) {
  return (
    <button
      type="button"
      {...rest}
      className={cls(
        'inline-flex shrink-0 select-none items-center justify-center whitespace-nowrap',
        'transition-[background-color,filter,color] duration-[var(--sys-dur-fast)] ease-standard',
        'disabled:opacity-40 disabled:pointer-events-none no-drag',
        variantClass[variant],
        sizeClass[size],
        className,
      )}
    >
      {children}
    </button>
  );
}

/* ---------------- 卡片 / 内容面 ----------------
 * 桌面端只有一层内容面：不要再往里套第二层卡片，用 ListGroup / Divider 分组。
 * v0.14：去掉 1px 描边，改用「受光边」内高光 + 极浅投影 —— 面才浮得起来。 */
export function Card({
  className,
  children,
  padded = true,
}: {
  className?: string;
  children: ReactNode;
  padded?: boolean;
}) {
  return (
    <section
      className={cls(
        'rounded-xl bg-content shadow-card',
        padded && 'p-6',
        className,
      )}
    >
      {children}
    </section>
  );
}

/* ---------------- 页面头 ----------------
 * 每页唯一的大标题（28px 窗口标题档）。页内小标题一律用 SectionTitle（15px）。 */
export function PageHeader({
  title,
  subtitle,
  actions,
  className,
}: {
  title: ReactNode;
  subtitle?: ReactNode;
  actions?: ReactNode;
  className?: string;
}) {
  return (
    <header className={cls('mb-7 flex items-start gap-4', className)}>
      <div className="min-w-0 flex-1">
        <h1 className="text-windowtitle text-label">{title}</h1>
        {subtitle ? (
          <p className="mt-1.5 max-w-[70ch] text-body leading-relaxed text-label3">{subtitle}</p>
        ) : null}
      </div>
      {actions ? <div className="flex shrink-0 items-center gap-2 pt-1.5">{actions}</div> : null}
    </header>
  );
}

export function SectionTitle({
  title,
  hint,
  right,
  className,
}: {
  title: ReactNode;
  hint?: ReactNode;
  right?: ReactNode;
  className?: string;
}) {
  return (
    <header className={cls('flex items-start gap-3', className)}>
      <div className="min-w-0 flex-1">
        <h2 className="text-headline text-label">{title}</h2>
        {hint ? <p className="mt-1 text-callout leading-relaxed text-label3">{hint}</p> : null}
      </div>
      {right ? <div className="shrink-0 pt-0.5">{right}</div> : null}
    </header>
  );
}

export function FieldLabel({ children, hint }: { children: ReactNode; hint?: ReactNode }) {
  return (
    <div className="mb-1.5 flex items-baseline justify-between gap-2">
      <label className="block text-callout font-medium text-label2">{children}</label>
      {hint ? <span className="text-footnote text-label3">{hint}</span> : null}
    </div>
  );
}

/* ---------------- 分组列表 ----------------
 * Apple 的分组方式：一个容器 + 行间发丝线，而不是每行一张卡。 */
export function ListGroup({
  title,
  footer,
  children,
  className,
  inset = true,
}: {
  title?: ReactNode;
  footer?: ReactNode;
  children: ReactNode;
  className?: string;
  inset?: boolean;
}) {
  return (
    <section className={cls('min-w-0', className)}>
      {title ? (
        <h3 className="mb-2.5 px-1 text-footnote font-medium uppercase tracking-[0.08em] text-label3">
          {title}
        </h3>
      ) : null}
      <div
        className={cls(
          'overflow-hidden rounded-xl bg-content shadow-card',
          inset ? 'divide-y divide-sep' : '',
        )}
      >
        {children}
      </div>
      {footer ? <p className="mt-2.5 px-1 text-footnote leading-relaxed text-label3">{footer}</p> : null}
    </section>
  );
}

export function ListRow({
  icon,
  iconTone = 'neutral',
  title,
  subtitle,
  trailing,
  onClick,
  testId,
  danger,
  className,
}: {
  icon?: ReactNode;
  iconTone?: 'neutral' | 'accent' | 'ok' | 'warn' | 'danger';
  title: ReactNode;
  subtitle?: ReactNode;
  trailing?: ReactNode;
  onClick?: () => void;
  testId?: string;
  danger?: boolean;
  className?: string;
}) {
  const tileClass = {
    neutral: 'bg-fill1 text-label2',
    accent: 'bg-accentSoft text-accentText',
    ok: 'bg-oksoft text-ok',
    warn: 'bg-warnsoft text-warn',
    danger: 'bg-dangersoft text-danger',
  }[danger ? 'danger' : iconTone];

  const body = (
    <>
      {icon ? (
        <span className={cls('grid h-8 w-8 shrink-0 place-items-center rounded-md', tileClass)}>
          {icon}
        </span>
      ) : null}
      <span className="min-w-0 flex-1">
        <span className={cls('block truncate text-body font-medium', danger ? 'text-danger' : 'text-label')}>
          {title}
        </span>
        {subtitle ? (
          <span className="mt-0.5 block truncate text-callout text-label3">{subtitle}</span>
        ) : null}
      </span>
      {trailing ? <span className="ml-2 flex shrink-0 items-center gap-2 text-label3">{trailing}</span> : null}
    </>
  );

  const base =
    'flex w-full min-h-[52px] items-center gap-3.5 px-4 py-3 text-left transition-colors duration-fast';
  if (!onClick) {
    return <div data-testid={testId} className={cls(base, className)}>{body}</div>;
  }
  return (
    <button
      type="button"
      data-testid={testId}
      onClick={onClick}
      className={cls(base, 'no-drag hover:bg-fill1 active:bg-fill2', className)}
    >
      {body}
    </button>
  );
}

export function Divider({ className }: { className?: string }) {
  return <div className={cls('h-px w-full bg-sep', className)} />;
}

/* ---------------- 数值磁贴 ---------------- */
export function Stat({
  label,
  value,
  unit,
  tone = 'default',
  className,
}: {
  label: ReactNode;
  value: ReactNode;
  unit?: ReactNode;
  tone?: 'default' | 'ok' | 'warn' | 'danger' | 'accent';
  className?: string;
}) {
  const toneClass = {
    default: 'text-label',
    ok: 'text-ok',
    warn: 'text-warn',
    danger: 'text-danger',
    accent: 'text-accentText',
  }[tone];
  return (
    <div className={cls('min-w-0', className)}>
      <div className="text-callout text-label3">{label}</div>
      <div className="mt-1.5 flex items-baseline gap-1.5">
        <span className={cls('tnum text-large-title', toneClass)}>{value}</span>
        {unit ? <span className="text-callout text-label3">{unit}</span> : null}
      </div>
    </div>
  );
}

/* ---------------- 徽标 ---------------- */
export function Badge({
  children,
  tone = 'neutral',
  className,
}: {
  children: ReactNode;
  tone?: 'neutral' | 'accent' | 'ok' | 'warn' | 'danger';
  className?: string;
}) {
  const toneClass = {
    neutral: 'bg-fill2 text-label2',
    accent: 'bg-accentSoft text-accentText',
    ok: 'bg-oksoft text-ok',
    warn: 'bg-warnsoft text-warn',
    danger: 'bg-dangersoft text-danger',
  }[tone];
  return (
    <span
      className={cls(
        'inline-flex h-[20px] items-center rounded-full px-2 text-footnote font-medium',
        toneClass,
        className,
      )}
    >
      {children}
    </span>
  );
}

/* ---------------- 开关 ---------------- */
export function Switch({
  checked,
  onChange,
  disabled,
  testId,
  label,
}: {
  checked: boolean;
  onChange: (v: boolean) => void;
  disabled?: boolean;
  testId?: string;
  label?: string;
}) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      aria-label={label}
      data-testid={testId}
      disabled={disabled}
      onClick={() => onChange(!checked)}
      /* -m-2 p-2：视觉 42×24，命中区 58×40（HIG 要求 macOS ≥28） */
      className={cls(
        'group -m-2 shrink-0 rounded-full p-2 no-drag',
        disabled && 'pointer-events-none opacity-40',
      )}
    >
      <span
        className={cls(
          'relative block h-[24px] w-[42px] rounded-full transition-colors duration-[var(--sys-dur-base)] ease-standard',
          checked ? 'bg-accent' : 'bg-[var(--sys-switch-off)]',
        )}
      >
        <span
          className={cls(
            'absolute left-[2px] top-[2px] block h-[20px] w-[20px] rounded-full bg-[color:var(--sys-switch-knob)] shadow-[0_1px_3px_var(--sys-knob-shadow)]',
            'transition-transform duration-[var(--sys-dur-base)] ease-standard',
            checked ? 'translate-x-[18px]' : 'translate-x-0',
          )}
        />
      </span>
    </button>
  );
}

/* ---------------- 文本输入 ---------------- */
export function TextInput({
  className,
  ...rest
}: InputHTMLAttributes<HTMLInputElement>) {
  return (
    <input
      {...rest}
      className={cls(
        'h-[34px] w-full rounded-md border border-sep bg-fill1 px-3 text-body text-label',
        'placeholder:text-label3 no-drag',
        'transition-colors duration-[var(--sys-dur-fast)]',
        'hover:border-sepstrong focus:border-accent focus:bg-content',
        className,
      )}
    />
  );
}

/* ---------------- 弹窗（sheet 语义） ----------------
 * 遮罩只压暗不磨砂：磨砂留给真正浮在内容之上的功能层，且一屏最多一处。 */
export function Modal({
  open,
  onClose,
  title,
  subtitle,
  children,
  width = 460,
  testId,
}: {
  open: boolean;
  onClose: () => void;
  title: ReactNode;
  subtitle?: ReactNode;
  children: ReactNode;
  width?: number;
  testId?: string;
}) {
  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [open, onClose]);

  if (!open) return null;
  return (
    <div
      role="dialog"
      aria-modal="true"
      className="fixed inset-0 z-50 flex items-center justify-center no-drag p-6"
    >
      <div
        className="absolute inset-0 bg-[var(--sys-scrim)]"
        onClick={onClose}
        aria-hidden="true"
      />
      <div
        data-testid={testId}
        style={{ width }}
        className="relative max-h-full animate-page-in overflow-y-auto rounded-2xl bg-matPopover p-6 shadow-modal backdrop-mat"
      >
        <div className="mb-5 flex items-start gap-3">
          <div className="min-w-0 flex-1">
            <h2 className="text-title text-label">{title}</h2>
            {subtitle ? (
              <p className="mt-1 text-body leading-relaxed text-label3">{subtitle}</p>
            ) : null}
          </div>
          <Button size="icon" variant="ghost" onClick={onClose} aria-label="关闭">
            <X size={15} />
          </Button>
        </div>
        {children}
      </div>
    </div>
  );
}

/* ---------------- 分段控件（macOS 风：28 高） ---------------- */
export function Segmented<T extends string | number>({
  value,
  options,
  onChange,
  testId,
}: {
  value: T;
  options: { value: T; label: string }[];
  onChange: (v: T) => void;
  testId?: string;
}) {
  const idx = Math.max(0, options.findIndex((o) => o.value === value));
  return (
    <div
      data-testid={testId}
      className="relative grid h-[28px] rounded-md border border-sep bg-fill1 p-[2px] no-drag"
      style={{ gridTemplateColumns: `repeat(${options.length}, 1fr)` }}
      role="tablist"
    >
      <div
        className="segmented-thumb absolute bottom-[2px] top-[2px] rounded-sm bg-content shadow-card"
        style={{
          width: `calc((100% - 4px) / ${options.length})`,
          transform: `translateX(${idx * 100}%)`,
        }}
      />
      {options.map((o) => (
        <button
          key={String(o.value)}
          type="button"
          role="tab"
          aria-selected={o.value === value}
          className={cls(
            'relative z-10 rounded-sm text-callout font-medium transition-colors duration-[var(--sys-dur-fast)]',
            o.value === value ? 'text-label' : 'text-label3 hover:text-label2',
          )}
          onClick={() => onChange(o.value)}
        >
          {o.label}
        </button>
      ))}
    </div>
  );
}

/* ---------------- 状态点（8px，只表达状态，不做装饰） ---------------- */
export function Dot({
  tone = 'ok',
  pulse = false,
}: {
  tone?: 'ok' | 'warn' | 'idle' | 'danger';
  pulse?: boolean;
}) {
  const map = { ok: 'bg-ok', warn: 'bg-warn', idle: 'bg-label3', danger: 'bg-danger' };
  return (
    <span
      aria-hidden="true"
      className={cls('inline-block h-[8px] w-[8px] shrink-0 rounded-full', map[tone], pulse && 'animate-pulse-dot')}
    />
  );
}

export function Kbd({ children }: { children: ReactNode }) {
  return (
    <kbd className="inline-flex h-[20px] min-w-[20px] items-center justify-center rounded-xs border border-sep bg-fill1 px-1.5 font-mono text-footnote text-label2">
      {children}
    </kbd>
  );
}

export function Empty({
  icon,
  title,
  hint,
  action,
}: {
  icon?: ReactNode;
  title: ReactNode;
  hint?: ReactNode;
  action?: ReactNode;
}) {
  return (
    <div className="flex flex-col items-center justify-center px-6 py-10 text-center">
      {icon ? <div className="mb-3 text-label3/80">{icon}</div> : null}
      <p className="text-body font-medium text-label2">{title}</p>
      {hint ? (
        <p className="mt-1 max-w-[42ch] text-callout leading-relaxed text-label3">{hint}</p>
      ) : null}
      {action ? <div className="mt-4">{action}</div> : null}
    </div>
  );
}
