/* 基础 UI 原子组件：按钮 / 卡片 / 标题 / 开关 / 弹窗 / 分段控件 / 图标块 / 数字磁贴 */
import { type ButtonHTMLAttributes, type ReactNode, useEffect } from 'react';
import { X } from 'lucide-react';
import { cls } from '../lib/utils';

/* ---------------- 按钮 ---------------- */
type Variant = 'primary' | 'glass' | 'ghost' | 'danger' | 'plain';
type Size = 'sm' | 'md' | 'lg' | 'icon';

const variantClass: Record<Variant, string> = {
  primary:
    'bg-brand text-white shadow-[0_6px_18px_rgba(59,130,246,0.28)] hover:brightness-110 active:brightness-95',
  glass:
    'bg-raised text-ink border border-line hover:bg-hover active:brightness-95',
  ghost: 'text-ink2 hover:bg-raised hover:text-ink',
  danger: 'bg-[#ff453a] text-white hover:brightness-110',
  plain: 'text-ink hover:bg-raised',
};

const sizeClass: Record<Size, string> = {
  sm: 'h-8 px-3 text-[12.5px] rounded-lg',
  md: 'h-10 px-4 text-[13.5px] rounded-xl',
  lg: 'h-12 px-6 text-[15px] rounded-xl2',
  icon: 'w-8 h-8 rounded-lg justify-center',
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
      {...rest}
      className={cls(
        'inline-flex items-center gap-1.5 select-none font-medium transition-all duration-150 no-drag',
        'disabled:opacity-45 disabled:pointer-events-none',
        variantClass[variant],
        sizeClass[size],
        className,
      )}
    >
      {children}
    </button>
  );
}

/* ---------------- 卡片 ---------------- */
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
        'bg-card border border-line rounded-xl2 shadow-[0_1px_0_rgba(255,255,255,0.04)_inset]',
        padded && 'p-5',
        className,
      )}
    >
      {children}
    </section>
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
        <h2 className="text-[13px] font-semibold tracking-wide text-ink">{title}</h2>
        {hint ? <p className="mt-0.5 text-[12px] leading-relaxed text-ink3">{hint}</p> : null}
      </div>
      {right ? <div className="shrink-0">{right}</div> : null}
    </header>
  );
}

export function FieldLabel({ children }: { children: ReactNode }) {
  return (
    <label className="block text-[12.5px] font-medium text-ink2 mb-1.5">
      {children}
    </label>
  );
}

/* ---------------- 开关 ---------------- */
export function Switch({
  checked,
  onChange,
  disabled,
  testId,
}: {
  checked: boolean;
  onChange: (v: boolean) => void;
  disabled?: boolean;
  testId?: string;
}) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      data-testid={testId}
      disabled={disabled}
      onClick={() => onChange(!checked)}
      className={cls(
        'relative h-[24px] w-[42px] shrink-0 rounded-full transition-colors duration-200 no-drag',
        checked ? 'bg-brand' : 'bg-[var(--switch-off)]',
        disabled && 'opacity-40 pointer-events-none',
      )}
    >
      <span
        className={cls(
          'absolute top-[2px] left-[2px] h-[20px] w-[20px] rounded-full bg-white shadow',
          'transition-transform duration-200',
          checked ? 'translate-x-[18px]' : 'translate-x-0',
        )}
      />
    </button>
  );
}

/* ---------------- 弹窗 ---------------- */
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
    <div className="fixed inset-0 z-50 flex items-center justify-center no-drag">
      <div className="absolute inset-0 bg-black/55 backdrop-blur-[2px]" onClick={onClose} />
      <div
        data-testid={testId}
        style={{ width }}
        className="relative animate-page-in bg-surface border border-line rounded-xl2 shadow-2xl p-5"
      >
        <div className="flex items-start gap-3 mb-4">
          <div className="min-w-0 flex-1">
            <div className="text-[15px] font-semibold text-ink">{title}</div>
            {subtitle ? <p className="mt-1 text-[12px] leading-relaxed text-ink3">{subtitle}</p> : null}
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

/* ---------------- 分段控件（macOS 风） ---------------- */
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
      className="relative grid rounded-[10px] bg-raised p-[3px] border border-line"
      style={{ gridTemplateColumns: `repeat(${options.length}, 1fr)` }}
    >
      <div
        className="absolute top-[3px] bottom-[3px] rounded-[8px] bg-surface shadow-[0_1px_4px_rgba(0,0,0,0.35)] transition-transform duration-200 ease-out"
        style={{
          width: `calc((100% - 6px) / ${options.length})`,
          transform: `translateX(${idx * 100}%)`,
        }}
      />
      {options.map((o) => (
        <button
          key={String(o.value)}
          type="button"
          className={cls(
            'relative z-10 h-[30px] rounded-[8px] text-[12.5px] font-medium transition-colors no-drag',
            o.value === value ? 'text-ink' : 'text-ink3 hover:text-ink2',
          )}
          onClick={() => onChange(o.value)}
        >
          {o.label}
        </button>
      ))}
    </div>
  );
}

/* ---------------- 状态点 ---------------- */
export function Dot({ tone = 'ok', pulse = false }: { tone?: 'ok' | 'warn' | 'idle' | 'danger'; pulse?: boolean }) {
  const map = { ok: 'bg-ok', warn: 'bg-warn', idle: 'bg-ink3', danger: 'bg-danger' };
  return <span className={cls('inline-block h-[7px] w-[7px] rounded-full', map[tone], pulse && 'animate-pulse-dot')} />;
}

export function Kbd({ children }: { children: ReactNode }) {
  return (
    <kbd className="inline-flex h-[20px] min-w-[20px] items-center justify-center rounded-[5px] border border-line bg-raised px-1.5 font-mono text-[11px] text-ink2">
      {children}
    </kbd>
  );
}

export function Empty({ icon, title, hint }: { icon?: ReactNode; title: ReactNode; hint?: ReactNode }) {
  return (
    <div className="flex flex-col items-center justify-center py-12 text-center">
      <div className="mb-3 text-ink3/70">{icon}</div>
      <p className="text-[13.5px] font-medium text-ink2">{title}</p>
      {hint ? <p className="mt-1 max-w-[360px] text-[12px] leading-relaxed text-ink3">{hint}</p> : null}
    </div>
  );
}
