import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// VANTA 桌面端前端（React + TS + Tailwind）。
// 产物直接输出到 ../ui（Tauri 的 frontendDist），固定文件名避免每次构建 churn。
export default defineConfig({
  plugins: [react()],
  base: './',
  build: {
    outDir: '../ui',
    emptyOutDir: true,
    assetsDir: 'assets',
    rollupOptions: {
      output: {
        entryFileNames: 'assets/app.js',
        chunkFileNames: 'assets/[name].js',
        assetFileNames: 'assets/[name][extname]',
      },
    },
  },
});
