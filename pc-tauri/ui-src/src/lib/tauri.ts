/* 对 Tauri 2 全局对象的最小封装（withGlobalTauri: true，不额外引依赖） */

type InvokeFn = <T = unknown>(cmd: string, args?: Record<string, unknown>) => Promise<T>;
type ListenFn = (
  event: string,
  handler: (e: { payload: unknown }) => void,
) => Promise<() => void>;

interface TauriWindow {
  minimize(): Promise<void>;
  maximize(): Promise<void>;
  unmaximize(): Promise<void>;
  close(): Promise<void>;
  isMaximized(): Promise<boolean>;
  startDragging(): Promise<void>;
}

interface TauriGlobal {
  core: { invoke: InvokeFn };
  event: { listen: ListenFn };
  window: { getCurrentWindow(): TauriWindow };
}

declare global {
  interface Window {
    __TAURI__?: TauriGlobal;
  }
}

function g(): TauriGlobal {
  const t = window.__TAURI__;
  if (!t) throw new Error('Tauri 运行时未注入');
  return t;
}

/** 调用后端命令（camelCase 参数，Tauri 2 自动转 snake_case） */
export const invoke: InvokeFn = (cmd, args) => g().core.invoke(cmd, args);

/**
 * 会话命令专用：后端 async 命令在线程池上并发执行，触摸按下/抬起、按键按下/抬起如果并发
 * 派发可能乱序落地；用一条 Promise 链保证严格按调用顺序送达（只用于会话命令，不要用于
 * 帧轮询等高频读接口之外的地方——实际上帧轮询也可以串行，但这里只给写命令用）。
 */
let sessionChain: Promise<unknown> = Promise.resolve();
export function sessionInvoke<T = unknown>(
  cmd: string,
  args?: Record<string, unknown>,
): Promise<T> {
  const next = sessionChain.then(() => invoke<T>(cmd, args));
  sessionChain = next.then(
    () => undefined,
    () => undefined,
  );
  return next;
}

/** 监听后端事件，返回取消函数 */
export function listen(event: string, handler: (payload: unknown) => void): () => void {
  let off: (() => void) | null = null;
  let cancelled = false;
  g()
    .event.listen(event, (e) => handler(e.payload))
    .then((u) => {
      if (cancelled) u();
      else off = u;
    })
    .catch(() => {});
  return () => {
    cancelled = true;
    off?.();
  };
}

export function currentWindow(): TauriWindow {
  return g().window.getCurrentWindow();
}

/** 窗口是否最大化（不可用环境返回 false） */
export async function isMaximized(): Promise<boolean> {
  try {
    return await currentWindow().isMaximized();
  } catch {
    return false;
  }
}