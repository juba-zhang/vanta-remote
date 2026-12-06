/* 侧边栏：品牌 + 主导航 + 本机状态卡 + 底部设置/主题 */
import {
  FolderDown,
  Gauge,
  Monitor,
  Settings2,
  Share2,
  Smartphone,
  Sparkles,
} from 'lucide-react';
import { useStore } from '../lib/store';
import { cls } from '../lib/utils';
import type { PageKey } from '../lib/types';
import { Dot } from './ui';

const NAV: { key: PageKey; label: string; icon: React.ReactNode; hint?: string }[] = [
  { key: 'dashboard', label: '总览', icon: <Gauge size={16} /> },
  { key: 'devices', label: '设备', icon: <Smartphone size={16} /> },
  { key: 'assist', label: '远程协助', icon: <Share2 size={16} /> },
  { key: 'workspace', label: '远程桌面', icon: <Monitor size={16} /> },
  { key: 'files', label: '文件传输', icon: <FolderDown size={16} /> },
];

export function Sidebar() {
  const page = useStore((s) => s.page);
  const switchPage = useStore((s) => s.switchPage);
  const host = useStore((s) => s.host);
  const devices = useStore((s) => s.devices);
  const acct = useStore((s) => s.acct);
  const connected = useStore((s) => s.connected);
  const sessions = useStore((s) => s.sessions);

  const online = devices.filter((d) => d.online).length;

  return (
    <aside className="flex w-[228px] shrink-0 flex-col border-r border-line bg-side">
      {/* 品牌 */}
      <div className="drag-region flex h-[52px] items-center gap-2.5 px-5">
        <span className="grid h-[26px] w-[26px] place-items-center rounded-[8px] bg-brand text-white shadow-[0_4px_12px_rgba(10,132,255,0.35)]">
          <Sparkles size={14} />
        </span>
        <div className="leading-none">
          <div className="text-[14px] font-bold tracking-[0.14em] text-ink">VANTA</div>
        </div>
        <span className="ml-auto rounded-full border border-line bg-raised px-2 py-[2px] font-mono text-[10px] text-ink3">
          v0.12.0
        </span>
      </div>

      {/* 导航 */}
      <nav className="mt-2 flex flex-col gap-0.5 px-3">
        {NAV.map((n) => {
          const active = page === n.key;
          const badge =
            n.key === 'devices' && online > 0 ? String(online) : n.key === 'workspace' && sessions.length > 0 ? String(sessions.length) : null;
          return (
            <button
              key={n.key}
              onClick={() => switchPage(n.key)}
              data-testid={`nav-${n.key}`}
              className={cls(
                'group flex h-[34px] items-center gap-3 rounded-[9px] px-3 text-[13px] transition-colors',
                active
                  ? 'bg-raised font-medium text-ink shadow-[0_1px_0_rgba(255,255,255,0.04)_inset]'
                  : 'text-ink2 hover:bg-raised/60 hover:text-ink',
              )}
            >
              <span className={cls(active ? 'text-brand' : 'text-ink3 group-hover:text-ink2')}>{n.icon}</span>
              <span className="flex-1 text-left">{n.label}</span>
              {badge ? (
                <span className="min-w-[18px] rounded-full bg-brand px-1.5 text-center text-[10.5px] font-semibold leading-[18px] text-white">
                  {badge}
                </span>
              ) : null}
              {n.key === 'workspace' && connected ? <Dot tone="ok" pulse /> : null}
            </button>
          );
        })}
      </nav>

      <div className="mx-3 my-3 h-px bg-line" />

      {/* 本机状态 */}
      <div className="mx-3 rounded-xl border border-line bg-card/70 p-3">
        <div className="flex items-center gap-2 text-[11.5px] font-medium text-ink2">
          <Dot tone={host?.running ? 'ok' : 'idle'} pulse={!!host?.running} />
          本机被控服务
        </div>
        <div className="mt-1.5 text-[11.5px] leading-relaxed text-ink3">
          {host?.running ? '运行中 · 可被远程控制' : '未开启 · 只能作为控制端'}
        </div>
        {host?.running ? (
          <div className="mt-2 flex items-center justify-between rounded-lg bg-raised px-2 py-1.5">
            <span className="text-[10.5px] text-ink3">PIN</span>
            <span className="tnum font-mono text-[13px] tracking-[0.18em] text-ink">{host.pin || '——'}</span>
          </div>
        ) : null}
        <button
          onClick={() => switchPage('settings')}
          className="mt-2 w-full rounded-lg border border-line bg-raised py-1 text-[11.5px] text-ink2 transition-colors hover:bg-hover hover:text-ink"
        >
          打开设置
        </button>
      </div>

      <div className="flex-1" />

      {/* 底部 */}
      <div className="border-t border-line p-3">
        <button
          onClick={() => switchPage('settings')}
          data-testid="nav-settings"
          className={cls(
            'flex h-[34px] w-full items-center gap-3 rounded-[9px] px-3 text-[13px] transition-colors',
            page === 'settings' ? 'bg-raised font-medium text-ink' : 'text-ink2 hover:bg-raised/60 hover:text-ink',
          )}
        >
          <Settings2 size={16} className={page === 'settings' ? 'text-brand' : 'text-ink3'} />
          <span className="flex-1 text-left">设置</span>
        </button>
        <div className="mt-2 flex items-center gap-2 px-3 pb-1 text-[10.5px] text-ink3">
          <span className="h-[6px] w-[6px] rounded-full bg-ok" />
          {acct?.loggedIn ? `已登录 · ${acct.username}` : '未登录 · 本地模式'}
        </div>
      </div>
    </aside>
  );
}
