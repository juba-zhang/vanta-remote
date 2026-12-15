/* VANTA 桌面端 —— 与 Rust 后端命令 / 事件一一对应的类型定义 */

export type PageKey = 'dashboard' | 'devices' | 'assist' | 'workspace' | 'files' | 'settings' | 'activity';
export type FilterKey = 'all' | 'online' | 'offline';
export type ThemeMode = 'dark' | 'light';

/** api_status / api_login / api_register 的返回 */
export interface Account {
  apiBase: string;
  loggedIn: boolean;
  username: string;
  uid: string;
  remainSecs: number;
  deviceId?: string;
  report?: ReportStatus;
}

export interface ReportStatus {
  verifyCode?: string;
  deviceId?: string;
  reporting?: boolean;
  heartbeat?: number;
  lastError?: string;
}

/** api_devices 里的一台设备（后端原样字段） */
export interface RawDevice {
  device_id: string;
  name: string;
  os: string;
  verify_code: string;
  online: boolean;
  lan_ips: string;
  lan_port: number;
}

/** 前端规范化后的设备 */
export interface Device {
  id: string;
  name: string;
  os: string;
  online: boolean;
  verify: string;
  lanIps: string;
  lanPort: number;
}

/** settings_get：Settings 结构 + 附加诊断字段 */
export interface Settings {
  autoStart: boolean;
  autoHost: boolean;
  preventSleep: boolean;
  fixedPin: boolean;
  customPin: string;
  allowClipboard: boolean;
  allowInput: boolean;
  hotkeys: boolean;
  textWhole: boolean;
  hostPort: number;
  relayHost: string;
  relayPort: number;
  relayTls: boolean;
  quality: string;
  autoStartReal?: boolean;
  exe?: string;
  settingsPath?: string;
  version?: string;
}

/** host_status */
export interface HostStatus {
  running: boolean;
  pin: string;
  controlled: boolean;
  seconds: number;
  device: string;
  verifyCode?: string;
  deviceId?: string;
  reporting?: boolean;
  heartbeat?: number;
  lastError?: string;
}

/** 工作区里的一个会话标签 */
export interface SessionTab {
  id: string;
  name: string;
  verify: string;
  relayCode: string;
  lanIp: string | null;
  lanPort: number;
}

export interface FileRow {
  name: string;
  path: string;
  dir: boolean;
  size: number;
}

export interface TransferState {
  up: { name?: string; total?: number; done?: number };
  down: { name?: string; total?: number; done?: number };
}

export interface ToastItem {
  id: number;
  text: string;
  tone: 'info' | 'ok' | 'warn' | 'error';
}