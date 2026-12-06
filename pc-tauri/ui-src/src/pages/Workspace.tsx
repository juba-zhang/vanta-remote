/* 远程桌面：会话标签 + 实时画面 + 键鼠注入 + 画质/隐私/截屏工具栏 */
import { useCallback, useEffect, useRef, useState } from 'react';
import {
  Camera,
  Eye,
  EyeOff,
  Gauge,
  Lock,
  Maximize2,
  Monitor,
  Plus,
  Power,
  Volume2,
  VolumeX,
  X,
} from 'lucide-react';
import { useStore } from '../lib/store';
import { invoke } from '../lib/tauri';
import { cls } from '../lib/utils';
import { Button, Empty, Segmented } from '../components/ui';

const KEYMAP: Record<string, number> = {
  Enter: 66,
  Backspace: 67,
  Escape: 4,
  Tab: 61,
  Delete: 112,
  ' ': 62,
  ArrowUp: 19,
  ArrowDown: 20,
  ArrowLeft: 21,
  ArrowRight: 22,
  Home: 122,
  End: 123,
  PageUp: 92,
  PageDown: 93,
  Insert: 124,
};

for (let i = 1; i <= 12; i++) KEYMAP[`F${i}`] = 130 + i;

export function Workspace() {
  const sessions = useStore((s) => s.sessions);
  const wsId = useStore((s) => s.wsId);
  const wsName = useStore((s) => s.wsName);
  const connected = useStore((s) => s.connected);
  const privacy = useStore((s) => s.privacy);
  const quality = useStore((s) => s.quality);
  const fps = useStore((s) => s.fps);
  const kbps = useStore((s) => s.kbps);
  const setQualityHigh = useStore((s) => s.setQualityHigh);
  const setPrivacy = useStore((s) => s.setPrivacy);
  const connectToDevice = useStore((s) => s.connectToDevice);
  const disconnectSession = useStore((s) => s.disconnectSession);
  const closeSessionTab = useStore((s) => s.closeSessionTab);
  const setConnectModal = useStore((s) => s.setConnectModal);
  const switchPage = useStore((s) => s.switchPage);
  const toast = useStore((s) => s.toast);

  const canvasRef = useRef<HTMLCanvasElement>(null);
  const wrapRef = useRef<HTMLDivElement>(null);
  const drawRect = useRef({ x: 0, y: 0, w: 1, h: 1 });
  const remoteDims = useRef({ w: 1920, h: 1080 });
  const seqRef = useRef(0);
  const rafRef = useRef(0);
  const lastMove = useRef(0);
  const dragging = useRef(false);
  const [audio, setAudio] = useState(true);
  const [statsVisible, setStatsVisible] = useState(true);
  const [sessionSecs, setSessionSecs] = useState(0);

  /* ---------------- 画面绘制 ---------------- */
  const drawFrame = useCallback((bmp: ImageBitmap) => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const dpr = Math.min(2, window.devicePixelRatio || 1);
    const box = wrapRef.current?.getBoundingClientRect();
    if (!box) return;
    const cw = Math.max(1, Math.floor(box.width));
    const ch = Math.max(1, Math.floor(box.height));
    if (canvas.width !== cw * dpr || canvas.height !== ch * dpr) {
      canvas.width = cw * dpr;
      canvas.height = ch * dpr;
      canvas.style.width = cw + 'px';
      canvas.style.height = ch + 'px';
    }
    const ctx = canvas.getContext('2d');
    if (!ctx) return;
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.fillStyle = '#0c0e14';
    ctx.fillRect(0, 0, cw, ch);

    const scale = Math.min(cw / bmp.width, ch / bmp.height);
    const dw = Math.max(1, Math.round(bmp.width * scale));
    const dh = Math.max(1, Math.round(bmp.height * scale));
    const dx = Math.round((cw - dw) / 2);
    const dy = Math.round((ch - dh) / 2);
    drawRect.current = { x: dx, y: dy, w: dw, h: dh };
    ctx.imageSmoothingEnabled = true;
    ctx.imageSmoothingQuality = 'high';
    ctx.drawImage(bmp, dx, dy, dw, dh);
  }, []);

  const tick = useCallback(async () => {
    const canvas = canvasRef.current;
    if (!canvas || !useStore.getState().connected) {
      rafRef.current = requestAnimationFrame(() => void tick());
      return;
    }
    try {
      const seq = await invoke<number>('frame_seq');
      if (seq !== seqRef.current) {
        seqRef.current = seq;
        const raw = await invoke<ArrayBuffer | Uint8Array>('frame_data');
        const bytes = raw instanceof Uint8Array ? raw : new Uint8Array(raw as ArrayBuffer);
        if (bytes.byteLength > 0) {
          const blob = new Blob([bytes], { type: 'image/jpeg' });
          const bmp = await createImageBitmap(blob);
          drawFrame(bmp);
          bmp.close();
        }
      }
    } catch {
      /* 断线时忽略 */
    }
    rafRef.current = requestAnimationFrame(() => void tick());
  }, [drawFrame]);

  useEffect(() => {
    let alive = true;
    const start = async () => {
      try {
        const dims = await invoke<[number, number]>('frame_dims');
        if (alive && Array.isArray(dims) && dims.length >= 2) {
          remoteDims.current = { w: dims[0] || 1920, h: dims[1] || 1080 };
        }
      } catch {
        /* ignore */
      }
    };
    void start();
    rafRef.current = requestAnimationFrame(() => void tick());
    return () => {
      alive = false;
      cancelAnimationFrame(rafRef.current);
    };
  }, [tick]);

  /* 会话计时 */
  useEffect(() => {
    if (!connected) {
      setSessionSecs(0);
      return;
    }
    const t0 = Date.now();
    const id = window.setInterval(() => setSessionSecs(Math.floor((Date.now() - t0) / 1000)), 1000);
    return () => window.clearInterval(id);
  }, [connected]);

  /* ---------------- 坐标换算 ---------------- */
  const toRemote = (clientX: number, clientY: number) => {
    const r = drawRect.current;
    const remote = remoteDims.current;
    const px = ((clientX - r.x) / Math.max(1, r.w)) * remote.w;
    const py = ((clientY - r.y) / Math.max(1, r.h)) * remote.h;
    return {
      x: Math.round(Math.min(remote.w - 1, Math.max(0, px))),
      y: Math.round(Math.min(remote.h - 1, Math.max(0, py))),
    };
  };

  const sendTouch = (x: number, y: number, action: 0 | 1) => {
    void invoke('send_touch', { x, y, action }).catch(() => {});
  };

  /* ---------------- 键盘 ---------------- */
  useEffect(() => {
    if (!connected) return;
    const onKeyDown = (e: KeyboardEvent) => {
      const target = e.target as HTMLElement | null;
      if (target && /INPUT|TEXTAREA|SELECT/.test(target.tagName)) return;
      if (e.ctrlKey && e.altKey && (e.key === 'Delete' || e.key === 'Del')) {
        e.preventDefault();
        void invoke('send_key', { code: 4672 }).catch(() => {});
        return;
      }
      if (e.ctrlKey && e.altKey) {
        if (e.key === '1') return setQualityHigh(false);
        if (e.key === '2') return setQualityHigh(true);
        if (e.key.toLowerCase() === 'd') {
          e.preventDefault();
          void disconnectSession();
          return;
        }
      }
      const mapped = KEYMAP[e.key];
      if (mapped) {
        e.preventDefault();
        void invoke('send_key', { code: mapped }).catch(() => {});
        return;
      }
      if (e.key.length === 1 && !e.ctrlKey && !e.altKey && !e.metaKey) {
        e.preventDefault();
        void invoke('send_text', { text: e.key }).catch(() => {});
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [connected, disconnectSession, setQualityHigh]);

  /* ---------------- 截屏 ---------------- */
  const screenshot = async () => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    try {
      const dataUrl = canvas.toDataURL('image/png');
      const path = await invoke<string>('save_screenshot', { dataUrl });
      toast('截图已保存: ' + path, 'ok');
    } catch (e) {
      toast('截图失败: ' + e, 'error');
    }
  };

  /* ---------------- 隐私模式 ---------------- */
  const togglePrivacy = () => {
    const next = !privacy;
    setPrivacy(next);
    void invoke('privacy_set', { on: next }).catch(() => {});
    toast(next ? '隐私模式已开启，远端只能看到黑屏' : '隐私模式已关闭');
  };

  /* ---------------- 声音 ---------------- */
  const toggleAudio = () => {
    const next = !audio;
    setAudio(next);
    void invoke('set_audio', { on: next }).catch(() => toast('音频切换失败', 'error'));
    toast(next ? '声音已开启' : '声音已静音');
  };

  const fullscreen = () => {
    const el = wrapRef.current?.parentElement;
    if (!el) return;
    if (document.fullscreenElement) void document.exitFullscreen();
    else void el.requestFullscreen().catch(() => {});
  };

  const empty = sessions.length === 0;

  return (
    <div className="flex h-full flex-col gap-3">
      {/* 会话标签 */}
      <div className="flex items-center gap-1.5">
        <div className="flex min-w-0 flex-1 items-center gap-1 overflow-x-auto">
          {sessions.map((s) => (
            <div
              key={s.id}
              className={cls(
                'group flex h-[32px] shrink-0 items-center gap-2 rounded-lg border px-2.5 text-[12px] transition-colors',
                s.id === wsId
                  ? 'border-line bg-raised font-medium text-ink'
                  : 'border-transparent text-ink3 hover:bg-raised/60 hover:text-ink2',
              )}
            >
              <button
                className="flex max-w-[180px] items-center gap-2"
                onClick={() => {
                  if (s.id !== wsId) void connectToDevice(s.name, s.id, s.verify, s.relayCode);
                }}
                title={s.name}
              >
                <Monitor size={13} className={s.id === wsId ? 'text-brand' : ''} />
                <span className="truncate">{s.name}</span>
              </button>
              <button
                className="text-ink3 opacity-60 transition-opacity hover:text-danger group-hover:opacity-100"
                onClick={() => void closeSessionTab(s.id)}
                aria-label="关闭会话"
              >
                <X size={12} />
              </button>
            </div>
          ))}
        </div>
        <Button size="sm" variant="ghost" onClick={() => setConnectModal(true)}>
          <Plus size={13} /> 新会话
        </Button>
      </div>

      {/* 画面 */}
      <div className="relative min-h-0 flex-1 overflow-hidden rounded-xl2 border border-line bg-[#0b0d12]">
        <div
          ref={wrapRef}
          className="absolute inset-0"
          onMouseDown={(e) => {
            if (!connected) return;
            dragging.current = true;
            const p = toRemote(e.clientX, e.clientY);
            sendTouch(p.x, p.y, 1);
          }}
          onMouseMove={(e) => {
            if (!connected) return;
            const now = Date.now();
            if (now - lastMove.current < 33) return;
            lastMove.current = now;
            const p = toRemote(e.clientX, e.clientY);
            sendTouch(p.x, p.y, dragging.current ? 1 : 1);
          }}
          onMouseUp={(e) => {
            if (!connected) return;
            dragging.current = false;
            const p = toRemote(e.clientX, e.clientY);
            sendTouch(p.x, p.y, 0);
          }}
          onMouseLeave={(e) => {
            if (!connected || !dragging.current) return;
            dragging.current = false;
            const p = toRemote(e.clientX, e.clientY);
            sendTouch(p.x, p.y, 0);
          }}
          onContextMenu={(e) => e.preventDefault()}
        >
          <canvas ref={canvasRef} className={cls('absolute inset-0 h-full w-full', connected ? 'cursor-default' : 'opacity-0')} />

          {!connected ? (
            <div className="absolute inset-0 flex items-center justify-center">
              <div className="max-w-[420px] px-6 text-center">
                <Empty
                  icon={<Monitor size={30} />}
                  title={empty ? '还没有进行中的远程会话' : `正在连接「${wsName}」…`}
                  hint={
                    empty
                      ? '从「设备」「远程协助」页发起连接，或在命令面板里直接输入设备名。'
                      : '正在校验验证码并探测局域网，稍等片刻。'
                  }
                />
                {empty ? (
                  <div className="mt-1 flex justify-center gap-2">
                    <Button variant="primary" onClick={() => setConnectModal(true)}>
                      <Plus size={15} /> 发起连接
                    </Button>
                    <Button variant="ghost" onClick={() => switchPage('assist')}>
                      远程协助
                    </Button>
                  </div>
                ) : null}
              </div>
            </div>
          ) : null}

          {/* 隐私遮罩 */}
          {connected && privacy ? (
            <div className="pointer-events-none absolute inset-0 z-10 flex items-center justify-center bg-[#0c0e14]">
              <div className="text-center">
                <Lock size={26} className="mx-auto text-ink3" />
                <div className="mt-2 text-[14px] font-medium text-ink2">隐私模式已开启</div>
                <p className="mt-1 text-[11.5px] text-ink3">远端看到的是黑屏，点击工具栏的「隐私」可关闭</p>
              </div>
            </div>
          ) : null}

          {/* 顶部悬浮工具条 */}
          {connected ? (
            <div className="absolute left-3 right-3 top-3 z-20 flex items-center gap-2">
              <div className="flex items-center gap-1.5 rounded-xl border border-line bg-surface/95 px-2 py-1.5 shadow-xl backdrop-blur">
                <Segmented
                  value={quality ? 'hd' : 'smooth'}
                  options={[
                    { value: 'hd', label: '高清' },
                    { value: 'smooth', label: '流畅' },
                  ]}
                  onChange={(v) => setQualityHigh(v === 'hd')}
                />
                <span className="mx-1 h-4 w-px bg-line" />
                <IconAction active={!privacy} onClick={togglePrivacy} title={privacy ? '关闭隐私模式' : '开启隐私模式'}>
                  {privacy ? <EyeOff size={15} /> : <Eye size={15} />}
                </IconAction>
                <IconAction active={audio} onClick={toggleAudio} title={audio ? '静音远端声音' : '开启远端声音'}>
                  {audio ? <Volume2 size={15} /> : <VolumeX size={15} />}
                </IconAction>
                <IconAction onClick={() => void screenshot()} title="截取当前画面">
                  <Camera size={15} />
                </IconAction>
                <IconAction onClick={fullscreen} title="全屏">
                  <Maximize2 size={15} />
                </IconAction>
                <span className="mx-1 h-4 w-px bg-line" />
                <button
                  onClick={() => void disconnectSession()}
                  className="flex h-[28px] items-center gap-1.5 rounded-lg bg-danger/15 px-2.5 text-[11.5px] font-medium text-[#ff6961] transition-colors hover:bg-danger/25"
                >
                  <Power size={12} /> 断开
                </button>
              </div>

              <div className="ml-auto flex items-center gap-2 rounded-xl border border-line bg-surface/95 px-3 py-1.5 shadow-xl backdrop-blur">
                {statsVisible ? (
                  <>
                    <span className="flex items-center gap-1.5 text-[11px] text-ink2">
                      <Gauge size={12} className="text-ok" />
                      <span className="tnum">{fps || '—'}</span> fps
                    </span>
                    <span className="h-3 w-px bg-line" />
                    <span className="tnum text-[11px] text-ink3">{kbps ? `${kbps} kbps` : '——'}</span>
                    <span className="h-3 w-px bg-line" />
                  </>
                ) : null}
                <span className="tnum text-[11px] text-ink3">
                  {String(Math.floor(sessionSecs / 60)).padStart(2, '0')}:{String(sessionSecs % 60).padStart(2, '0')}
                </span>
                <button className="text-ink3 hover:text-ink" onClick={() => setStatsVisible((v) => !v)} title="切换统计">
                  <Gauge size={12} />
                </button>
              </div>
            </div>
          ) : null}

          {connected ? (
            <div className="pointer-events-none absolute bottom-2.5 left-1/2 z-20 -translate-x-1/2 rounded-full border border-line bg-surface/80 px-3 py-1 text-[10.5px] text-ink3 backdrop-blur">
              Ctrl+Alt+Del 发送三键 · Ctrl+Alt+1/2 切画质 · Ctrl+Alt+D 断开
            </div>
          ) : null}
        </div>
      </div>

      {/* 底部状态条 */}
      <div className="flex items-center gap-3 px-1 text-[11px] text-ink3">
        <span className={cls('flex items-center gap-1.5', connected ? 'text-ok' : '')}>
          <span className={cls('h-[6px] w-[6px] rounded-full', connected ? 'bg-ok' : 'bg-ink3')} />
          {connected ? `已连接 · ${wsName}` : '未连接'}
        </span>
        <span>画质 {quality ? '高清 24 Mbps' : '流畅 8 Mbps'}</span>
        <span className="ml-auto">点按画面即可操作远端 · 键盘输入会直接转发</span>
      </div>
    </div>
  );
}

function IconAction({
  children,
  onClick,
  title,
  active,
}: {
  children: React.ReactNode;
  onClick: () => void;
  title: string;
  active?: boolean;
}) {
  return (
    <button
      title={title}
      onClick={onClick}
      className={cls(
        'grid h-[28px] w-[28px] place-items-center rounded-lg transition-colors',
        active ? 'text-ink2 hover:bg-hover hover:text-ink' : 'text-ink3 hover:bg-hover hover:text-ink2',
      )}
    >
      {children}
    </button>
  );
}
