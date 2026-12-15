/**
 * theme-transition.ts —— 主题切换的圆形扩散（View Transitions + clip-path）
 *
 * 零依赖。放在 src/lib/theme-transition.ts。
 * 不碰任何业务状态：调用方传一个"切换主题"的闭包进来，其余全由这里负责。
 */

type VTTransition = {
  ready: Promise<void>;
  finished: Promise<void>;
  updateCallbackDone: Promise<void>;
  skipTransition: () => void;
};

type VTDocument = Document & {
  startViewTransition?: (cb: () => void) => VTTransition;
};

export interface RevealOptions {
  /** 扩散时长，默认 800ms（低于 700ms 会觉得赶） */
  duration?: number;
  /** 缓动，默认放软的 easeOutQuint */
  easing?: string;
  /** 起始半径，默认 14px：不从 0 起步，少一次“炸点” */
  startRadius?: number;
  /** 半径余量，默认 1.08：贴边点击也能盖满 */
  overshoot?: number;
}

export function supportsViewTransition(): boolean {
  return typeof (document as VTDocument).startViewTransition === 'function';
}

export function prefersReducedMotion(): boolean {
  return window.matchMedia('(prefers-reduced-motion: reduce)').matches;
}

/**
 * 以 (x, y) 为圆心播放扩散，并把本轮主题切换交给 applyTheme 执行。
 * 不支持 View Transitions 或系统要求减弱动态效果时，直接瞬时切换。
 */
export async function revealAtOrigin(
  x: number,
  y: number,
  applyTheme: () => void,
  options: RevealOptions = {},
): Promise<void> {
  const {
    duration = 800,
    easing = 'cubic-bezier(0.25, 1, 0.4, 1)',
    startRadius = 14,
    overshoot = 1.08,
  } = options;

  const doc = document as VTDocument;

  if (!doc.startViewTransition || prefersReducedMotion()) {
    applyTheme();
    return;
  }

  // 圆心到最远角的距离；乘余量，避免圆刚好卡在角落留一条旧色缝
  const radius =
    Math.hypot(
      Math.max(x, window.innerWidth - x),
      Math.max(y, window.innerHeight - y),
    ) * overshoot;

  const transition = doc.startViewTransition(applyTheme);

  try {
    await transition.ready;
  } catch {
    // 快照阶段被打断（连点、路由跳走），直接放弃动画
    return;
  }

  document.documentElement.animate(
    {
      clipPath: [
        `circle(${startRadius}px at ${x}px ${y}px)`,
        `circle(${radius}px at ${x}px ${y}px)`,
      ],
    },
    {
      duration,
      easing,
      fill: 'both',
      pseudoElement: '::view-transition-new(root)',
    },
  );

  try {
    await transition.finished;
  } catch {
    // 被 skipTransition 打断，静默
  }
}
