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
        hairline: 'var(--sys-hairline)',
        cardRing: 'var(--sys-card-ring)',
        accent: 'var(--sys-accent)',
        accentFill: 'var(--sys-accent-fill)',
        onaccent: 'var(--sys-on-accent)',
        winclose: 'var(--sys-window-close)',
        accentText: 'var(--sys-accent-text)',
        accentSoft: 'var(--sys-accent-soft)',
        accentSoft2: 'var(--sys-accent-soft-2)',
        ok: 'var(--sys-ok)',
        warn: 'var(--sys-warn)',
        danger: 'var(--sys-danger)',
        oksoft: 'var(--sys-ok-soft)',
        warnsoft: 'var(--sys-warn-soft)',
        dangersoft: 'var(--sys-danger-soft)',
        teal: 'var(--sys-teal)',
        tealSoft: 'var(--sys-teal-soft)',
        purple: 'var(--sys-purple)',
        purpleSoft: 'var(--sys-purple-soft)',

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

        /* 材质：配合 backdrop-blur-mat 使用 */
        matSidebar: 'var(--sys-mat-sidebar)',
        matBar: 'var(--sys-mat-bar)',
        matInspector: 'var(--sys-mat-inspector)',
        matPopover: 'var(--sys-mat-popover)',
      },

      backdropBlur: {
        mat: 'var(--sys-mat-blur)',
        matSide: 'var(--sys-mat-blur-sidebar)',
        matThin: 'var(--sys-mat-blur-thin)',
      },

      /* 动效时长令牌：duration-fast / base / slow */
      transitionDuration: {
        fast: 'var(--sys-dur-fast)',
        base: 'var(--sys-dur-base)',
        slow: 'var(--sys-dur-slow)',
      },

      /* 字号阶梯（desktop 设计稿）：页面 28/700、Hero 23/700、
         分区标题 15.5/600、行名 13.5/600、行副文 11.5、正文 13、小字 11。 */
      fontSize: {
        windowtitle: ['var(--sys-text-windowtitle)', { lineHeight: '1.1', letterSpacing: '-0.025em', fontWeight: '700' }],
        'large-title': ['var(--sys-text-largetitle)', { lineHeight: '1.15', letterSpacing: '-0.022em', fontWeight: '700' }],
        title: ['var(--sys-text-title)', { lineHeight: 'var(--sys-text-title-lh)', letterSpacing: '-0.01em', fontWeight: '600' }],
        headline: ['var(--sys-text-headline)', { lineHeight: 'var(--sys-text-headline-lh)', fontWeight: '600' }],
        body: ['var(--sys-text-body)', { lineHeight: 'var(--sys-text-body-lh)' }],
        callout: ['var(--sys-text-callout)', { lineHeight: 'var(--sys-text-callout-lh)' }],
        footnote: ['var(--sys-text-footnote)', { lineHeight: 'var(--sys-text-footnote-lh)' }],
        section: ['15.5px', { lineHeight: '1.2', letterSpacing: '-0.01em', fontWeight: '600' }],
        row: ['13.5px', { lineHeight: '1.25', letterSpacing: '-0.005em', fontWeight: '600' }],
        sub: ['11.5px', { lineHeight: '1.3' }],
        tiny: ['10.5px', { lineHeight: '1.2', letterSpacing: '0.01em' }],
      },

      fontFamily: {
        sans: [
          'SF Pro Display',
          'SF Pro Text',
          '-apple-system',
          'BlinkMacSystemFont',
          '"Segoe UI Variable Display"',
          '"Segoe UI"',
          '"Noto Sans SC"',
          '"PingFang SC"',
          '"Microsoft YaHei UI"',
          'sans-serif',
        ],
        mono: ['"SF Mono"', '"Cascadia Code"', '"JetBrains Mono"', 'Consolas', 'monospace'],
      },

      borderRadius: {
        xs: 'var(--sys-r-xs)',
        sm: 'var(--sys-r-sm)',
        md: 'var(--sys-r-md)',
        lg: 'var(--sys-r-lg)',
        xl: 'var(--sys-r-xl)',
        '2xl': 'var(--sys-r-2xl)',
        list: 'var(--sys-r-list)',
        pop: 'var(--sys-r-pop)',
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
        panel: 'var(--sys-shadow-card-full)',
        pop: 'var(--sys-shadow-pop)',
        modal: 'var(--sys-shadow-modal)',
        accent: 'var(--sys-shadow-accent)',
        focus: 'var(--sys-focus-ring)',
        hl: 'var(--sys-highlight)',
        hlStrong: 'var(--sys-highlight-strong)',
        brand: 'var(--sys-brand-shadow)',
        avatar: 'var(--sys-avatar-shadow)',
        btn: 'var(--sys-btn-shadow)',
        win: 'var(--sys-shadow-window)',
        chip: 'var(--sys-chip-shadow)',
        dock: 'var(--sys-dock-shadow)',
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
