/* 无边框窗口的标题栏：Windows 标准窗口控制（右上角）+ 当前页标题 + 账号 + 快捷动作
   窗口控制按普通 Windows 做（最小化 / 最大化-还原 / 关闭），不仿 macOS 三色圆点。 */
import { useEffect, useRef, useState } from 'react';
import {
  ChevronsUpDown,
  Copy,
  LogOut,
  Minus,
  Moon,
  Plus,
  RefreshCw,
  Search,
  Square,
  Sun,
  UserRound,
  X,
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

/* ---------------- Windows 标准窗口控制（右上角贴边） ---------------- */
function WindowsControls() {
  const [maxed, setMaxed] = useState(false);

  useEffect(() => {
    void isMaximized().then(setMaxed);
    const w = currentWindowOrNull();
    if (!w) return;
    const onResize = () => void isMaximized().then(setMaxed);
    window.addEventListener('resize', onResize);
    return () => window.removeEventListener('resize', onResize);
  }, []);

  const toggleMax = async () => {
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

  const btn = (
    label: string,
    glyph: React.ReactNode,
    onClick: () => void,
    kind: 'min' | 'max' | 'close',
  ) => (
    <button
      aria-label={label}
      title={label}
      onClick={onClick}
      className={cls(
        'no-drag grid h-full w-[46px] place-items-center text-label transition-colors duration-fast',
        kind === 'close' ? 'hover:bg-winclose hover:text-onaccent' : 'hover:bg-fill2',
      )}
    >
      {glyph}
    </button>
  );

  return (
    <div className="absolute right-0 top-0 flex h-full items-stretch">
      {btn('最小化', <Minus size={12} strokeWidth={1.5} />, () => void currentWindowOrNull()?.minimize(), 'min')}
      {btn(
        maxed ? '还原' : '最大化',
        maxed ? <Copy size={11} strokeWidth={1.5} /> : <Square size={11} strokeWidth={1.5} />,
        () => void toggleMax(),
        'max',
      )}
      {btn('关闭', <X size={12} strokeWidth={1.5} />, () => void currentWindowOrNull()?.close(), 'close')}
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
        className="flex h-8 items-center gap-2 rounded-full bg-fill1 pl-1 pr-2.5 transition-colors duration-fast hover:bg-fill2"
      >
        <span className="grid h-6 w-6 place-items-center rounded-full bg-fill3 text-label2">
          <UserRound size={13} />
        </span>
        <span className="max-w-[128px] truncate text-body font-medium text-label">
          {acct?.loggedIn ? acct.username || '已登录' : '登录账号'}
        </span>
        {acct?.loggedIn ? <ChevronsUpDown size={12} className="text-label3" /> : null}
      </button>

      {open && acct?.loggedIn ? (
        <div className="absolute right-0 top-[38px] z-40 w-[272px] animate-palette-in rounded-xl bg-matPopover p-1.5 shadow-pop backdrop-blur-mat">
          <div className="flex items-center gap-3 px-2 py-2">
            <span className="grid h-9 w-9 shrink-0 place-items-center rounded-full bg-fill2 text-label2">
              <UserRound size={16} />
            </span>
            <div className="min-w-0">
              <div className="truncate text-body font-medium text-label">{acct.username}</div>
              <div className="truncate font-mono text-footnote text-label3">{acct.uid || '未分配 UID'}</div>
            </div>
          </div>
          <div className="mx-1 my-1 h-px bg-sep" />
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
          <div className="mx-1 my-1 h-px bg-sep" />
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
        'flex h-8 w-full items-center gap-2.5 rounded-sm px-2 text-left text-body transition-colors duration-fast',
        danger ? 'text-danger hover:bg-dangersoft' : 'text-label2 hover:bg-fill1 hover:text-label',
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
    <header className="relative flex h-[52px] shrink-0 items-center gap-3 border-b border-sep bg-matBar pl-4 backdrop-blur-mat">
      {/* 左侧标题（原生 Windows：标题靠左、普通字重） */}
      <div className="min-w-0 shrink-0 select-none" onMouseDown={startDrag}>
        <span className="truncate text-body text-label2">{t.title}</span>
      </div>

      <div className="min-w-0 flex-1" onMouseDown={startDrag} />

      <div className="flex shrink-0 items-center gap-2 pr-[146px]">
        <button
          onClick={() => setPalette(true)}
          data-testid="open-command-palette"
          className="no-drag flex h-[30px] items-center gap-2 rounded-md bg-fill1 pl-2.5 pr-1.5 text-body text-label3 transition-colors duration-fast hover:bg-fill2 hover:text-label2"
        >
          <Search size={13} />
          <span className="pr-1">搜索命令</span>
          <Kbd>⌘K</Kbd>
        </button>

        <Button
          variant="primary"
          size="md"
          onClick={() => setConnectModal(true)}
          data-testid="header-new-connect"
        >
          <Plus size={15} />
          {connected ? '新会话' : '发起连接'}
        </Button>

        <Button size="icon" variant="ghost" onClick={toggleTheme} aria-label="切换主题" data-testid="theme-toggle">
          {theme === 'light' ? <Moon size={16} /> : <Sun size={16} />}
        </Button>

        <AccountChip />
      </div>

      {/* Windows 标准窗口控制：最小化 / 最大化-还原 / 关闭 */}
      <WindowsControls />
    </header>
  );
}
