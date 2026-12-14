/* 应用外壳：侧栏 + 标题栏 + 页面路由 + 全局弹层 */
import { useEffect, useRef } from 'react';
import { useStore } from './lib/store';
import { isMaximized } from './lib/tauri';
import { WindowChrome } from './components/WindowChrome';
import { Sidebar } from './components/Sidebar';
import { CommandPalette } from './components/CommandPalette';
import { AcctModal } from './components/AcctModal';
import { ConnectModal } from './components/ConnectModal';
import { Toasts } from './components/Toasts';
import { Dashboard } from './pages/Dashboard';
import { Devices } from './pages/Devices';
import { Assist } from './pages/Assist';
import { Workspace } from './pages/Workspace';
import { Files } from './pages/Files';
import { SettingsPage } from './pages/Settings';

export default function App() {
  const page = useStore((s) => s.page);
  const boot = useStore((s) => s.boot);
  const paletteOpen = useStore((s) => s.paletteOpen);
  const setPalette = useStore((s) => s.setPalette);
  const booted = useRef(false);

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
    <div className="h-full w-full p-0">
      <div className="app-frame flex h-full w-full flex-col">
        <div className="flex min-h-0 flex-1">
          <Sidebar />
          <div className="flex min-w-0 flex-1 flex-col">
            <WindowChrome />
            <main className="page-ambient min-h-0 flex-1 overflow-y-auto bg-bgwin">
              <div className="mx-auto w-full max-w-[1080px] px-8 py-7">
                {page === 'dashboard' && <Dashboard />}
                {page === 'devices' && <Devices />}
                {page === 'assist' && <Assist />}
                {page === 'workspace' && <Workspace />}
                {page === 'files' && <Files />}
                {page === 'settings' && <SettingsPage />}
              </div>
            </main>
          </div>
        </div>
      </div>
      <CommandPalette />
      <AcctModal />
      <ConnectModal />
      <Toasts />
    </div>
  );
}
