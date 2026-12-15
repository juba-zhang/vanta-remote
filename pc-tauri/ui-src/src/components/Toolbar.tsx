/* 顶部工具栏（54px 毛玻璃）：页名 + 面包屑 + 搜索 + 刷新 + 通知 + 主题 + 发起连接
   设计稿：design/apple/pc.html（.toolbar） */
import { Bell, Link2, Moon, RefreshCw, Search, Sun } from 'lucide-react';
import { useStore } from '../lib/store';
import type { PageKey } from '../lib/types';

const META: Record<PageKey, { title: string; crumb: string }> = {
  dashboard: { title: '总览', crumb: '本机状态' },
  devices: { title: '设备', crumb: '全部设备' },
  assist: { title: '远程协助', crumb: '识别码与验证码' },
  workspace: { title: '远程桌面', crumb: '会话' },
  files: { title: '文件传输', crumb: '本机 / 远端' },
  settings: { title: '设置', crumb: '网络与体验' },
  activity: { title: '活动记录', crumb: '最近 60 条' },
};

export function Toolbar() {
  const page = useStore((s) => s.page);
  const setPalette = useStore((s) => s.setPalette);
  const refreshDevices = useStore((s) => s.refreshDevices);
  const refreshHostStatus = useStore((s) => s.refreshHostStatus);
  const switchPage = useStore((s) => s.switchPage);
  const setConnectModal = useStore((s) => s.setConnectModal);
  const logs = useStore((s) => s.logs);
  const theme = useStore((s) => s.theme);
  const toggleThemeAt = useStore((s) => s.toggleThemeAt);
  const meta = META[page] ?? META.devices;

  return (
    <header className="relative z-[3] flex h-[54px] shrink-0 items-center gap-2 pl-5 pr-4 backdrop-blur-mat hairline-b bg-matBar">
      <span className="text-body font-semibold tracking-[0.005em] text-label">{meta.title}</span>
      <span className="mx-1 h-[18px] w-px bg-hairline" aria-hidden="true" />
      <span className="ml-0.5 text-callout text-label2">{meta.crumb}</span>
      <span className="flex-1" />

      <button
        type="button"
        onClick={() => setPalette(true)}
        data-testid="tb-search"
        className="flex h-[32px] w-[232px] items-center gap-1.5 rounded-[8px] bg-fill1 pl-2 pr-1.5 text-label3 transition-colors duration-fast hover:bg-fill2"
      >
        <Search size={14} />
        <span className="flex-1 truncate text-left text-callout tracking-[0.01em] text-label3">
          搜索设备与命令
        </span>
        <kbd className="rounded-xs border-[0.5px] border-hairline bg-matThin px-1 text-tiny text-label3">⌘ K</kbd>
      </button>

      <button
        type="button"
        title="刷新"
        aria-label="刷新"
        onClick={() => {
          void refreshDevices();
          void refreshHostStatus();
        }}
        className="grid h-[32px] w-[32px] place-items-center rounded-[8px] text-label2 transition-colors duration-fast hover:bg-fill1 hover:text-label"
      >
        <RefreshCw size={17} />
      </button>

      <button
        type="button"
        title="活动记录"
        aria-label="活动记录"
        onClick={() => switchPage('activity')}
        className="relative grid h-[32px] w-[32px] place-items-center rounded-[8px] text-label2 transition-colors duration-fast hover:bg-fill1 hover:text-label"
      >
        <Bell size={17} />
        {logs.length > 0 ? (
          <span
            className="absolute right-[7px] top-[6px] h-[6px] w-[6px] rounded-full bg-danger ring-2 ring-content"
            aria-hidden="true"
          />
        ) : null}
      </button>

      <button
        type="button"
        title={theme === 'light' ? '切换到深色外观' : '切换到浅色外观'}
        aria-label={theme === 'light' ? '切换到深色外观' : '切换到浅色外观'}
        onClick={(e) => void toggleThemeAt(e.clientX, e.clientY)}
        className="vanta-theme-toggle grid h-[32px] w-[32px] place-items-center rounded-[8px] text-label2 transition-colors duration-fast hover:bg-fill1 hover:text-label"
      >
        {theme === 'light' ? <Moon size={17} /> : <Sun size={17} />}
      </button>

      <span className="mx-1 h-[18px] w-px bg-hairline" aria-hidden="true" />

      <button
        type="button"
        onClick={() => setConnectModal(true)}
        data-testid="tb-connect"
        className="flex h-[32px] shrink-0 items-center gap-1.5 rounded-[8px] bg-accent px-3 text-callout font-semibold tracking-[0.01em] text-white shadow-btn transition-[filter] duration-fast hover:brightness-110 active:brightness-95"
      >
        <Link2 size={15} />
        发起连接
      </button>
    </header>
  );
}
