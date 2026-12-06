/* 无边框窗口的标题栏：左上角三色圆点 + 当前页标题 + 账号胶囊 + 快捷动作 */
import { useEffect, useRef, useState } from 'react';
import {
  ChevronsUpDown,
  Copy,
  LogOut,
  Moon,
  Plus,
  RefreshCw,
  Search,
  Sun,
  UserRound,
} from 'lucide-react';
import { useStore } from '../lib/store';
import { currentWindow, isMaximized } from '../lib/tauri';
import { cls } from '../lib/utils';
import { Button, Kbd } from './ui';
import type { PageKey } from '../lib/types';

const TITLES: Record<PageKey, { title: string; sub: string }> = {
  dashboard: { title: '总览', sub: '今晚也要稳稳地连上' },
  devices: { title: '设备', sub: '登录账号下的全部终端' },
  assist: { title: '远程协助', sub: '帮朋友 / 家人处理问题' },
  workspace: { title: '远程桌面', sub: '实时画面与键鼠控制' },
  files: { title: '文件传输', sub: '点对点直传，不经服务器中转' },
  settings: { title: '设置', sub: '被控服务 · 网络与中继 · 体验' },
};

/* ---------------- 三色圆点 ---------------- */
function TrafficLights() {
  const [maxed, setMaxed] = useState(false);

  useEffect(() => {
    void isMaximized().then(setMaxed);
    const w = currentWindowOrNull();
    if (!w) return;
    const onResize = () => void isMaximized().then(setMaxed);
    window.addEventListener('resize', onResize);
    return () => window.removeEventListener('resize', onResize);
  }, []);

  const max = async () => {
    const w = currentWindowOrNull();
    if (!w) return;
    try {
      if (await w.isMaximized()) {
        await w.unmaximize();
        setMaxed(false);
      } else {
        await w.maximize();
        setMaxed(true);
      }
    } catch {
      /* ignore */
    }
  };

  const btn = (color: string, glyph: string, onClick: () => void, label: string) => (
    <button
      aria-label={label}
      onClick={onClick}
      className={cls(
        'group grid h-[12px] w-[12px] place-items-center rounded-full transition-transform active:scale-90 no-drag',
        color,
      )}
    >
      <span className="text-[8px] font-bold leading-none text-black/55 opacity-0 group-hover:opacity-100">
        {glyph}
      </span>
    </button>
  );

  return (
    <div className="flex items-center gap-[8px] pl-1 pr-1">
      {btn(
        'bg-[#ff5f57]',
        '✕',
        () => void currentWindowOrNull()?.close(),
        '关闭窗口',
      )}
      {btn('bg-[#febc2e]', '—', () => void currentWindowOrNull()?.minimize(), '最小化')}
      {btn('bg-[#28c840]', maxed ? '❐' : '＋', () => void max(), maxed ? '还原' : '最大化')}
    </div>
  );
}

function currentWindowOrNull() {
  try {
    return currentWindow();
  } catch {
    return null;
  }
}

/* ---------------- 账号胶囊 ---------------- */
function AccountChip() {
  const acct = useStore((s) => s.acct);
  const setAcctModal = useStore((s) => s.setAcctModal);
  const refreshDevices = useStore((s) => s.refreshDevices);
  const logout = useStore((s) => s.logout);
  const toast = useStore((s) => s.toast);
  const [open, setOpen] = useState(false);
  const ref = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;
    const onDown = (e: MouseEvent) => {
      if (ref.current && !ref.current.contains(e.target as Node)) setOpen(false);
    };
    window.addEventListener('mousedown', onDown);
    return () => window.removeEventListener('mousedown', onDown);
  }, [open]);

  const copyUid = async () => {
    const text = acct?.uid || '';
    if (!text) return;
    try {
      await navigator.clipboard.writeText(text);
      toast('已复制 UID');
    } catch {
      toast('复制失败', 'error');
    }
  };

  return (
    <div className="relative no-drag" ref={ref}>
      <button
        onClick={() => (acct?.loggedIn ? setOpen((v) => !v) : setAcctModal(true))}
        data-testid="account-chip"
        className="flex h-9 items-center gap-2.5 rounded-full border border-line bg-raised pl-1 pr-3 transition-colors hover:bg-hover"
      >
        <span className="grid h-[28px] w-[28px] place-items-center rounded-full bg-[#8e8e93] text-white">
          <UserRound size={15} />
        </span>
        <span className="max-w-[132px] truncate text-[12.5px] font-medium text-ink">
          {acct?.loggedIn ? acct.username || '已登录' : '登录账号'}
        </span>
        {acct?.loggedIn ? <ChevronsUpDown size={13} className="text-ink3" /> : null}
      </button>

      {open && acct?.loggedIn ? (
        <div className="absolute right-0 top-[42px] z-40 w-[268px] animate-page-in rounded-xl2 border border-line bg-surface shadow-2xl p-2">
          <div className="flex items-center gap-3 rounded-xl px-3 py-2.5">
            <span className="grid h-9 w-9 place-items-center rounded-full bg-[#8e8e93] text-white">
              <UserRound size={17} />
            </span>
            <div className="min-w-0">
              <div className="truncate text-[13px] font-semibold text-ink">{acct.username}</div>
              <div className="truncate font-mono text-[11px] text-ink3">{acct.uid || '未分配 UID'}</div>
            </div>
          </div>
          <div className="my-1 h-px bg-line" />
          <MenuItem icon={<Copy size={14} />} label="复制 UID" onClick={() => void copyUid()} />
          <MenuItem
            icon={<RefreshCw size={14} />}
            label="同步设备列表"
            onClick={() => {
              void refreshDevices();
              setOpen(false);
            }}
          />
          <MenuItem icon={<UserRound size={14} />} label="切换账号" onClick={() => setAcctModal(true)} />
          <div className="my-1 h-px bg-line" />
          <MenuItem
            icon={<LogOut size={14} />}
            label="退出登录"
            danger
            onClick={() => {
              void logout();
              setOpen(false);
            }}
          />
        </div>
      ) : null}
    </div>
  );
}

function MenuItem({
  icon,
  label,
  onClick,
  danger,
}: {
  icon: React.ReactNode;
  label: string;
  onClick: () => void;
  danger?: boolean;
}) {
  return (
    <button
      onClick={onClick}
      className={cls(
        'flex h-8 w-full items-center gap-2.5 rounded-lg px-3 text-left text-[12.5px] transition-colors',
        danger ? 'text-[#ff6961] hover:bg-[#ff453a]/10' : 'text-ink2 hover:bg-raised hover:text-ink',
      )}
    >
      {icon}
      {label}
    </button>
  );
}

/* ---------------- 标题栏 ---------------- */
export function WindowChrome() {
  const page = useStore((s) => s.page);
  const theme = useStore((s) => s.theme);
  const toggleTheme = useStore((s) => s.toggleTheme);
  const setConnectModal = useStore((s) => s.setConnectModal);
  const setPalette = useStore((s) => s.setPalette);
  const connected = useStore((s) => s.connected);
  const t = TITLES[page];

  const startDrag = (e: React.MouseEvent) => {
    if (e.button !== 0) return;
    const w = currentWindowOrNull();
    void w?.startDragging();
  };

  return (
    <header className="flex h-[52px] shrink-0 items-center gap-4 px-4 border-b border-line bg-side">
      <div className="flex items-center gap-3" onMouseDown={startDrag}>
        <TrafficLights />
        <div className="ml-1 hidden min-w-0 sm:block">
          <div className="flex items-baseline gap-2">
            <span className="text-[13.5px] font-semibold tracking-wide text-ink">{t.title}</span>
            <span className="truncate text-[11.5px] text-ink3">{t.sub}</span>
          </div>
        </div>
      </div>

      <div className="flex-1" onMouseDown={startDrag} />

      <div className="flex items-center gap-2">
        <button
          onClick={() => setPalette(true)}
          data-testid="open-command-palette"
          className="no-drag flex h-9 items-center gap-2 rounded-lg border border-line bg-raised px-3 text-[12px] text-ink3 transition-colors hover:bg-hover hover:text-ink2"
        >
          <Search size={13} />
          <span>搜索命令</span>
          <Kbd>⌘K</Kbd>
        </button>

        <Button
          variant="primary"
          size="md"
          onClick={() => setConnectModal(true)}
          data-testid="header-new-connect"
          className="!rounded-lg"
        >
          <Plus size={15} />
          {connected ? '新会话' : '发起连接'}
        </Button>

        <Button size="icon" variant="ghost" onClick={toggleTheme} aria-label="切换主题" data-testid="theme-toggle">
          {theme === 'light' ? <Moon size={16} /> : <Sun size={16} />}
        </Button>

        <AccountChip />
      </div>
    </header>
  );
}
