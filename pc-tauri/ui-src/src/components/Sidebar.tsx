/* 侧边栏：品牌 + 主导航 + 本机状态 + 底部设置/账号
   Apple 侧栏范式：228pt 固定宽、无卡片边框、靠填充色分层；
   选中行 = fill-2 + 主文字，图标着色仅在选中态。 */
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

const NAV: { key: PageKey; label: string; icon: React.ReactNode }[] = [
  { key: 'dashboard', label: '总览', icon: <Gauge size={16} /> },
  { key: 'devices', label: '设备', icon: <Smartphone size={16} /> },
  { key: 'assist', label: '远程协助', icon: <Share2 size={16} /> },
  { key: 'workspace', label: '远程桌面', icon: <Monitor size={16} /> },
  { key: 'files', label: '文件传输', icon: <FolderDown size={16} /> },
];

/* 导航行：32pt 高，圆角 10，命中区 ≥ 28 —— 与 tokens 的 h-md 对齐 */
const ROW =
  'flex h-[32px] w-full items-center gap-2.5 rounded-md px-2.5 text-body transition-colors duration-fast ease-standard';
const ROW_ON = 'bg-fill2 font-medium text-label';
const ROW_OFF = 'text-label2 hover:bg-fill1 hover:text-label';

function Count({ n }: { n: string }) {
  return (
    <span className="ml-auto grid h-[18px] min-w-[18px] place-items-center rounded-full bg-fill3 px-1.5 font-mono text-footnote text-label2">
      {n}
    </span>
  );
}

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
    <aside className="flex w-[228px] shrink-0 flex-col border-r border-sep bg-matSidebar backdrop-blur-mat">
      {/* 品牌 —— 与标题栏同高 52，标题栏可拖拽区在此延续 */}
      <div className="drag-region flex h-[52px] shrink-0 items-center gap-2.5 px-4">
        <span className="grid h-[26px] w-[26px] place-items-center rounded-sm bg-accentFill text-white">
          <Sparkles size={14} />
        </span>
        <span className="text-body font-bold tracking-[0.16em] text-label">VANTA</span>
        <span className="ml-auto font-mono text-footnote text-label3">v0.12.0</span>
      </div>

      {/* 主导航 */}
      <nav className="flex flex-col gap-0.5 px-2 pt-1" aria-label="主导航">
        <p className="select-none px-2.5 pb-1.5 pt-1 text-footnote font-medium text-label3">工作区</p>
        {NAV.map((n) => {
          const active = page === n.key;
          const badge =
            n.key === 'devices' && online > 0
              ? String(online)
              : n.key === 'workspace' && sessions.length > 0
                ? String(sessions.length)
                : null;
          return (
            <button
              key={n.key}
              onClick={() => switchPage(n.key)}
              data-testid={`nav-${n.key}`}
              aria-current={active ? 'page' : undefined}
              className={cls(ROW, active ? ROW_ON : ROW_OFF)}
            >
              <span className={active ? 'text-accentText' : 'text-label2'}>{n.icon}</span>
              <span className="flex-1 text-left">{n.label}</span>
              {n.key === 'workspace' && connected ? <Dot tone="ok" pulse /> : null}
              {badge ? <Count n={badge} /> : null}
            </button>
          );
        })}
      </nav>

      <div className="mx-3 my-3 h-px shrink-0 bg-sep" />

      {/* 本机被控状态：填充块，不用描边，避免侧栏里出现第二层卡片 */}
      <div className="mx-2 rounded-lg bg-fill1 px-3 py-2.5">
        <div className="flex items-center gap-2 text-callout font-medium text-label2">
          <Dot tone={host?.running ? 'ok' : 'idle'} pulse={!!host?.running} />
          本机被控服务
        </div>
        <div className="mt-1 text-footnote leading-5 text-label3">
          {host?.running ? '运行中 · 可被远程控制' : '未开启 · 只能作为控制端'}
        </div>

        {host?.running ? (
          <div className="mt-2 flex items-center justify-between rounded-sm bg-fill2 px-2 py-1">
            <span className="text-footnote text-label3">PIN</span>
            <span className="tnum font-mono text-body tracking-[0.2em] text-label">
              {host.pin || '——'}
            </span>
          </div>
        ) : null}

        <button
          onClick={() => switchPage('settings')}
          className="mt-2 h-[26px] w-full rounded-sm bg-fill2 text-footnote text-label2 transition-colors duration-fast hover:bg-fill3 hover:text-label"
        >
          打开设置
        </button>
      </div>

      <div className="flex-1" />

      {/* 底部：设置 + 账号态 */}
      <div className="border-t border-sep px-2 py-2">
        <button
          onClick={() => switchPage('settings')}
          data-testid="nav-settings"
          aria-current={page === 'settings' ? 'page' : undefined}
          className={cls(ROW, page === 'settings' ? ROW_ON : ROW_OFF)}
        >
          <Settings2 size={16} className={page === 'settings' ? 'text-accentText' : 'text-label2'} />
          <span className="flex-1 text-left">设置</span>
        </button>
        <div className="mt-1.5 flex items-center gap-2 px-2.5 pb-1 text-footnote text-label3">
          <span className="h-1.5 w-1.5 shrink-0 rounded-full bg-ok" />
          <span className="truncate">{acct?.loggedIn ? `已登录 · ${acct.username}` : '未登录 · 本地模式'}</span>
        </div>
      </div>
    </aside>
  );
}
