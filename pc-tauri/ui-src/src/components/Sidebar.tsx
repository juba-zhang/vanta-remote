/* 侧栏（220px 毛玻璃）：品牌 + 主导航 + 底部服务状态 / 账号
   设计稿：design/apple/pc.html（.sidebar / .brand / .nav-item / .service / .account） */
import { useState } from 'react';
import {
  ChevronRight,
  Clock,
  FolderDown,
  Headset,
  LogOut,
  Monitor,
  MonitorPlay,
  Moon,
  Settings2,
  Sun,
  UserRound,
} from 'lucide-react';
import { useStore } from '../lib/store';
import { cls } from '../lib/utils';
import type { PageKey } from '../lib/types';

const ROW =
  'flex h-[36px] w-full items-center gap-2.5 rounded-[10px] px-2 text-left text-body font-medium transition-colors duration-fast';
const ROW_ON = 'bg-accentSoft font-semibold text-accentText';
const ROW_OFF = 'text-label hover:bg-fill1';

function BrandMark() {
  return (
    <span
      className="grid h-[27px] w-[27px] shrink-0 place-items-center rounded-[8px] shadow-brand"
      style={{ background: 'var(--sys-brand-gradient)' }}
    >
      <svg viewBox="0 0 24 24" width={15} height={15} fill="none" aria-hidden="true">
        <path
          d="M6 6.5 12 18l6-11.5"
          stroke="var(--sys-on-accent)"
          strokeWidth="2.2"
          strokeLinecap="round"
          strokeLinejoin="round"
        />
      </svg>
    </span>
  );
}

const MAIN_NAV: { key: PageKey; label: string; icon: React.ReactNode }[] = [
  { key: 'devices', label: '设备', icon: <Monitor size={17} /> },
  { key: 'assist', label: '远程协助', icon: <Headset size={17} /> },
  { key: 'workspace', label: '远程桌面', icon: <MonitorPlay size={17} /> },
  { key: 'files', label: '文件传输', icon: <FolderDown size={17} /> },
];

const SYS_NAV: { key: PageKey; label: string; icon: React.ReactNode }[] = [
  { key: 'settings', label: '设置', icon: <Settings2 size={17} /> },
  { key: 'activity', label: '活动记录', icon: <Clock size={17} /> },
];

function NavItem({
  n,
  active,
  badge,
  onClick,
}: {
  n: { key: PageKey; label: string; icon: React.ReactNode };
  active: boolean;
  badge?: string | null;
  onClick: () => void;
}) {
  return (
    <button
      type="button"
      onClick={onClick}
      data-testid={`nav-${n.key}`}
      aria-current={active ? 'page' : undefined}
      className={cls(ROW, 'mb-0.5', active ? ROW_ON : ROW_OFF)}
    >
      <span className={active ? 'text-accentText' : 'text-label2'}>{n.icon}</span>
      <span className="flex-1 truncate">{n.label}</span>
      {badge ? (
        <span
          className={cls(
            'rounded-full px-1.5 py-px text-tiny font-semibold',
            active ? 'bg-accentSoft2 text-accentText' : 'bg-fill2 text-label2',
          )}
        >
          {badge}
        </span>
      ) : null}
    </button>
  );
}

export function Sidebar() {
  const page = useStore((s) => s.page);
  const switchPage = useStore((s) => s.switchPage);
  const host = useStore((s) => s.host);
  const devices = useStore((s) => s.devices);
  const acct = useStore((s) => s.acct);
  const theme = useStore((s) => s.theme);
  const toggleThemeAt = useStore((s) => s.toggleThemeAt);
  const logout = useStore((s) => s.logout);
  const setAcctModal = useStore((s) => s.setAcctModal);
  const [menu, setMenu] = useState(false);

  const online = devices.filter((d) => d.online).length;
  const running = !!host?.running;
  const name = acct?.loggedIn ? acct.username : '未登录';
  const initial = (name || '未').slice(0, 1).toUpperCase();

  return (
    <aside className="flex w-[220px] shrink-0 flex-col px-3 pb-3.5 pt-1.5 backdrop-blur-matSide hairline-r bg-matSidebar">
      {/* 品牌 */}
      <div className="drag-region flex items-center gap-2.5 px-1.5 pb-4 pt-1.5">
        <BrandMark />
        <div>
          <div className="text-body font-bold leading-none tracking-[0.17em] text-label">VANTA</div>
          <div className="mt-1 text-[8.5px] font-semibold leading-none tracking-[0.22em] text-label3">
            REMOTE
          </div>
        </div>
      </div>

      {/* 主导航 */}
      <nav aria-label="主导航">
        <p className="select-none px-2 pb-1.5 pt-3 text-tiny font-semibold tracking-[0.04em] text-label3">
          工作台
        </p>
        {MAIN_NAV.map((n) => (
          <NavItem
            key={n.key}
            n={n}
            active={page === n.key}
            badge={n.key === 'devices' && online > 0 ? String(online) : null}
            onClick={() => switchPage(n.key)}
          />
        ))}

        <p className="select-none px-2 pb-1.5 pt-3 text-tiny font-semibold tracking-[0.04em] text-label3">
          系统
        </p>
        {SYS_NAV.map((n) => (
          <NavItem
            key={n.key}
            n={n}
            active={page === n.key}
            onClick={() => switchPage(n.key)}
          />
        ))}
      </nav>

      <div className="flex-1" />

      {/* 底部：服务状态 + 账号 */}
      <div className="mt-auto">
        <div className="flex flex-col gap-1 px-2 pb-3 pt-2.5 hairline-t">
          <div className="flex items-center gap-1.5 text-sub font-medium text-label2">
            <span
              className={cls('h-[6px] w-[6px] shrink-0 rounded-full', running ? 'bg-ok' : 'bg-label3')}
              aria-hidden="true"
            />
            {running ? '服务运行正常' : '被控服务未开启'}
          </div>
          <div className="pl-[13px] text-tiny text-label3">端到端加密 · 局域网直连优先</div>
        </div>

        <div className="relative">
          <button
            type="button"
            onClick={() => setMenu((v) => !v)}
            data-testid="account-menu"
            className="flex w-full items-center gap-2.5 rounded-[10px] px-1.5 pb-0.5 pt-1.5 text-left transition-colors duration-fast hover:bg-fill1"
          >
            <span
              className="grid h-[29px] w-[29px] shrink-0 place-items-center rounded-full text-callout font-semibold text-white shadow-avatar"
              style={{ background: 'var(--sys-avatar-gradient)' }}
            >
              {initial}
            </span>
            <span className="min-w-0 flex-1">
              <span className="block truncate text-body font-semibold leading-tight text-label">{name}</span>
              <span className="mt-0.5 block truncate text-tiny text-label3">
                {acct?.loggedIn ? '个人账号' : '本地模式'}
              </span>
            </span>
            <ChevronRight size={13} className="shrink-0 text-label3" />
          </button>

          {menu ? (
            <>
              <div className="fixed inset-0 z-40" onClick={() => setMenu(false)} aria-hidden="true" />
              <div className="absolute bottom-full left-0 right-0 z-50 mb-1.5 overflow-hidden rounded-pop bg-matPopover p-1 shadow-pop backdrop-blur-mat">
                <button
                  type="button"
                  onClick={(e) => {
                    void toggleThemeAt(e.clientX, e.clientY);
                    setMenu(false);
                  }}
                  className="vanta-theme-toggle flex h-[34px] w-full items-center gap-2 rounded-sm px-2.5 text-body text-label hover:bg-fill2"
                >
                  {theme === 'light' ? <Moon size={15} /> : <Sun size={15} />}
                  切换到{theme === 'light' ? '深色' : '浅色'}外观
                </button>
                {acct?.loggedIn ? (
                  <button
                    type="button"
                    onClick={() => {
                      setMenu(false);
                      void logout();
                    }}
                    className="flex h-[34px] w-full items-center gap-2 rounded-sm px-2.5 text-body text-label hover:bg-fill2"
                  >
                    <LogOut size={15} /> 退出登录
                  </button>
                ) : (
                  <button
                    type="button"
                    onClick={() => {
                      setMenu(false);
                      setAcctModal(true);
                    }}
                    className="flex h-[34px] w-full items-center gap-2 rounded-sm px-2.5 text-body text-label hover:bg-fill2"
                  >
                    <UserRound size={15} /> 登录 / 注册账号
                  </button>
                )}
              </div>
            </>
          ) : null}
        </div>
      </div>
    </aside>
  );
}
