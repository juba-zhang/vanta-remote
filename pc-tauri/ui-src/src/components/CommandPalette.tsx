/* 命令面板（⌘K）：跨页跳转 / 一键连设备 / 系统动作
 *
 * v0.14：材质浮层（bg-matPopover + backdrop-blur-mat），输入行 56 高，
 * 结果行 44 高、text-body，选中行 bg-fill2。 */
import { useEffect, useMemo, useRef, useState } from 'react';
import {
  Clock,
  Copy,
  FolderDown,
  LogOut,
  Monitor,
  MonitorPlay,
  Moon,
  Power,
  RefreshCw,
  Search,
  Share2,
  Sparkles,
  Sun,
  Users,
} from 'lucide-react';
import { useStore } from '../lib/store';
import { cls } from '../lib/utils';
import { Kbd } from './ui';

interface Item {
  id: string;
  label: string;
  hint?: string;
  icon: React.ReactNode;
  run: () => void;
}

export function CommandPalette() {
  const open = useStore((s) => s.paletteOpen);
  const setPalette = useStore((s) => s.setPalette);
  const switchPage = useStore((s) => s.switchPage);
  const devices = useStore((s) => s.devices);
  const acct = useStore((s) => s.acct);
  const theme = useStore((s) => s.theme);
  const toggleTheme = useStore((s) => s.toggleTheme);
  const connectToDevice = useStore((s) => s.connectToDevice);
  const refreshDevices = useStore((s) => s.refreshDevices);
  const logout = useStore((s) => s.logout);
  const toggleHostService = useStore((s) => s.toggleHostService);
  const host = useStore((s) => s.host);
  const toast = useStore((s) => s.toast);
  const setAcctModal = useStore((s) => s.setAcctModal);

  const [q, setQ] = useState('');
  const [active, setActive] = useState(0);
  const inputRef = useRef<HTMLInputElement>(null);
  const listRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (open) {
      setQ('');
      setActive(0);
      window.setTimeout(() => inputRef.current?.focus(), 30);
    }
  }, [open]);

  const items = useMemo<Item[]>(() => {
    const nav: Item[] = [
      { id: 'nav-devices', label: '跳转到设备', icon: <Monitor size={15} />, run: () => switchPage('devices') },
      { id: 'nav-assist', label: '跳转到远程协助', icon: <Share2 size={15} />, run: () => switchPage('assist') },
      { id: 'nav-workspace', label: '跳转到远程桌面', icon: <MonitorPlay size={15} />, run: () => switchPage('workspace') },
      { id: 'nav-files', label: '跳转到文件传输', icon: <FolderDown size={15} />, run: () => switchPage('files') },
      { id: 'nav-settings', label: '跳转到设置', icon: <Sparkles size={15} />, run: () => switchPage('settings') },
      { id: 'nav-activity', label: '跳转到活动记录', icon: <Clock size={15} />, run: () => switchPage('activity') },
      { id: 'act-refresh', label: '刷新设备列表', icon: <RefreshCw size={15} />, run: () => void refreshDevices() },
      {
        id: 'act-theme',
        label: `切换到${theme === 'light' ? '深色' : '浅色'}外观`,
        icon: theme === 'light' ? <Moon size={15} /> : <Sun size={15} />,
        run: () => toggleTheme(),
      },
      {
        id: 'act-host',
        label: host?.running ? '停止本机被控服务' : '开启本机被控服务',
        icon: <Power size={15} />,
        run: () => void toggleHostService(),
      },
      {
        id: 'act-copy-uid',
        label: '复制我的设备识别码',
        icon: <Copy size={15} />,
        run: () => {
          const uid = acct?.uid || '';
          if (!uid) return toast('请先登录账号', 'warn');
          void navigator.clipboard.writeText(uid).then(() => toast('已复制识别码', 'ok'));
        },
      },
      ...(acct?.loggedIn
        ? [{ id: 'act-logout', label: '退出登录', icon: <LogOut size={15} />, run: () => void logout() }]
        : [{ id: 'act-login', label: '登录 / 注册账号', icon: <Users size={15} />, run: () => setAcctModal(true) }]),
    ];
    const dev: Item[] = devices
      .filter((d) => d.online)
      .map((d) => ({
        id: 'dev-' + d.id,
        label: `连接 ${d.name}`,
        hint: d.verify || '',
        icon: <Monitor size={15} />,
        run: () => {
          switchPage('workspace');
          void connectToDevice(d.name, d.id, d.verify || '', d.id);
        },
      }));
    return [...nav, ...dev];
  }, [acct, devices, host, refreshDevices, switchPage, theme, toggleTheme, toggleHostService, logout, toast, setAcctModal, connectToDevice]);

  const filtered = useMemo(() => {
    const s = q.trim().toLowerCase();
    if (!s) return items;
    return items.filter((i) => i.label.toLowerCase().includes(s) || (i.hint || '').toLowerCase().includes(s));
  }, [items, q]);

  useEffect(() => {
    setActive((a) => Math.min(a, Math.max(0, filtered.length - 1)));
  }, [filtered.length]);

  useEffect(() => {
    const el = listRef.current?.querySelector<HTMLElement>(`[data-idx="${active}"]`);
    el?.scrollIntoView({ block: 'nearest' });
  }, [active]);

  if (!open) return null;

  const close = () => setPalette(false);
  const runAt = (i: number) => {
    const it = filtered[i];
    if (!it) return;
    close();
    it.run();
  };

  return (
    <div className="fixed inset-0 z-[70] flex items-start justify-center px-6 pt-24 no-drag">
      <div className="absolute inset-0 bg-[var(--sys-scrim)]" onClick={close} />
      <div className="relative w-full max-w-xl animate-palette-in overflow-hidden rounded-2xl bg-matPopover shadow-modal backdrop-blur-mat">
        <div className="flex items-center gap-2.5 border-b border-sep px-4">
          <Search size={16} className="text-label3" />
          <input
            ref={inputRef}
            data-testid="palette-input"
            value={q}
            onChange={(e) => setQ(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'ArrowDown') {
                e.preventDefault();
                setActive((a) => (a + 1) % Math.max(1, filtered.length));
              } else if (e.key === 'ArrowUp') {
                e.preventDefault();
                setActive((a) => (a - 1 + filtered.length) % Math.max(1, filtered.length));
              } else if (e.key === 'Enter') {
                e.preventDefault();
                runAt(active);
              } else if (e.key === 'Escape') {
                close();
              }
            }}
            placeholder="输入命令或设备名…"
            className="h-14 flex-1 bg-transparent text-body text-label placeholder:text-label3 focus:outline-none"
          />
          <Kbd>ESC</Kbd>
        </div>
        <div ref={listRef} className="max-h-80 overflow-y-auto p-2">
          {filtered.length === 0 ? (
            <div className="py-8 text-center text-callout text-label3">没有匹配的命令</div>
          ) : (
            filtered.map((it, i) => (
              <button
                key={it.id}
                data-idx={i}
                onMouseEnter={() => setActive(i)}
                onClick={() => runAt(i)}
                className={cls(
                  'flex min-h-11 w-full items-center gap-3 rounded-md px-3 text-left text-body transition-colors duration-fast',
                  i === active ? 'bg-fill2 text-label' : 'text-label2 hover:bg-fill1',
                )}
              >
                <span className={i === active ? 'text-accent' : 'text-label3'}>{it.icon}</span>
                <span className="flex-1 truncate">{it.label}</span>
                {it.hint ? <span className="font-mono text-footnote text-label3">{it.hint}</span> : null}
              </button>
            ))
          )}
        </div>
        <div className="flex items-center gap-4 border-t border-sep px-4 py-2 text-footnote text-label3">
          <span className="flex items-center gap-1">
            <Sparkles size={11} /> VANTA 命令
          </span>
          <span className="ml-auto">↑↓ 选择 · ↵ 执行</span>
        </div>
      </div>
    </div>
  );
}
