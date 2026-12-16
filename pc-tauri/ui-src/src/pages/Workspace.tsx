/* 远程桌面：PageHeader（会话切换放 actions）+ 内容面画面区 + 底部悬浮工具栏 + 统计浮层
 *
 * v0.14 重构要点：
 * 1. 画面是一块「内容面」：纯黑 bg-black + rounded-xl + shadow-card，不再描边 + 半透明假玻璃。
 * 2. 工具条只有一条，浮在画面底部居中（bg-matPopover + shadow-pop + backdrop-blur-mat），
 *    按钮 28×28 rounded-full，只留图标，语义靠 aria-label / title。
 * 3. 统计不再满屏小灰字，改成右上角浮层里的 <Stat>（帧率 / 码率 / 时长），可切换显隐。
 * 4. 逻辑层（帧轮询、坐标换算、键盘注入、截屏、隐私、音频、全屏）逐字保留。
 */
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
import { invoke, sessionInvoke } from '../lib/tauri';
import { cls } from '../lib/utils';
import { Button, Dot, Empty, PageHeader, Segmented, Stat } from '../components/ui';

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
  const viewRef = useRef({ cw: 1, ch: 1, dpr: 1 });
  const ctxRef = useRef<CanvasRenderingContext2D | null>(null);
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
    const { cw, ch, dpr } = viewRef.current;
    if (cw < 1 || ch < 1) return;
    if (canvas.width !== cw * dpr || canvas.height !== ch * dpr) {
      canvas.width = cw * dpr;
      canvas.height = ch * dpr;
      canvas.style.width = cw + 'px';
      canvas.style.height = ch + 'px';
      ctxRef.current = null;
    }
    const ctx = ctxRef.current ?? (ctxRef.current = canvas.getContext('2d'));
    if (!ctx) return;
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    /* 信箱边（letterbox）用纯黑：与内容面的纯黑底一致，不引入第二档暗色 */
    ctx.fillStyle = 'black';
    ctx.fillRect(0, 0, cw, ch);

    const scale = Math.min(cw / bmp.width, ch / bmp.height);
    const dw = Math.max(1, Math.round(bmp.width * scale));
    const dh = Math.max(1, Math.round(bmp.height * scale));
    const dx = Math.round((cw - dw) / 2);
    const dy = Math.round((ch - dh) / 2);
    drawRect.current = { x: dx, y: dy, w: dw, h: dh };
    ctx.imageSmoothingEnabled = true;
    /* 实时视频用 medium 缩放：high 在 1080p→900px 的降采样上每帧要多花数毫秒 */
    ctx.imageSmoothingQuality = 'medium';
    ctx.drawImage(bmp, dx, dy, dw, dh);
  }, []);

  /* 缓存画面容器尺寸：ResizeObserver 只在尺寸变化时更新，避免每帧 getBoundingClientRect 强制同步布局 */
  useEffect(() => {
    const wrap = wrapRef.current;
    if (!wrap) return;
    const update = () => {
      const box = wrap.getBoundingClientRect();
      viewRef.current = {
        cw: Math.max(1, Math.floor(box.width)),
        ch: Math.max(1, Math.floor(box.height)),
        dpr: Math.min(2, window.devicePixelRatio || 1),
      };
    };
    update();
    const ro = new ResizeObserver(update);
    ro.observe(wrap);
    return () => ro.disconnect();
  }, []);

  const tick = useCallback(async () => {
    const canvas = canvasRef.current;
    if (!canvas || !useStore.getState().connected) {
      rafRef.current = requestAnimationFrame(() => void tick());
      return;
    }
    try {
      /* 一次 invoke 同时带回序号 + JPEG：[seq:u64 LE][jpeg]，没新帧返回空 */
      const raw = await invoke<ArrayBuffer | Uint8Array>('frame_poll', { since: seqRef.current });
      const bytes = raw instanceof Uint8Array ? raw : new Uint8Array(raw as ArrayBuffer);
      if (bytes.byteLength > 8) {
        const view = new DataView(bytes.buffer, bytes.byteOffset, 8);
        seqRef.current = Number(view.getBigUint64(0, true));
        const jpeg = bytes.subarray(8);
        const blob = new Blob([jpeg], { type: 'image/jpeg' });
        const bmp = await createImageBitmap(blob);
        drawFrame(bmp);
        bmp.close();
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
    void sessionInvoke('send_touch', { x, y, action }).catch(() => {});
  };

  /* ---------------- 键盘 ---------------- */
  useEffect(() => {
    if (!connected) return;
    const onKeyDown = (e: KeyboardEvent) => {
      const target = e.target as HTMLElement | null;
      if (target && /INPUT|TEXTAREA|SELECT/.test(target.tagName)) return;
      if (e.ctrlKey && e.altKey && (e.key === 'Delete' || e.key === 'Del')) {
        e.preventDefault();
        void sessionInvoke('send_key', { code: 4672 }).catch(() => {});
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
        void sessionInvoke('send_key', { code: mapped }).catch(() => {});
        return;
      }
      if (e.key.length === 1 && !e.ctrlKey && !e.altKey && !e.metaKey) {
        e.preventDefault();
        void sessionInvoke('send_text', { text: e.key }).catch(() => {});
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
    void sessionInvoke('privacy_set', { on: next }).catch(() => {});
    toast(next ? '隐私模式已开启，远端只能看到黑屏' : '隐私模式已关闭');
  };

  /* ---------------- 声音 ---------------- */
  const toggleAudio = () => {
    const next = !audio;
    setAudio(next);
    void sessionInvoke('set_audio', { on: next }).catch(() => toast('音频切换失败', 'error'));
    toast(next ? '声音已开启' : '声音已静音');
  };

  const fullscreen = () => {
    const el = wrapRef.current?.parentElement;
    if (!el) return;
    if (document.fullscreenElement) void document.exitFullscreen();
    else void el.requestFullscreen().catch(() => {});
  };

  const empty = sessions.length === 0;
  const mmss = `${String(Math.floor(sessionSecs / 60)).padStart(2, '0')}:${String(sessionSecs % 60).padStart(2, '0')}`;

  return (
    <div className="flex min-h-0 flex-col">
      <PageHeader
        title="远程桌面"
        subtitle={
          connected
            ? `正在操作「${wsName || '远端设备'}」· 画面是本机解码的实时帧，键鼠事件直接注入远端。`
            : '还没有进行中的会话：从「设备」或「远程协助」发起连接，连上后画面与工具条会出现在这里。'
        }
        actions={
          <>
            {/* 会话切换器：胶囊分段，选中态用 fill-3 而不是描边 */}
            {sessions.length > 0 ? (
              <div className="flex max-w-96 items-center gap-1 overflow-x-auto rounded-full bg-fill1 p-1 no-drag">
                {sessions.map((s) => (
                  <div
                    key={s.id}
                    className={cls(
                      'flex h-7 shrink-0 items-center rounded-full pl-3 pr-1 transition-colors duration-fast',
                      s.id === wsId ? 'bg-fill3 text-label' : 'text-label2 hover:bg-fill2',
                    )}
                  >
                    <button
                      type="button"
                      className="flex max-w-40 items-center gap-1.5"
                      onClick={() => {
                        if (s.id !== wsId) void connectToDevice(s.name, s.id, s.verify, s.relayCode);
                      }}
                      title={s.name}
                    >
                      <Monitor size={13} className={s.id === wsId ? 'text-accentText' : 'text-label3'} />
                      <span className="truncate text-callout">{s.name}</span>
                    </button>
                    <button
                      type="button"
                      className="ml-1 grid h-5 w-5 place-items-center rounded-full text-label3 transition-colors duration-fast hover:bg-fill2 hover:text-danger"
                      onClick={() => void closeSessionTab(s.id)}
                      aria-label="关闭会话"
                      title="关闭会话"
                    >
                      <X size={12} />
                    </button>
                  </div>
                ))}
              </div>
            ) : null}
            <Button size="sm" variant="glass" onClick={() => setConnectModal(true)}>
              <Plus size={13} /> 新会话
            </Button>
          </>
        }
      />

      {/* ---------- 画面：内容面（纯黑），浮层都在这一块里面 ---------- */}
      <section className="relative aspect-video min-h-96 w-full overflow-hidden rounded-xl bg-black shadow-card">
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
          <canvas
            ref={canvasRef}
            className={cls('absolute inset-0 h-full w-full', connected ? 'cursor-default' : 'opacity-0')}
          />

          {!connected ? (
            <div className="absolute inset-0 flex items-center justify-center">
              <div className="max-w-96 px-6 text-center">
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
            <div className="pointer-events-none absolute inset-0 z-10 flex items-center justify-center bg-black">
              <div className="text-center">
                <Lock size={26} className="mx-auto text-label3" />
                <div className="mt-2 text-headline text-label2">隐私模式已开启</div>
                <p className="mt-1 text-callout text-label3">远端看到的是黑屏，点击工具栏的「隐私」可关闭</p>
              </div>
            </div>
          ) : null}

          {/* 快捷键提示：左上角一枚薄胶囊，不再是一条满宽小灰字 */}
          {connected ? (
            <div className="pointer-events-none absolute left-4 top-4 z-20 rounded-full bg-matPopover px-3 py-1.5 text-footnote text-label3">
              Ctrl+Alt+Del 发送三键 · Ctrl+Alt+1/2 切画质 · Ctrl+Alt+D 断开
            </div>
          ) : null}

          {/* 统计浮层：右上角，数值用 Stat（大标题档），不再铺一行小灰字 */}
          {connected && statsVisible ? (
            <div className="absolute right-4 top-4 z-20 flex items-start gap-5 rounded-xl bg-matPopover px-4 py-3 shadow-pop">
              <Stat label="帧率" value={fps || '—'} unit="fps" tone="ok" />
              <Stat label="码率" value={kbps || '——'} unit={kbps ? 'kbps' : undefined} />
              <Stat label="时长" value={mmss} />
            </div>
          ) : null}

          {/* 工具条：浮在画面底部居中 */}
          {connected ? (
            <div className="absolute bottom-4 left-1/2 z-20 flex -translate-x-1/2 items-center gap-1 rounded-full bg-matPopover px-1.5 py-1.5 shadow-pop">
              <Segmented
                value={quality ? 'hd' : 'smooth'}
                options={[
                  { value: 'hd', label: '高清' },
                  { value: 'smooth', label: '流畅' },
                ]}
                onChange={(v) => setQualityHigh(v === 'hd')}
              />
              <span className="mx-1 h-4 border-l border-sepstrong" aria-hidden="true" />

              <IconAction
                label={privacy ? '关闭隐私模式' : '开启隐私模式'}
                active={!privacy}
                onClick={togglePrivacy}
              >
                {privacy ? <EyeOff size={15} /> : <Eye size={15} />}
              </IconAction>
              <IconAction
                label={audio ? '静音远端声音' : '开启远端声音'}
                active={audio}
                onClick={toggleAudio}
              >
                {audio ? <Volume2 size={15} /> : <VolumeX size={15} />}
              </IconAction>
              <IconAction label="截取当前画面" onClick={() => void screenshot()}>
                <Camera size={15} />
              </IconAction>
              <IconAction label="全屏" onClick={fullscreen}>
                <Maximize2 size={15} />
              </IconAction>
              <IconAction label="切换统计" active={statsVisible} onClick={() => setStatsVisible((v) => !v)}>
                <Gauge size={15} />
              </IconAction>

              <span className="mx-1 h-4 border-l border-sepstrong" aria-hidden="true" />
              <button
                type="button"
                onClick={() => void disconnectSession()}
                aria-label="断开"
                title="断开"
                className="flex h-7 items-center gap-1.5 rounded-full bg-dangersoft px-3 text-callout font-medium text-danger transition-colors duration-fast hover:bg-fill2 no-drag"
              >
                <Power size={12} /> 断开
              </button>
            </div>
          ) : null}
        </div>
      </section>

      {/* ---------- 会话状态条：一行，不用一排小灰字 ---------- */}
      <div className="mt-6 flex flex-wrap items-center gap-x-4 gap-y-1 text-callout text-label3">
        <span className={cls('flex items-center gap-2', connected ? 'text-ok' : 'text-label3')}>
          <Dot tone={connected ? 'ok' : 'idle'} pulse={connected} />
          {connected ? `已连接 · ${wsName}` : '未连接'}
        </span>
        <span>画质 {quality ? '高清 24 Mbps' : '流畅 8 Mbps'}</span>
        <span className="ml-auto">点按画面即可操作远端 · 键盘输入会直接转发</span>
      </div>
    </div>
  );
}

/* 工具按钮：28×28 胶囊，只留图标，语义交给 aria-label / title */
function IconAction({
  children,
  onClick,
  label,
  active,
}: {
  children: React.ReactNode;
  onClick: () => void;
  label: string;
  active?: boolean;
}) {
  return (
    <button
      type="button"
      title={label}
      aria-label={label}
      onClick={onClick}
      className={cls(
        'grid h-7 w-7 shrink-0 place-items-center rounded-full transition-colors duration-fast no-drag',
        active ? 'text-label hover:bg-fill2' : 'text-label2 hover:bg-fill2 hover:text-label',
      )}
    >
      {children}
    </button>
  );
}
