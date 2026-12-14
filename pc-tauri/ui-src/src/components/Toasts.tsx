/* 右下角 toast 队列 + 顶部剪贴板/隐私提示层
 *
 * v0.14：toast 是材质浮层（bg-matPopover + backdrop-blur-mat + shadow-pop），
 * 图标 16px，着色只用 ok / warn / danger。 */
import { AlertTriangle, CheckCircle2, Info, XCircle } from 'lucide-react';
import { useStore } from '../lib/store';
import { cls } from '../lib/utils';

const toneMap = {
  info: { icon: <Info size={16} />, cls: 'text-label2' },
  ok: { icon: <CheckCircle2 size={16} />, cls: 'text-ok' },
  warn: { icon: <AlertTriangle size={16} />, cls: 'text-warn' },
  error: { icon: <XCircle size={16} />, cls: 'text-danger' },
};

export function Toasts() {
  const toasts = useStore((s) => s.toasts);
  const dismiss = useStore((s) => s.dismissToast);

  return (
    <div className="pointer-events-none fixed right-4 bottom-4 z-[60] flex w-80 flex-col gap-2">
      {toasts.map((t) => {
        const m = toneMap[t.tone];
        return (
          <div
            key={t.id}
            data-testid="toast"
            onClick={() => dismiss(t.id)}
            className="pointer-events-auto flex animate-toast-in items-start gap-2.5 rounded-xl bg-matPopover px-4 py-2.5 text-body shadow-pop backdrop-blur-mat"
          >
            <span className={cls('mt-0.5 shrink-0', m.cls)}>{m.icon}</span>
            <p className="flex-1 leading-relaxed text-label">{t.text}</p>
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
    <div className="pointer-events-none absolute inset-0 z-20 flex items-center justify-center bg-bgwin">
      <div className="text-center">
        <div className="text-headline font-semibold text-label2">隐私模式已开启</div>
        <p className="mt-1 text-footnote text-label3">本机屏幕已对远端隐藏，右上角点击「隐私模式」可关闭</p>
      </div>
    </div>
  );
}
