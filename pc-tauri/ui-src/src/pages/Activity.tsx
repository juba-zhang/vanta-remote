/* 活动记录页：本机被控服务（识别码 / 验证码 / 开关）+ 最近 60 条活动日志 */
import { useEffect } from 'react';
import { Copy, Power, RefreshCw, ShieldCheck, Clock } from 'lucide-react';
import { useStore } from '../lib/store';
import { cls } from '../lib/utils';

export function ActivityPage() {
  const acct = useStore((s) => s.acct);
  const host = useStore((s) => s.host);
  const logs = useStore((s) => s.logs);
  const refreshHostStatus = useStore((s) => s.refreshHostStatus);
  const toggleHostService = useStore((s) => s.toggleHostService);
  const regenerateCode = useStore((s) => s.regenerateCode);
  const toast = useStore((s) => s.toast);

  useEffect(() => {
    void refreshHostStatus();
  }, [refreshHostStatus]);

  const myId = acct?.deviceId || host?.deviceId || '';
  const running = !!host?.running;

  const copy = (text: string, what: string) => {
    if (!text) return toast('暂无可复制内容', 'warn');
    void navigator.clipboard.writeText(text).then(() => toast(what + '已复制', 'ok'));
  };

  return (
    <div className="w-full">
      <div className="mb-4">
        <h1 className="text-windowtitle text-label">活动记录</h1>
        <p className="mt-1.5 text-callout text-label2">
          本机被控状态与最近 60 条连接、传输、被控事件。
        </p>
      </div>

      {/* 本机被控服务 */}
      <section className="rounded-xl bg-content p-4 shadow-panel">
        <div className="flex flex-wrap items-center gap-4">
          <div className="min-w-0 flex-1">
            <div className="flex items-center gap-1.5 text-tiny font-semibold tracking-[0.08em] text-label3">
              <ShieldCheck size={12} className="text-accentText" /> 本机 · 被控端
            </div>
            <div className="mt-1.5 flex items-center gap-2">
              <span className="truncate text-section font-semibold tracking-[-0.01em] text-label">
                {host?.device || '本机'}
              </span>
              <span
                className={cls(
                  'flex h-[22px] items-center gap-1.5 rounded-full px-2 text-footnote font-semibold',
                  running ? 'bg-oksoft text-ok' : 'bg-fill2 text-label2',
                )}
              >
                <span className={cls('h-[5px] w-[5px] rounded-full', running ? 'bg-ok' : 'bg-label3')} />
                {running ? '运行中' : '已停止'}
              </span>
            </div>
            <button
              type="button"
              onClick={() => copy(myId, '设备识别码')}
              className="mt-1 flex items-center gap-1.5 font-mono text-footnote text-label2 hover:text-label"
            >
              {myId || '未登录，本地模式下无识别码'}
              {myId ? <Copy size={12} className="text-label3" /> : null}
            </button>
          </div>

          <div className="flex items-center gap-2">
            <div className="rounded-[10px] bg-fill1 px-3 py-2">
              <div className="text-tiny text-label3">连接验证码</div>
              <div className="mt-0.5 flex items-center gap-2">
                <span className="tnum font-mono text-title tracking-[0.16em] text-label">
                  {running ? host?.pin || '——' : '······'}
                </span>
                <button
                  type="button"
                  title="刷新验证码"
                  aria-label="刷新验证码"
                  onClick={() => void regenerateCode()}
                  className="rounded-xs p-0.5 text-label3 transition-colors hover:text-label"
                >
                  <RefreshCw size={13} />
                </button>
              </div>
            </div>

            <button
              type="button"
              onClick={() => void toggleHostService()}
              data-testid="activity-host-switch"
              className={cls(
                'flex h-[34px] items-center gap-1.5 rounded-[10px] px-3 text-callout font-semibold transition-colors duration-fast',
                running ? 'bg-fill2 text-label hover:bg-fill3' : 'bg-accent text-white shadow-btn hover:brightness-110',
              )}
            >
              <Power size={14} />
              {running ? '停止被控服务' : '开启被控服务'}
            </button>
          </div>
        </div>
      </section>

      {/* 活动日志 */}
      <section className="mt-4 overflow-hidden rounded-xl bg-content shadow-panel">
        <div className="flex items-baseline gap-2 px-4 pb-2.5 pt-4">
          <h2 className="text-section tracking-[-0.01em] text-label">活动日志</h2>
          <span className="text-sub text-label3">最近 {logs.length} 条</span>
          <span className="ml-auto flex items-center gap-1 text-footnote text-label3">
            <Clock size={12} /> 实时
          </span>
        </div>
        {logs.length === 0 ? (
          <p className="border-t-[0.5px] border-hairline px-4 py-8 text-center text-callout text-label3">
            还没有活动记录
          </p>
        ) : (
          <div className="border-t-[0.5px] border-hairline">
            {logs.map((l) => (
              <div
                key={l.id}
                className="flex min-h-[36px] items-center gap-3 border-b-[0.5px] border-hairline px-4 py-1.5 last:border-b-0 hover:bg-fill1"
              >
                <span className="tnum w-[64px] shrink-0 font-mono text-footnote text-label3">{l.at}</span>
                <span className="h-[5px] w-[5px] shrink-0 rounded-full bg-accent" aria-hidden="true" />
                <span className="truncate text-callout text-label2">{l.text}</span>
              </div>
            ))}
          </div>
        )}
      </section>
    </div>
  );
}
