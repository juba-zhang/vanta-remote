/* 右下角 toast 队列 + 顶部剪贴板/隐私提示层 */
import { AlertTriangle, CheckCircle2, Info, XCircle } from 'lucide-react';
import { useStore } from '../lib/store';
import { cls } from '../lib/utils';

const toneMap = {
  info: { icon: <Info size={15} />, cls: 'text-ink', ring: 'border-line' },
  ok: { icon: <CheckCircle2 size={15} />, cls: 'text-ink', ring: 'border-line' },
  warn: { icon: <AlertTriangle size={15} />, cls: 'text-ink', ring: 'border-warn/40' },
  error: { icon: <XCircle size={15} />, cls: 'text-ink', ring: 'border-danger/40' },
};

const iconColor = { info: 'text-brand', ok: 'text-ok', warn: 'text-warn', error: 'text-danger' };

export function Toasts() {
  const toasts = useStore((s) => s.toasts);
  const dismiss = useStore((s) => s.dismissToast);

  return (
    <div className="pointer-events-none fixed right-4 bottom-4 z-[60] flex w-[320px] flex-col gap-2">
      {toasts.map((t) => {
        const m = toneMap[t.tone];
        return (
          <div
            key={t.id}
            data-testid="toast"
            onClick={() => dismiss(t.id)}
            className={cls(
              'pointer-events-auto flex animate-toast-in items-start gap-2.5 rounded-xl border bg-surface/95 px-3.5 py-2.5 shadow-2xl backdrop-blur',
              m.ring,
            )}
          >
            <span className={cls('mt-[1px]', iconColor[t.tone])}>{m.icon}</span>
            <p className={cls('flex-1 text-[12.5px] leading-relaxed', m.cls)}>{t.text}</p>
          </div>
        );
      })}
    </div>
  );
}

/** 终端画面上的隐私 / 连接中覆盖层 */
export function PrivacyVeil() {
  const privacy = useStore((s) => s.privacy);
  const connected = useStore((s) => s.connected);
  if (!privacy || !connected) return null;
  return (
    <div className="pointer-events-none absolute inset-0 z-20 flex items-center justify-center bg-[#0c0e14]">
      <div className="text-center">
        <div className="text-[15px] font-semibold text-ink2">隐私模式已开启</div>
        <p className="mt-1 text-[12px] text-ink3">本机屏幕已对远端隐藏，右上角点击「隐私模式」可关闭</p>
      </div>
    </div>
  );
}
