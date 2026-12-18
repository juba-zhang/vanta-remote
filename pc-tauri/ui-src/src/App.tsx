/* 应用外壳（design/apple 四区布局）：
   窗口底（毛玻璃）→ 标题栏 46 → 左导航 220 / 右列（工具栏 54 + 内容区 + 属性面板 300）。
   远程桌面页不显示工具栏与属性面板，让画面占满。 */
import { useEffect, useRef, useState } from 'react';
import { useStore } from './lib/store';
import { isMaximized, listen } from './lib/tauri';
import { WindowChrome } from './components/WindowChrome';
import { Sidebar } from './components/Sidebar';
import { Toolbar } from './components/Toolbar';
import { Inspector } from './components/Inspector';
import { CommandPalette } from './components/CommandPalette';
import { AcctModal } from './components/AcctModal';
import { ConnectModal } from './components/ConnectModal';
import { ClosePrompt } from './components/ClosePrompt';
import { Toasts } from './components/Toasts';
import { Dashboard } from './pages/Dashboard';
import { Devices } from './pages/Devices';
import { Assist } from './pages/Assist';
import { Workspace } from './pages/Workspace';
import { Files } from './pages/Files';
import { SettingsPage } from './pages/Settings';
import { ActivityPage } from './pages/Activity';

export default function App() {
  const page = useStore((s) => s.page);
  const boot = useStore((s) => s.boot);
  const paletteOpen = useStore((s) => s.paletteOpen);
  const setPalette = useStore((s) => s.setPalette);
  const booted = useRef(false);
  const [closeAsk, setCloseAsk] = useState(false);

  useEffect(() => {
    // 后端拦截 CloseRequested 后发来事件，前端弹「隐藏到系统托盘 / 退出」询问
    return listen('vanta:close-requested', () => setCloseAsk(true));
  }, []);

  useEffect(() => {
    if (booted.current) return;
    booted.current = true;
    void boot();

    const syncMax = () => void isMaximized().then((m) => document.documentElement.classList.toggle('window-max', m));
    void syncMax();
    window.addEventListener('resize', syncMax);
    return () => window.removeEventListener('resize', syncMax);
  }, [boot]);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const mod = e.ctrlKey || e.metaKey;
      if (mod && e.key.toLowerCase() === 'k') {
        e.preventDefault();
        setPalette(!paletteOpen);
      }
      if (e.key === 'Escape' && paletteOpen) setPalette(false);
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [paletteOpen, setPalette]);

  return (
    <div className="relative h-full w-full overflow-hidden bg-[var(--sys-bg-window)]">
      <div className="app-frame relative flex h-full w-full flex-col">
        <div className="window-bg" aria-hidden="true" />

        <div className="relative z-[1] flex min-h-0 flex-1 flex-col">
          <WindowChrome />
          <div className="relative z-[2] flex min-h-0 flex-1">
            <Sidebar />
            <div className="flex min-w-0 flex-1 flex-col">
              {page !== 'workspace' ? <Toolbar /> : null}
              <div className="flex min-h-0 flex-1">
                <main className="min-h-0 flex-1 overflow-y-auto">
                  <div className="mx-auto w-full max-w-[1080px] px-7 py-6">
                    {page === 'dashboard' && <Dashboard />}
                    {page === 'devices' && <Devices />}
                    {page === 'assist' && <Assist />}
                    {page === 'workspace' && <Workspace />}
                    {page === 'files' && <Files />}
                    {page === 'settings' && <SettingsPage />}
                    {page === 'activity' && <ActivityPage />}
                  </div>
                </main>
                {page === 'devices' ? <Inspector /> : null}
              </div>
            </div>
          </div>
        </div>
      </div>

      <CommandPalette />
      <AcctModal />
      <ConnectModal />
      <ClosePrompt open={closeAsk} onClose={() => setCloseAsk(false)} />
      <Toasts />
    </div>
  );
}
