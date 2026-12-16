/* 标题栏（46px）：居中窗口名 + 右侧主题切换 + Windows 标准窗口控制
   设计稿（design/apple/pc.html）：不使用 macOS 红黄绿窗控点。 */
import { useEffect, useState } from 'react';
import { Copy, Minus, Moon, Square, Sun, X } from 'lucide-react';
import { useStore } from '../lib/store';
import { currentWindow, isMaximized } from '../lib/tauri';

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
      type="button"
      aria-label={label}
      title={label}
      onClick={onClick}
      onMouseDown={(e) => e.stopPropagation()}
      className={
        'no-drag grid h-full w-[46px] place-items-center text-label transition-colors duration-fast ' +
        (kind === 'close' ? 'hover:bg-winclose hover:text-onaccent' : 'hover:bg-fill2')
      }
    >
      {glyph}
    </button>
  );

  return (
    <div
      className="no-drag absolute right-0 top-0 z-20 flex h-full items-stretch"
      onMouseDown={(e) => e.stopPropagation()}
    >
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

/* ---------------- 标题栏 ---------------- */
export function WindowChrome() {
  const theme = useStore((s) => s.theme);
  const toggleThemeAt = useStore((s) => s.toggleThemeAt);

  const startDrag = (e: React.MouseEvent) => {
    if (e.button !== 0) return;
    // 点在按钮上时不要触发窗口拖动：startDragging 会进入系统移动循环，吞掉后续 mouseup / click
    if ((e.target as HTMLElement).closest('button')) return;
    const w = currentWindowOrNull();
    void w?.startDragging();
  };

  return (
    <header
      className="drag-region relative z-30 flex h-[46px] shrink-0 items-center px-4"
      onMouseDown={startDrag}
    >
      <div className="pointer-events-none absolute inset-0 flex items-center justify-center">
        <span className="select-none text-callout font-semibold text-label2">VANTA Remote</span>
      </div>

      {/* onMouseDown 阻止冒泡：点按钮不触发 header 的 startDragging */}
      <div
        className="no-drag relative z-10 ml-auto flex items-center gap-2 pr-[146px]"
        onMouseDown={(e) => e.stopPropagation()}
      >
        <button
          type="button"
          data-testid="titlebar-theme-toggle"
          title={theme === 'light' ? '切换到深色外观' : '切换到浅色外观'}
          aria-label={theme === 'light' ? '切换到深色外观' : '切换到浅色外观'}
          onClick={(e) => void toggleThemeAt(e.clientX, e.clientY)}
          className="vanta-theme-toggle grid h-[28px] w-[28px] place-items-center rounded-[8px] text-label2 transition-colors duration-fast hover:bg-fill1 hover:text-label"
        >
          {theme === 'light' ? <Moon size={16} /> : <Sun size={16} />}
        </button>
      </div>

      <WindowsControls />
    </header>
  );
}
