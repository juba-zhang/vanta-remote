import './dev/mock-tauri'; // 浏览器预览用假后端；生产构建会被摇树掉
import React from 'react';
import ReactDOM from 'react-dom/client';
import App from './App';
import './styles/tokens.css';
import './index.css';

/* 输入模态：只有按 Tab 时才点亮焦点环 */
window.addEventListener(
  'keydown',
  (e) => {
    if (e.key === 'Tab') document.documentElement.classList.add('kbd-nav');
  },
  true,
);
window.addEventListener(
  'pointerdown',
  () => document.documentElement.classList.remove('kbd-nav'),
  true,
);

ReactDOM.createRoot(document.getElementById('root')!).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>,
);
