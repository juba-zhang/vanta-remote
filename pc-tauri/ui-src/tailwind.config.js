/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{ts,tsx}'],
  theme: {
    extend: {
      /* 语义色 → CSS 变量（styles/tokens.css）。新代码用这一组；
         旧的 win/side/card/... 保留，保证未改造页面不崩。 */
      colors: {
        label: 'var(--sys-label)',
        label2: 'var(--sys-label-2)',
        label3: 'var(--sys-label-3)',
        bgwin: 'var(--sys-bg-window)',
        bgside: 'var(--sys-bg-sidebar)',
        content: 'var(--sys-bg-content)',
        fill1: 'var(--sys-fill-1)',
        fill2: 'var(--sys-fill-2)',
        fill3: 'var(--sys-fill-3)',
        sep: 'var(--sys-separator)',
        sepstrong: 'var(--sys-separator-strong)',
        accent: 'var(--sys-accent)',
        accentFill: 'var(--sys-accent-fill)',
        onaccent: 'var(--sys-on-accent)',
        winclose: 'var(--sys-window-close)',
        accentText: 'var(--sys-accent-text)',
        accentSoft: 'var(--sys-accent-soft)',
        ok: 'var(--sys-ok)',
        warn: 'var(--sys-warn)',
        danger: 'var(--sys-danger)',
        oksoft: 'var(--sys-ok-soft)',
        warnsoft: 'var(--sys-warn-soft)',
        dangersoft: 'var(--sys-danger-soft)',

        win: 'var(--sys-bg-window)',
        side: 'var(--sys-bg-sidebar)',
        card: 'var(--sys-bg-content)',
        raised: 'var(--sys-fill-1)',
        hover: 'var(--sys-fill-2)',
        line: 'var(--sys-separator)',
        ink: 'var(--sys-label)',
        ink2: 'var(--sys-label-2)',
        ink3: 'var(--sys-label-3)',
        brand: 'var(--sys-accent)',
        brandSoft: 'var(--sys-accent-soft)',

        /* 材质：配合 backdrop-mat 使用 */
        matSidebar: 'var(--sys-mat-sidebar)',
        matBar: 'var(--sys-mat-bar)',
        matPopover: 'var(--sys-mat-popover)',
      },

      backdropBlur: {
        mat: 'var(--sys-mat-blur)',
        matThin: 'var(--sys-mat-blur-thin)',
      },

      /* 动效时长令牌：duration-fast / base / slow */
      transitionDuration: {
        fast: 'var(--sys-dur-fast)',
        base: 'var(--sys-dur-base)',
        slow: 'var(--sys-dur-slow)',
      },

      /* 字号阶梯：Apple Dynamic Type 权重映射（v0.15）
         显示档（windowtitle / large-title）用 Regular，不做加重；
         title 对应 Apple「Headline 17 Semibold」，headline 对应「Subhead 15 Regular」。 */
      fontSize: {
        windowtitle: ['var(--sys-text-windowtitle)', { lineHeight: 'var(--sys-text-windowtitle-lh)', letterSpacing: '-0.02em', fontWeight: '400' }],
        'large-title': ['var(--sys-text-largetitle)', { lineHeight: 'var(--sys-text-largetitle-lh)', letterSpacing: '-0.015em', fontWeight: '400' }],
        title: ['var(--sys-text-title)', { lineHeight: 'var(--sys-text-title-lh)', letterSpacing: '-0.01em', fontWeight: '600' }],
        headline: ['var(--sys-text-headline)', { lineHeight: 'var(--sys-text-headline-lh)', fontWeight: '400' }],
        body: ['var(--sys-text-body)', { lineHeight: 'var(--sys-text-body-lh)' }],
        callout: ['var(--sys-text-callout)', { lineHeight: 'var(--sys-text-callout-lh)' }],
        footnote: ['var(--sys-text-footnote)', { lineHeight: 'var(--sys-text-footnote-lh)' }],
      },

      fontFamily: {
        sans: [
          '-apple-system',
          'BlinkMacSystemFont',
          '"Segoe UI Variable Display"',
          '"Segoe UI"',
          '"PingFang SC"',
          '"Microsoft YaHei UI"',
          'sans-serif',
        ],
        mono: ['"JetBrains Mono"', '"Cascadia Code"', 'Consolas', 'monospace'],
      },

      borderRadius: {
        xs: 'var(--sys-r-xs)',
        sm: 'var(--sys-r-sm)',
        md: 'var(--sys-r-md)',
        lg: 'var(--sys-r-lg)',
        xl: 'var(--sys-r-xl)',
        '2xl': 'var(--sys-r-2xl)',
        xl2: 'var(--sys-r-xl)',
      },

      /* 间距只允许 4 的倍数：4/8/12/16/20/24/32/40/48 + 三个行高 */
      spacing: {
        t1: 'var(--sys-s1)',
        t2: 'var(--sys-s2)',
        t3: 'var(--sys-s3)',
        t4: 'var(--sys-s4)',
        t5: 'var(--sys-s5)',
        t6: 'var(--sys-s6)',
        t7: 'var(--sys-s7)',
        t8: 'var(--sys-s8)',
        t9: 'var(--sys-s9)',
        row: 'var(--sys-row-h)',
        'row-sm': 'var(--sys-row-h-sm)',
        'row-lg': 'var(--sys-row-h-lg)',
      },

      boxShadow: {
        card: 'var(--sys-shadow-card)',
        pop: 'var(--sys-shadow-pop)',
        modal: 'var(--sys-shadow-modal)',
        focus: 'var(--sys-focus-ring)',
        hl: 'var(--sys-highlight)',
        hlStrong: 'var(--sys-highlight-strong)',
      },

      transitionTimingFunction: {
        standard: 'cubic-bezier(0.32, 0.72, 0, 1)',
        out: 'cubic-bezier(0.22, 1, 0.36, 1)',
      },

      keyframes: {
        'page-in': {
          '0%': { opacity: '0', transform: 'translateY(6px)' },
          '100%': { opacity: '1', transform: 'translateY(0)' },
        },
        'palette-in': {
          '0%': { opacity: '0', transform: 'translateY(-8px) scale(0.985)' },
          '100%': { opacity: '1', transform: 'translateY(0) scale(1)' },
        },
        'toast-in': {
          '0%': { opacity: '0', transform: 'translateY(10px) scale(0.98)' },
          '100%': { opacity: '1', transform: 'translateY(0) scale(1)' },
        },
        pulseDot: {
          '0%, 100%': { opacity: '1', transform: 'scale(1)' },
          '50%': { opacity: '0.45', transform: 'scale(0.82)' },
        },
      },
      animation: {
        'page-in': 'page-in var(--sys-dur-slow) var(--sys-ease-out)',
        'palette-in': 'palette-in var(--sys-dur-base) var(--sys-ease-out)',
        'toast-in': 'toast-in var(--sys-dur-base) var(--sys-ease-out)',
        'pulse-dot': 'pulseDot 1.8s ease-in-out infinite',
      },
    },
  },
  plugins: [],
};
