/* 远程预览插画（访达桌面假画面）
   设计稿：design/apple/pc.html（.preview / .rv-*）。全部颜色走 --sys-preview-* 固定令牌。 */
import { Maximize2 } from 'lucide-react';

type Fle = 'blue' | 'green' | 'orange' | 'purple' | 'teal' | 'gray';

const FILES: { color: Fle; short: boolean }[] = [
  { color: 'blue', short: true },
  { color: 'green', short: false },
  { color: 'orange', short: true },
  { color: 'purple', short: false },
  { color: 'teal', short: true },
  { color: 'gray', short: false },
];

const DOCK = ['blue', 'green', 'orange', 'purple', 'red', 'gray'] as const;

const SIDE_ITEMS = [
  { label: '桌面', on: true },
  { label: '文稿' },
  { label: '下载' },
  { label: '应用程序' },
];

function FileIcon({ color }: { color: Fle }) {
  return (
    <div
      className="h-[17px] w-[17px] rounded-xs"
      style={{
        background: `linear-gradient(150deg, var(--sys-preview-file-${color}-a), var(--sys-preview-file-${color}-b))`,
      }}
    />
  );
}

export function RemotePreview({
  label,
  fps,
}: {
  label?: string;
  fps?: number;
}) {
  const chipStyle: React.CSSProperties = {
    background: 'var(--sys-preview-chip)',
    color: 'var(--sys-preview-chip-text)',
    boxShadow: 'var(--sys-chip-shadow)',
    backdropFilter: 'blur(14px) saturate(160%)',
  };

  return (
    <div
      className="relative h-full min-w-0 flex-1 overflow-hidden rounded-[12px]"
      style={{ background: 'var(--sys-preview-bg)' }}
      aria-hidden="true"
    >
      {/* 氛围光晕 */}
      <div
        className="pointer-events-none absolute inset-0"
        style={{
          background:
            'radial-gradient(60% 55% at 18% 8%, var(--sys-preview-glow-1), transparent 70%), radial-gradient(50% 45% at 88% 85%, var(--sys-preview-glow-2), transparent 70%), radial-gradient(42% 40% at 75% 18%, var(--sys-preview-glow-3), transparent 70%)',
        }}
      />

      {/* 菜单栏 */}
      <div
        className="absolute inset-x-0 top-0 z-[3] flex h-[20px] items-center gap-[7px] px-[10px] text-[7.5px] font-medium"
        style={{ background: 'var(--sys-preview-menubar)', color: 'var(--sys-preview-chip-text)' }}
      >
        <span className="h-[5px] w-[5px] rounded-full bg-white/90 ring-2 ring-white/20" />
        <span className="font-semibold text-white/95">访达</span>
        <span>文件</span>
        <span>编辑</span>
        <span>显示</span>
        <span>前往</span>
        <span>窗口</span>
        <span>帮助</span>
        <span className="ml-auto flex items-center gap-1 text-[7px]">
          <span>9:41</span>
        </span>
      </div>

      {/* 访达窗口 */}
      <div
        className="absolute left-1/2 top-[42px] z-[2] h-[194px] w-[312px] -translate-x-1/2 overflow-hidden rounded-[10px]"
        style={{
          background: 'var(--sys-preview-win-bg)',
          color: 'var(--sys-preview-win-text)',
          boxShadow: 'var(--sys-preview-win-shadow)',
        }}
      >
        <div
          className="relative flex h-[22px] items-center gap-1 px-2"
          style={{ background: 'var(--sys-preview-win-title)' }}
        >
          <span className="h-[5px] w-[5px] rounded-full" style={{ background: 'var(--sys-preview-dot-red)' }} />
          <span
            className="h-[5px] w-[5px] rounded-full"
            style={{ background: 'var(--sys-preview-dot-yellow)' }}
          />
          <span
            className="h-[5px] w-[5px] rounded-full"
            style={{ background: 'var(--sys-preview-dot-green)' }}
          />
          <span
            className="absolute inset-x-0 text-center text-[8.5px] font-semibold"
            style={{ color: 'var(--sys-preview-win-title-text)' }}
          >
            项目文稿
          </span>
        </div>

        <div className="flex h-[calc(100%-22px)]">
          {/* 侧栏 */}
          <div
            className="w-[74px] shrink-0 px-1.5 py-2"
            style={{ background: 'var(--sys-preview-win-side)' }}
          >
            <div
              className="mb-1 px-[3px] text-[6.5px] font-semibold tracking-[0.02em]"
              style={{ color: 'var(--sys-preview-win-label)' }}
            >
              个人收藏
            </div>
            {SIDE_ITEMS.map((it) => (
              <div
                key={it.label}
                className="flex h-[17px] items-center gap-1 rounded-[4px] px-[3px] text-[7.5px]"
                style={
                  it.on
                    ? {
                        background: 'var(--sys-preview-select-bg)',
                        color: 'var(--sys-preview-select-text)',
                        fontWeight: 600,
                      }
                    : { color: 'var(--sys-preview-win-sub)' }
                }
              >
                <i
                  className="h-[8px] w-[8px] shrink-0 rounded-[2px]"
                  style={{
                    background: it.on ? 'var(--sys-preview-select-dot)' : 'var(--sys-preview-win-line)',
                  }}
                />
                {it.label}
              </div>
            ))}
            <div className="mt-2 px-[3px] text-[6.5px] font-semibold" style={{ color: 'var(--sys-preview-win-label)' }}>
              位置
            </div>
            <div className="flex h-[17px] items-center gap-1 rounded-[4px] px-[3px] text-[7.5px]" style={{ color: 'var(--sys-preview-win-sub)' }}>
              <i className="h-[8px] w-[8px] shrink-0 rounded-[2px]" style={{ background: 'var(--sys-preview-win-line)' }} />
              iCloud 云盘
            </div>
          </div>

          {/* 文件区 */}
          <div className="min-w-0 flex-1 px-[11px] py-[9px]">
            <div className="text-[9.5px] font-semibold tracking-[-0.01em]" style={{ color: 'var(--sys-preview-win-text)' }}>
              项目文稿
            </div>
            <div className="mt-2 grid grid-cols-3 gap-[7px]">
              {FILES.map((f, i) => (
                <div
                  key={i}
                  className="flex h-[58px] flex-col gap-[5px] rounded-[6px] p-1.5"
                  style={{ background: 'var(--sys-preview-file-bg)' }}
                >
                  <FileIcon color={f.color} />
                  <div className="h-[3px] rounded-[2px]" style={{ background: 'var(--sys-preview-win-line)' }} />
                  <div
                    className="h-[3px] rounded-[2px]"
                    style={{
                      width: f.short ? '62%' : '40%',
                      background: f.short ? 'var(--sys-preview-win-line)' : 'var(--sys-preview-win-line-soft)',
                    }}
                  />
                </div>
              ))}
            </div>
          </div>
        </div>
      </div>

      {/* 底部 dock */}
      <div
        className="absolute bottom-2 left-1/2 z-[3] flex h-[32px] -translate-x-1/2 items-center gap-[5px] rounded-[10px] px-1.5 py-1"
        style={{
          background: 'var(--sys-preview-dock)',
          boxShadow: 'var(--sys-dock-shadow)',
          backdropFilter: 'blur(14px) saturate(160%)',
        }}
      >
        {DOCK.map((c) => (
          <i
            key={c}
            className="h-[24px] w-[24px] rounded-[6px]"
            style={{
              background: `linear-gradient(160deg, var(--sys-preview-dock-${c}-a), var(--sys-preview-dock-${c}-b))`,
            }}
          />
        ))}
      </div>

      {/* 浮标 */}
      <div
        className="absolute left-[10px] top-[10px] z-[4] flex items-center gap-1 rounded-full px-2 py-1 text-[9.5px] font-medium tracking-[0.01em]"
        style={chipStyle}
      >
        {label || '当前设备 · 1080p'}
      </div>
      <div
        className="absolute bottom-[10px] left-[10px] z-[4] flex items-center gap-1 rounded-full px-2 py-1 text-[9.5px] font-medium tracking-[0.01em]"
        style={chipStyle}
      >
        <span
          className="h-[5px] w-[5px] rounded-full ring-2"
          style={{ background: 'var(--sys-preview-live)' }}
        />
        实时
      </div>
      <div
        className="tnum absolute bottom-[10px] right-[10px] z-[4] flex items-center gap-1 rounded-full px-2 py-1 text-[9.5px] font-medium tracking-[0.01em]"
        style={chipStyle}
      >
        {fps && fps > 0 ? `${fps} fps` : '— fps'}
      </div>

      <div
        className="absolute right-[10px] top-[10px] z-[4] grid h-[26px] w-[26px] place-items-center rounded-full"
        style={chipStyle}
      >
        <Maximize2 size={12} />
      </div>
    </div>
  );
}
