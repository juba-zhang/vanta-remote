/* 预览用假后端 —— 只在 `vite dev`（import.meta.env.DEV）且页面没有注入 __TAURI__ 时生效。
 *
 * 作用：在浏览器里跑真实的 React 界面，不需要 Rust 后端、不需要 Tauri 窗口。
 * 生产构建时 `import.meta.env.DEV` 为 false，整段被摇树掉，不会进入桌面安装包。
 *
 * 预览参数（都走 query string）：
 *   ?page=devices|assist|workspace|files|settings|activity   直接落在某一页
 *   ?theme=light|dark                                         指定主题
 *   ?guest=1                                                  未登录态
 *   ?offline=1                                                全部设备离线 + 被控服务关闭
 */

type Handler = (args: Record<string, unknown>) => unknown;

const listeners = new Map<string, Set<(payload: unknown) => void>>();

function emit(event: string, payload: unknown) {
  listeners.get(event)?.forEach((fn) => {
    try {
      fn(payload);
    } catch {
      /* 预览环境不关心监听器异常 */
    }
  });
}

const NOW_DEVICE = {
  device_id: 'FY-7A3C-91D0',
  name: '张天淼 的主机',
  os: 'windows',
  verify_code: '482913',
  online: true,
  lan_ips: '192.168.1.7',
  lan_port: 8899,
};

/* 示例数据对齐 design/apple/pc.html：Mac Studio / Windows 11 工作站 / Pixel 9 Pro / Redmi K20 Pro */
const DEVICES = [
  {
    device_id: '8F3A-2C91',
    name: 'Mac Studio',
    os: 'macOS 15.2 · Apple M2 Max',
    verify_code: '774201',
    online: true,
    lan_ips: '192.168.1.12',
    lan_port: 8899,
  },
  {
    device_id: '2E77-90A4',
    name: 'Windows 11 工作站',
    os: 'Windows 11 Pro · RTX 4090',
    verify_code: '338194',
    online: true,
    lan_ips: '192.168.1.31',
    lan_port: 8899,
  },
  {
    device_id: 'B4C0-6F15',
    name: 'Pixel 9 Pro',
    os: 'Android 15 · 1080×2400',
    verify_code: '905517',
    online: true,
    lan_ips: '',
    lan_port: 0,
  },
  {
    device_id: '7D19-3E62',
    name: 'Redmi K20 Pro',
    os: 'Android 11 · 1080×2340',
    verify_code: '621088',
    online: false,
    lan_ips: '',
    lan_port: 0,
  },
];

const SETTINGS = {
  autoStart: true,
  autoHost: false,
  preventSleep: true,
  fixedPin: false,
  customPin: '',
  allowClipboard: true,
  allowInput: true,
  hotkeys: true,
  textWhole: false,
  hostPort: 8899,
  relayHost: 'relay.feiyu.app',
  relayPort: 9000,
  relayTls: true,
  quality: 'high',
  autoStartReal: true,
  exe: 'C:\\Program Files\\Feiyu\\feiyu.exe',
  settingsPath: 'C:\\Users\\张天淼\\AppData\\Roaming\\Feiyu\\settings.json',
  version: '0.12.1',
};

const LOCAL_FILES = [
  { name: '视频素材', path: 'C:\\Users\\张天淼\\Downloads\\视频素材', dir: true, size: 0 },
  { name: '交接文档.pdf', path: 'C:\\Users\\张天淼\\Downloads\\交接文档.pdf', dir: false, size: 2411520 },
  {
    name: 'feiyu-2.6.0-setup.exe',
    path: 'C:\\Users\\张天淼\\Downloads\\feiyu-2.6.0-setup.exe',
    dir: false,
    size: 48923136,
  },
  {
    name: 'screen-2026-12-14.png',
    path: 'C:\\Users\\张天淼\\Downloads\\screen-2026-12-14.png',
    dir: false,
    size: 1204224,
  },
];

const REMOTE_FILES = [
  { name: 'DCIM', path: '/sdcard/DCIM', dir: true, size: 0 },
  { name: 'Download', path: '/sdcard/Download', dir: true, size: 0 },
  { name: 'IMG_20261214_0912.jpg', path: '/sdcard/IMG_20261214_0912.jpg', dir: false, size: 3882496 },
  { name: '录屏_1204.mp4', path: '/sdcard/录屏_1204.mp4', dir: false, size: 182452224 },
];

export function installMockTauri() {
  if (!import.meta.env.DEV || window.__TAURI__) return;

  const params = new URLSearchParams(location.search);
  const offline = params.get('offline') === '1';
  const guest = params.get('guest') === '1';
  const wantPage = params.get('page');
  const wantTheme = params.get('theme');

  let hostRunning = !offline;

  const hostStatus = () => ({
    running: hostRunning,
    pin: '482913',
    controlled: false,
    seconds: hostRunning ? 7345 : 0,
    device: NOW_DEVICE.name,
    verifyCode: '482913',
    deviceId: NOW_DEVICE.device_id,
    reporting: hostRunning,
    heartbeat: hostRunning ? 3 : 0,
    lastError: '',
  });

  const account = () => ({
    apiBase: 'https://api.feiyu.app',
    loggedIn: !guest,
    username: guest ? '' : '张天淼',
    uid: guest ? '' : 'u_88213',
    remainSecs: 2592000,
    deviceId: NOW_DEVICE.device_id,
    report: {
      verifyCode: '482913',
      deviceId: NOW_DEVICE.device_id,
      reporting: hostRunning,
      heartbeat: 3,
      lastError: '',
    },
  });

  const handlers: Record<string, Handler> = {
    api_status: () => account(),
    api_login: () => account(),
    api_register: () => account(),
    api_logout: () => ({ ok: true }),

    api_devices: () => ({
      devices: DEVICES.map((d) => ({ ...d, online: offline ? false : d.online })),
    }),
    device_ping: (a) => {
      const dev = DEVICES.find((d) => d.device_id === a.deviceId);
      return { ok: !!dev && (offline ? false : dev.online), ms: 4 + (String(a.deviceId).length % 9) * 3 };
    },
    api_rename: () => ({ ok: true }),
    api_delete: () => ({ ok: true }),
    api_lookup: () => ({ lan_ips: '192.168.1.24', lan_port: 8899 }),
    probe_lan: () => '192.168.1.24',
    connect: () => {
      emit('vanta:connected', { device: 'Mac Studio' });
      return { ok: true };
    },
    disconnect: () => {
      emit('vanta:closed', {});
      return { ok: true };
    },
    set_quality: () => ({ ok: true }),
    set_audio: () => ({ ok: true }),

    host_status: () => hostStatus(),
    host_toggle: (a) => {
      hostRunning = !!a.on;
      emit('vanta:host', hostStatus());
      return { ok: true };
    },

    settings_get: () => SETTINGS,
    settings_save: (a) => ({ ...SETTINGS, ...(a.settings as object) }),

    local_list: (a) => ({
      path: (a.dir as string) || 'C:\\Users\\张天淼\\Downloads',
      rows: LOCAL_FILES,
    }),
    file_list: (a) => {
      emit('vanta:files', { path: (a.path as string) || '/sdcard', rows: REMOTE_FILES });
      return { ok: true };
    },
    file_push: () => ({ ok: true }),
    file_pull: () => ({ ok: true }),
    transfer_status: () => ({ up: {}, down: {} }),
  };

  const fakeWindow = {
    minimize: async () => {},
    maximize: async () => {},
    unmaximize: async () => {},
    close: async () => {},
    isMaximized: async () => false,
    startDragging: async () => {},
  };

  window.__TAURI__ = {
    core: {
      invoke: (async (cmd: string, args?: Record<string, unknown>) => {
        const h = handlers[cmd];
        if (!h) {
          console.warn('[preview] 未模拟的命令:', cmd);
          return null;
        }
        return h(args || {});
      }) as never,
    },
    event: {
      listen: (async (event: string, handler: (e: { payload: unknown }) => void) => {
        const set = listeners.get(event) || new Set();
        const fn = (payload: unknown) => handler({ payload });
        set.add(fn);
        listeners.set(event, set);
        return () => set.delete(fn);
      }) as never,
    },
    window: { getCurrentWindow: () => fakeWindow as never },
  };

  if (wantTheme === 'light' || wantTheme === 'dark') localStorage.setItem('vanta.theme', wantTheme);

  // boot() 跑完之后再改页面/会话，否则会被 refreshAccount 覆盖
  const applyPreviewState = () => {
    const store = window.__VANTA_STORE__;
    if (!store) {
      window.setTimeout(applyPreviewState, 60);
      return;
    }
    const st = store.getState();
    if (wantPage && wantPage !== st.page) st.switchPage(wantPage as never);
    if (wantPage === 'workspace' && st.sessions.length === 0) {
      store.setState({
        sessions: [
          {
            id: '8F3A-2C91',
            name: 'Mac Studio',
            verify: '774201',
            relayCode: '8F3A-2C91',
            lanIp: '192.168.1.12',
            lanPort: 8899,
          },
        ],
        wsId: '8F3A-2C91',
        wsName: 'Mac Studio',
        connected: true,
        fps: 60,
        kbps: 12480,
        remotes: REMOTE_FILES,
        localPath: 'C:\\Users\\张天淼\\Downloads',
        locals: LOCAL_FILES,
      });
    }
    if (wantPage === 'files') {
      store.setState({
        connected: true,
        remotePath: '/sdcard',
        remotes: REMOTE_FILES,
        localPath: 'C:\\Users\\张天淼\\Downloads',
        locals: LOCAL_FILES,
      });
    }
  };
  window.setTimeout(applyPreviewState, 350);
}

installMockTauri();
