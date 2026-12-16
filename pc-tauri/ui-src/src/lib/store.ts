/* 全局状态与全部业务动作（zustand）。
 * 忠实迁移自 v0.11.0 的 app.js：命令、事件、轮询节奏保持一致。
 */
import { create } from 'zustand';
import { invoke, listen, sessionInvoke } from './tauri';
import { revealAtOrigin } from './theme-transition';
import type {
  Account,
  Device,
  FileRow,
  FilterKey,
  HostStatus,
  PageKey,
  RawDevice,
  SessionTab,
  Settings,
  ThemeMode,
  ToastItem,
  TransferState,
} from './types';

export interface LogLine {
  id: number;
  text: string;
  at: string;
}

interface AppState {
  theme: ThemeMode;
  page: PageKey;
  acct: Account | null;
  devices: Device[];
  pings: Record<string, number | null>;
  filter: FilterKey;
  settings: Settings | null;
  host: HostStatus | null;
  sessions: SessionTab[];
  wsId: string;
  wsName: string;
  connected: boolean;
  privacy: boolean;
  audio: boolean;
  quality: boolean;
  selectedDeviceId: string | null;
  fps: number;
  kbps: number;
  localPath: string;
  locals: FileRow[];
  remotePath: string;
  remotes: FileRow[];
  totalUp: number;
  totalDown: number;
  transfer: { status: string; speed: string; pct: number };
  toasts: ToastItem[];
  logs: LogLine[];
  acctModalOpen: boolean;
  connectModalOpen: boolean;
  connectTarget: { deviceId: string; name: string } | null;
  paletteOpen: boolean;

  boot: () => Promise<void>;
  applyTheme: (t: ThemeMode) => void;
  toggleTheme: () => void;
  toggleThemeAt: (x: number, y: number) => Promise<void>;
  switchPage: (p: PageKey) => void;
  toast: (text: string, tone?: ToastItem['tone']) => void;
  dismissToast: (id: number) => void;
  setAcctModal: (v: boolean) => void;
  setConnectModal: (v: boolean, target?: { deviceId: string; name: string } | null) => void;
  setPalette: (v: boolean) => void;
  pushLog: (text: string) => void;

  refreshAccount: () => Promise<Account | null>;
  doLogin: (u: string, p: string, mode: 'login' | 'register') => Promise<void>;
  logout: () => Promise<void>;

  refreshDevices: () => Promise<void>;
  refreshDevicesIfIdle: () => Promise<void>;
  pingAll: () => Promise<void>;
  setFilter: (f: FilterKey) => void;
  renameDevice: (id: string, name: string) => Promise<void>;
  deleteDevice: (id: string) => Promise<void>;

  connectToDevice: (name: string, deviceId: string, verify: string, relayCode?: string) => Promise<void>;
  disconnectSession: () => Promise<void>;
  closeSessionTab: (id: string) => Promise<void>;
  setQualityHigh: (v: boolean) => void;
  setPrivacy: (on: boolean) => void;
  setAudio: (on: boolean) => void;
  setSelectedDevice: (id: string | null) => void;

  refreshHostStatus: () => Promise<void>;
  toggleHostService: () => Promise<void>;
  regenerateCode: () => Promise<void>;

  loadSettings: () => Promise<void>;
  saveSettings: (patch: Partial<Settings>) => Promise<void>;

  refreshLocalList: (dir?: string) => Promise<void>;
  goLocalParent: () => void;
  refreshRemoteList: (dir?: string) => Promise<void>;
  goRemoteParent: () => void;
  pushFile: (path: string) => Promise<void>;
  pullFile: (name: string) => void;
  pollTransfer: (burst?: boolean) => Promise<void>;
}

let toastSeq = 0;
let logSeq = 0;
let lastTransfer = { up: 0, down: 0, at: Date.now() };

export const fmtBytes = (n: number): string => {
  const v = Number(n) || 0;
  if (v >= 1024 ** 3) return (v / 1024 ** 3).toFixed(1) + ' GB';
  if (v >= 1024 ** 2) return (v / 1024 ** 2).toFixed(1) + ' MB';
  if (v >= 1024) return (v / 1024).toFixed(0) + ' KB';
  return v + ' B';
};

export const fmtSpeed = (n: number): string => {
  const v = Number(n) || 0;
  if (v >= 1024 ** 2) return (v / 1024 ** 2).toFixed(1) + ' MB/s';
  if (v >= 1024) return (v / 1024).toFixed(0) + ' KB/s';
  return v.toFixed(0) + ' B/s';
};

const parseCode = (raw: unknown): string => String(raw || '').replace(/\D/g, '');

function mapDevices(raw: unknown): Device[] {
  const list = ((raw as { devices?: RawDevice[] })?.devices) || [];
  return list.map((d) => ({
    id: d.device_id,
    name: d.name || d.device_id,
    os: d.os || '',
    online: !!d.online,
    verify: d.verify_code || '',
    lanIps: d.lan_ips || '',
    lanPort: Number(d.lan_port) || 0,
  }));
}

export const useStore = create<AppState>()((set, get) => ({
  theme: 'dark',
  page: 'devices',
  acct: null,
  devices: [],
  pings: {},
  filter: 'all',
  settings: null,
  host: null,
  sessions: [],
  wsId: '',
  wsName: '',
  connected: false,
  privacy: false,
  audio: true,
  quality: true,
  selectedDeviceId: null,
  fps: 0,
  kbps: 0,
  localPath: '',
  locals: [],
  remotePath: '/sdcard',
  remotes: [],
  totalUp: 0,
  totalDown: 0,
  transfer: { status: '传输队列空闲 · 点击文件右侧按钮开始点对点直传', speed: '当前 —', pct: 0 },
  toasts: [],
  logs: [],
  acctModalOpen: false,
  connectModalOpen: false,
  connectTarget: null,
  paletteOpen: false,

  /* ---------------- 主题 ---------------- */
  applyTheme: (t) => {
    document.documentElement.classList.toggle('light-theme', t === 'light');
    set({ theme: t });
  },
  toggleTheme: () => {
    const next: ThemeMode = get().theme === 'light' ? 'dark' : 'light';
    localStorage.setItem('vanta.theme', next);
    get().applyTheme(next);
    get().toast(next === 'light' ? '已切换至柔和冷白外观' : '已切换至高级石墨黑外观');
  },
  toggleThemeAt: async (x, y) => {
    const next: ThemeMode = get().theme === 'light' ? 'dark' : 'light';
    localStorage.setItem('vanta.theme', next);

    await revealAtOrigin(x, y, () => {
      document.documentElement.classList.toggle('light-theme', next === 'light');
      set({ theme: next });
    });

    get().toast(next === 'light' ? '已切换至柔和冷白外观' : '已切换至高级石墨黑外观');
  },

  switchPage: (p) => {
    set({ page: p, paletteOpen: false });
    if (p === 'devices') void get().refreshDevices();
    if (p === 'dashboard') void get().refreshHostStatus();
    if (p === 'files') {
      void get().refreshLocalList();
      void get().refreshRemoteList();
    }
    if (p === 'settings') void get().loadSettings();
  },

  toast: (text, tone = 'info') => {
    const item: ToastItem = { id: ++toastSeq, text, tone };
    set((s) => ({ toasts: [...s.toasts.slice(-3), item] }));
    window.setTimeout(() => get().dismissToast(item.id), 2800);
  },
  dismissToast: (id) => set((s) => ({ toasts: s.toasts.filter((t) => t.id !== id) })),
  setAcctModal: (v) => set({ acctModalOpen: v }),
  setConnectModal: (v, target = null) => set({ connectModalOpen: v, connectTarget: target }),
  setPalette: (v) => set({ paletteOpen: v }),
  pushLog: (text) => {
    const line: LogLine = {
      id: ++logSeq,
      text,
      at: new Date().toLocaleTimeString('zh-CN', { hour12: false }),
    };
    set((s) => ({ logs: [line, ...s.logs].slice(0, 60) }));
  },

  /* ---------------- 账号 ---------------- */
  refreshAccount: async () => {
    let acct: Account;
    try {
      acct = (await invoke('api_status')) as Account;
    } catch {
      acct = { apiBase: '', loggedIn: false, username: '', uid: '', remainSecs: 0 };
    }
    set({ acct });
    if (acct.loggedIn) {
      // 设备列表/延迟探测走网络，不能阻塞启动（账号服务不可达时曾把界面卡死）
      void (async () => {
        await get().refreshDevices();
        void get().pingAll();
      })();
    }
    return acct;
  },

  doLogin: async (username, password, mode) => {
    await invoke(mode === 'login' ? 'api_login' : 'api_register', { username, password });
    get().toast(mode === 'login' ? '登录成功' : '注册成功，已自动登录', 'ok');
    set({ acctModalOpen: false });
    await get().refreshAccount();
  },

  logout: async () => {
    try {
      await invoke('api_logout');
      set({ devices: [], pings: {} });
      get().toast('已退出账号');
      await get().refreshAccount();
    } catch (e) {
      get().toast('退出失败: ' + e, 'error');
    }
  },

  /* ---------------- 设备 ---------------- */
  refreshDevices: async () => {
    if (!get().acct?.loggedIn) {
      set({ devices: [] });
      return;
    }
    try {
      const devices = mapDevices(await invoke('api_devices'));
      set({ devices });
    } catch (e) {
      set({ devices: [] });
      get().toast('设备列表拉取失败: ' + e, 'error');
    }
  },

  refreshDevicesIfIdle: async () => {
    if (!get().acct?.loggedIn) return;
    try {
      const devices = mapDevices(await invoke('api_devices'));
      if (JSON.stringify(devices) !== JSON.stringify(get().devices)) set({ devices });
    } catch {
      /* 静默 */
    }
  },

  pingAll: async () => {
    if (!get().acct?.loggedIn) return;
    const pings: Record<string, number | null> = { ...get().pings };
    for (const d of get().devices) {
      try {
        const r = (await invoke('device_ping', { deviceId: d.id, code: '' })) as {
          ok: boolean;
          ms: number;
        };
        pings[d.id] = r && r.ok ? r.ms : null;
      } catch {
        pings[d.id] = null;
      }
    }
    set({ pings });
  },

  setFilter: (f) => set({ filter: f }),

  renameDevice: async (id, name) => {
    try {
      await invoke('api_rename', { deviceId: id, name });
      get().toast('已重命名为：' + name, 'ok');
      await get().refreshDevices();
    } catch (e) {
      get().toast('改名失败: ' + e, 'error');
    }
  },

  deleteDevice: async (id) => {
    try {
      await invoke('api_delete', { deviceId: id });
      get().toast('已删除设备', 'ok');
      await get().refreshDevices();
    } catch (e) {
      get().toast('删除失败: ' + e, 'error');
    }
  },

  /* ---------------- 连接会话 ---------------- */
  connectToDevice: async (name, deviceId, verify, relayCode) => {
    const s = get().settings || ({} as Settings);
    if (!get().acct?.loggedIn) {
      set({ acctModalOpen: true });
      return;
    }
    let code = parseCode(verify);
    let look: { lan_ips?: string; lan_port?: number; verify_code?: string } | null = null;
    try {
      look = (await invoke('api_lookup', { deviceId, code })) as {
        lan_ips?: string;
        lan_port?: number;
        verify_code?: string;
      };
    } catch (e) {
      // WebView2 不提供 window.prompt，这里改为打开连接弹窗让用户输入最新验证码
      set({ connectTarget: { deviceId, name }, connectModalOpen: true });
      get().toast(`校验未通过（${e}），请向对方确认最新的 6 位验证码后重试`, 'warn');
      get().pushLog(`校验失败: ${name}`);
      return;
    }

    // 局域网优先：逐个 TCP 探活（800ms），第一个通的直接连，全挂走中继
    const dev = get().devices.find((d) => d.id === deviceId) || ({} as Device);
    const lanIps = String(look?.lan_ips || dev.lanIps || '').trim();
    const lanPort = Number(look?.lan_port || dev.lanPort) || 8899;
    // 同账号校验通过后服务端会下发该设备当前的 verify_code（即被控端握手用的 PIN），
    // 直接拿来握手：同账号无需用户输入验证码，输入了旧码也会被最新码覆盖。
    const pin = look?.verify_code || code || verify || '';
    let lanIp: string | null = null;
    if (lanIps) {
      try {
        lanIp = (await invoke('probe_lan', { candidates: lanIps, port: lanPort })) as string | null;
      } catch {
        lanIp = null;
      }
    }

    set((st) => {
      const sessions = [...st.sessions];
      const sess: SessionTab = { id: deviceId, name, verify: pin, relayCode: relayCode || deviceId, lanIp, lanPort };
      const idx = sessions.findIndex((x) => x.id === sess.id);
      if (idx >= 0) sessions[idx] = sess;
      else sessions.push(sess);
      return { sessions, wsId: deviceId, wsName: name, page: 'workspace' as PageKey };
    });

    const goRelay = async (host: string): Promise<void> => {
      await sessionInvoke('connect', {
        host,
        port: Number(s.relayPort) || 9000,
        pin,
        relay: true,
        deviceCode: relayCode || deviceId,
        tls: s.relayTls !== false,
      });
      get().pushLog(`中继连接 ${host} · ${name}`);
    };

    // 建连失败时把刚挂上的会话标签摘掉，别留一个永远「连接中」的空标签
    const rollback = (text: string, tone: ToastItem['tone'] = 'error') => {
      set((st) => {
        const sessions = st.sessions.filter((x) => x.id !== deviceId);
        if (sessions.length > 0) {
          return { sessions, wsId: sessions[0].id, wsName: sessions[0].name };
        }
        return { sessions, connected: false, wsId: '', wsName: '', page: 'devices' as PageKey };
      });
      get().toast(text, tone);
      get().pushLog(text);
    };

    try {
      if (lanIp) {
        get().toast(`局域网 ${lanIp}:${lanPort} 可达，走直连`);
        await sessionInvoke('connect', {
          host: lanIp,
          port: lanPort,
          pin,
          relay: false,
          deviceCode: '',
          tls: false,
        });
        get().pushLog(`直连 ${lanIp}:${lanPort} · ${name}`);
      } else {
        const relayHost = (s.relayHost || '').trim();
        if (!relayHost) {
          rollback(
            lanIps ? '局域网不可达，且没有配置中继服务器' : '请先在「设置 → 网络与中继」填写中继服务器地址',
            'warn',
          );
          return;
        }
        get().toast(lanIps ? `局域网全部不可达，切中继 ${relayHost}` : `未上报局域网地址，走中继 ${relayHost}`);
        await goRelay(relayHost);
      }
      set({ connected: true });
      get().toast(`已建立与「${name}」的远程会话`, 'ok');
    } catch (e) {
      // 直连建连失败但配置了中继时自动退到中继（AP 隔离、防火墙拦端口等）
      if (lanIp) {
        const relayHost = (s.relayHost || '').trim();
        if (relayHost) {
          get().toast(`直连失败（${e}），改走中继…`, 'warn');
          try {
            await goRelay(relayHost);
            set({ connected: true });
            get().toast(`已建立与「${name}」的远程会话`, 'ok');
            return;
          } catch (e2) {
            rollback('中继连接也失败: ' + e2);
            return;
          }
        }
      }
      rollback('连接失败: ' + e);
    }
  },

  disconnectSession: async () => {
    await sessionInvoke('disconnect', { reason: '控制端主动断开' }).catch(() => {});
    const { wsId, sessions } = get();
    const rest = sessions.filter((x) => x.id !== wsId);
    set({ sessions: rest, connected: false, privacy: false });
    if (rest.length > 0) {
      const next = rest[0];
      void get().connectToDevice(next.name, next.id, next.verify, next.relayCode);
      return;
    }
    get().switchPage('devices');
    get().toast('已安全断开远程桌面会话');
  },

  closeSessionTab: async (id) => {
    const { wsId } = get();
    set((s) => ({ sessions: s.sessions.filter((x) => x.id !== id) }));
    if (id === wsId) await get().disconnectSession();
  },

  setQualityHigh: (v) => {
    set({ quality: v });
    get().toast(v ? '已切换至高清画质（24 Mbps）' : '已切换至低带宽流畅优先（8 Mbps）');
    if (get().connected) {
      void sessionInvoke('set_quality', v ? { bitrate: 24_000_000, drop: 1 } : { bitrate: 8_000_000, drop: 2 }).catch(
        () => {},
      );
    }
  },

  setPrivacy: (on) => set({ privacy: on }),

  setAudio: (on) => {
    set({ audio: on });
    void sessionInvoke('set_audio', { on }).catch(() => {});
    get().toast(on ? '声音已开启' : '声音已静音');
  },

  setSelectedDevice: (id) => set({ selectedDeviceId: id }),

  /* ---------------- 被控服务 ---------------- */
  refreshHostStatus: async () => {
    try {
      const host = (await invoke('host_status')) as HostStatus;
      set({ host });
    } catch {
      set({ host: null });
    }
  },

  toggleHostService: async () => {
    try {
      const on = !(get().host && get().host!.running);
      await invoke('host_toggle', { on });
      await new Promise((r) => setTimeout(r, 700));
      await get().refreshHostStatus();
      get().toast(on ? '已开启本机被控服务' : '已停止本机被控服务', 'ok');
    } catch (e) {
      get().toast('切换失败: ' + e, 'error');
    }
  },

  regenerateCode: async () => {
    try {
      const h = get().host || ((await invoke('host_status')) as HostStatus);
      if (h && h.running) {
        await invoke('host_toggle', { on: false });
        await new Promise((r) => setTimeout(r, 500));
      }
      await invoke('host_toggle', { on: true });
      await new Promise((r) => setTimeout(r, 1000));
      await get().refreshHostStatus();
      get().toast('已刷新本机动态验证码', 'ok');
    } catch (e) {
      get().toast('操作失败: ' + e, 'error');
    }
  },

  /* ---------------- 设置 ---------------- */
  loadSettings: async () => {
    try {
      const settings = (await invoke('settings_get')) as Settings;
      set({ settings });
    } catch {
      set({ settings: {} as Settings });
    }
  },

  saveSettings: async (patch) => {
    const merged = { ...(get().settings || ({} as Settings)), ...patch } as Settings;
    try {
      const settings = (await invoke('settings_save', { settings: merged })) as Settings;
      set({ settings });
      get().toast('设置已保存', 'ok');
    } catch (e) {
      get().toast('保存失败: ' + e, 'error');
    }
  },

  /* ---------------- 文件传输 ---------------- */
  refreshLocalList: async (dir) => {
    const target = dir == null ? get().localPath || '' : dir;
    try {
      const r = (await invoke('local_list', { dir: target })) as { path: string; rows: FileRow[] };
      set({ localPath: r.path, locals: r.rows || [] });
    } catch (e) {
      get().toast('读取本地目录失败: ' + e, 'error');
    }
  },

  goLocalParent: () => {
    const p = get().localPath;
    if (!p) return;
    const t = p.replace(/[\\/]+$/, '');
    const idx = Math.max(t.lastIndexOf('\\'), t.lastIndexOf('/'));
    if (idx > 0) {
      void get().refreshLocalList(idx === 2 && t[1] === ':' ? t.slice(0, 3) : t.slice(0, idx));
    }
  },

  refreshRemoteList: async (dir) => {
    if (!get().connected) return;
    try {
      await invoke('file_list', { path: dir == null ? get().remotePath : dir });
    } catch (e) {
      get().toast('请求远程目录失败: ' + e, 'error');
    }
  },

  goRemoteParent: () => {
    const { connected, remotePath } = get();
    if (!connected || !remotePath || remotePath === '/') return;
    const p = remotePath.replace(/\/+$/, '');
    const idx = p.lastIndexOf('/');
    void get().refreshRemoteList(idx <= 0 ? '/' : p.slice(0, idx));
  },

  pushFile: async (path) => {
    if (!get().connected) {
      get().toast('请先连接远程设备', 'warn');
      return;
    }
    try {
      set((s) => ({
        transfer: { ...s.transfer, status: '正在发送: ' + path.split(/[\\/]/).pop() },
      }));
      await invoke('file_push', { path });
      void get().pollTransfer(true);
    } catch (e) {
      get().toast('发送失败: ' + e, 'error');
    }
  },

  pullFile: (name) => {
    if (!get().connected) {
      get().toast('请先连接远程设备', 'warn');
      return;
    }
    const rp = get().remotePath;
    const p = rp.endsWith('/') ? rp + name : rp + '/' + name;
    invoke('file_pull', { path: p }).catch((e) => get().toast('下载失败: ' + e, 'error'));
  },

  pollTransfer: async (burst) => {
    if (!get().connected) return;
    try {
      const t = (await invoke('transfer_status')) as TransferState;
      const up = t.up || {};
      const down = t.down || {};
      const total = (up.total || 0) + (down.total || 0);
      const done = Math.max(up.done || 0, 0) + Math.max(down.done || 0, 0);
      const now = Date.now();
      const dt = Math.max(1, now - lastTransfer.at) / 1000;
      const delta = (up.done || 0) - lastTransfer.up + (down.done || 0) - lastTransfer.down;
      const speed = delta / dt;
      lastTransfer = { up: up.done || 0, down: down.done || 0, at: now };

      let status: string;
      if (up.name && (up.done || 0) < (up.total || 0))
        status = `正在上传: ${up.name}（${fmtBytes(up.done || 0)} / ${fmtBytes(up.total || 0)}）`;
      else if (down.name && (down.done || 0) < (down.total || 0))
        status = `正在下载: ${down.name}（${fmtBytes(down.done || 0)} / ${fmtBytes(down.total || 0)}）`;
      else if (up.name || down.name) status = `传输完成: ${up.name || down.name}`;
      else status = '传输队列空闲 · 点击文件右侧按钮开始点对点直传';

      set((s) => ({
        transfer: {
          status,
          speed: speed > 0 ? '当前 ' + fmtSpeed(speed) : '当前 —',
          pct: total > 0 ? Math.min(100, Math.round((done / total) * 100)) : 0,
        },
        totalUp: Math.max(s.totalUp, up.done || 0),
        totalDown: Math.max(s.totalDown, down.done || 0),
      }));
    } catch {
      /* 断开时轮询会失败，忽略 */
    }
    if (burst) setTimeout(() => void get().pollTransfer(false), 300);
  },

  /* ---------------- 启动 ---------------- */
  boot: async () => {
    const saved = localStorage.getItem('vanta.theme');
    if (saved === 'light') get().applyTheme('light');

    // 后端事件 —— 与 v0.11.0 app.js 完全一致的六路事件 + 日志
    listen('vanta:connected', (p) => {
      const d = (p as { device?: string }) || {};
      set({ connected: true });
      if (d.device) set({ wsName: d.device });
      void get().refreshRemoteList(get().remotePath);
      get().pushLog(`远程会话已连接: ${d.device || get().wsName}`);
    });
    listen('vanta:closed', () => {
      set({ connected: false, privacy: false, fps: 0, kbps: 0 });
      get().toast('远程会话已断开', 'warn');
      get().pushLog('远程会话已断开');
    });
    listen('vanta:stats', (p) => {
      const s = (p as { fps?: number; kbps?: number }) || {};
      set({ fps: s.fps || 0, kbps: s.kbps || 0 });
    });
    listen('vanta:files', (p) => {
      const d = (p as { path?: string; rows?: FileRow[] }) || {};
      set({ remotePath: d.path || get().remotePath, remotes: d.rows || [] });
    });
    listen('vanta:pull', (p) => {
      const d = (p as { state?: string; name?: string; msg?: string }) || {};
      if (d.state === 'begin') get().toast('开始接收 ' + d.name);
      if (d.state === 'done') {
        get().toast('文件已保存至 Downloads\\VANTA', 'ok');
        void get().refreshLocalList();
      }
      if (d.state === 'error') get().toast('下载失败: ' + (d.msg || ''), 'error');
    });
    listen('vanta:host', () => {
      void get().refreshHostStatus();
    });
    listen('vanta:clip', (p) => {
      const t = ((p as { text?: string }) || {}).text || '';
      if (t) get().toast('对端剪贴板已同步: ' + String(t).slice(0, 36));
    });
    listen('vanta:log', (p) => {
      const msg = ((p as { msg?: string }) || {}).msg || '';
      if (msg) get().pushLog(msg);
    });

    await get().refreshAccount();
    await get().loadSettings();
    await get().refreshHostStatus();
    void get().refreshLocalList();
    void get().pollTransfer(false);

    // 轮询节奏与 v0.11.0 一致：15s ping / 20s 设备静默刷新 / 2s 传输 / 8s host
    window.setInterval(() => {
      if (!document.hidden) void get().pingAll();
    }, 15000);
    window.setInterval(() => {
      if (!document.hidden) void get().refreshDevicesIfIdle();
    }, 20000);
    window.setInterval(() => void get().pollTransfer(false), 2000);
    window.setInterval(() => {
      if (get().connected) void get().refreshHostStatus();
    }, 8000);
  },
}));

/** 当前本机识别码（登录后由账号服务下发） */
export function localDeviceId(): string {
  const st = useStore.getState();
  return st.acct?.deviceId || st.host?.deviceId || '';
}

/* 供 CDP / e2e 冒烟脚本读取内部状态（只读用途） */
declare global {
  interface Window {
    __VANTA_STORE__?: typeof useStore;
  }
}
if (typeof window !== 'undefined') window.__VANTA_STORE__ = useStore;
