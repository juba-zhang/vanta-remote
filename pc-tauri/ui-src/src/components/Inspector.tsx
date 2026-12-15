/* 右侧属性面板（300px 毛玻璃）：选中设备详情 / 连接信息 / 控制权限 / 快捷操作 / 最近活动
   设计稿：design/apple/pc.html（.inspector） */
import { useEffect, useMemo } from 'react';
import {
  Copy,
  Eye,
  Monitor,
  Upload,
  CheckSquare,
  UploadCloud,
  MonitorPlay,
} from 'lucide-react';
import { useStore } from '../lib/store';
import type { Device } from '../lib/types';
import { Switch } from './ui';

function osTone(os: string): 'blue' | 'teal' | 'green' | 'purple' | 'gray' {
  const s = (os || '').toLowerCase();
  if (s.includes('mac') || s.includes('darwin') || s.includes('ios')) return 'blue';
  if (s.includes('win')) return 'teal';
  if (s.includes('android') || s.includes('linux')) return 'green';
  return 'purple';
}

const TILE_TONE: Record<string, string> = {
  blue: 'bg-accentSoft text-accentText',
  teal: 'bg-tealSoft text-teal',
  green: 'bg-oksoft text-ok',
  purple: 'bg-purpleSoft text-purple',
  gray: 'bg-fill2 text-label2',
};

export function Inspector() {
  const devices = useStore((s) => s.devices);
  const selectedId = useStore((s) => s.selectedDeviceId);
  const setSelected = useStore((s) => s.setSelectedDevice);
  const pings = useStore((s) => s.pings);
  const connected = useStore((s) => s.connected);
  const wsId = useStore((s) => s.wsId);
  const quality = useStore((s) => s.quality);
  const audio = useStore((s) => s.audio);
  const privacy = useStore((s) => s.privacy);
  const fps = useStore((s) => s.fps);
  const kbps = useStore((s) => s.kbps);
  const logs = useStore((s) => s.logs);
  const settings = useStore((s) => s.settings);
  const setQualityHigh = useStore((s) => s.setQualityHigh);
  const setAudio = useStore((s) => s.setAudio);
  const setPrivacy = useStore((s) => s.setPrivacy);
  const saveSettings = useStore((s) => s.saveSettings);
  const connectToDevice = useStore((s) => s.connectToDevice);
  const switchPage = useStore((s) => s.switchPage);
  const toast = useStore((s) => s.toast);

  const device: Device | undefined = useMemo(() => {
    if (devices.length === 0) return undefined;
    const bySel = selectedId ? devices.find((d) => d.id === selectedId) : undefined;
    return bySel || devices.find((d) => d.id === wsId) || devices.find((d) => d.online) || devices[0];
  }, [devices, selectedId, wsId]);

  const live = !!device && connected && (wsId === device.id || wsId === '');
  const ping = device ? pings[device.id] : null;
  const tone = device ? osTone(device.os) : 'gray';
  const link = live ? (device?.lanIps ? '局域网直连' : '中继') : '—';

  /* 没有选中项时把当前展示的设备写回 store，保证行高亮与面板一致 */
  useEffect(() => {
    if (device && selectedId !== device.id) setSelected(device.id);
  }, [device, selectedId, setSelected]);

  const connect = async () => {
    if (!device) return;
    if (live) {
      switchPage('workspace');
      return;
    }
    if (!device.online) {
      toast('设备当前离线，无法连接', 'warn');
      return;
    }
    switchPage('workspace');
    await connectToDevice(device.name, device.id, device.verify, device.id);
  };

  const watchOnly = async () => {
    if (!device) return;
    setPrivacy(true);
    switchPage('workspace');
    if (!live) await connectToDevice(device.name, device.id, device.verify, device.id);
  };

  const copyId = () => {
    if (!device) return;
    void navigator.clipboard.writeText(device.id).then(() => toast('设备 ID 已复制', 'ok'));
  };

  return (
    <aside className="flex w-[300px] shrink-0 flex-col overflow-hidden px-[18px] pb-4 pt-[18px] backdrop-blur-mat hairline-l bg-matInspector">
      <div className="text-tiny font-semibold tracking-[0.08em] text-label3">设备详情</div>

      {!device ? (
        <div className="mt-3 rounded-[14px] bg-fill1 px-3 py-4 text-callout leading-relaxed text-label2">
          还没有可显示的设备。登录账号同步设备列表，或点右上角「发起连接」直接输入识别码与验证码。
        </div>
      ) : (
        <>
          <div className="mt-2.5 flex items-center gap-3">
            <div className={`grid h-[46px] w-[46px] shrink-0 place-items-center rounded-[12px] ${TILE_TONE[tone]}`}>
              <Monitor size={22} />
            </div>
            <div className="min-w-0 flex-1">
              <div className="truncate text-section font-semibold leading-tight tracking-[-0.01em] text-label">
                {device.name}
              </div>
              <div className="mt-0.5 truncate text-footnote text-label2">
                {device.os || '未知系统'}
                {device.lanIps ? ` · ${device.lanIps}` : ''}
              </div>
            </div>
            <div
              className={
                device.online
                  ? 'flex h-[22px] shrink-0 items-center gap-1.5 rounded-full bg-oksoft px-2 text-footnote font-semibold text-ok'
                  : 'flex h-[22px] shrink-0 items-center gap-1.5 rounded-full bg-fill2 px-2 text-footnote font-semibold text-label2'
              }
            >
              <span
                className={`h-[5px] w-[5px] rounded-full ${device.online ? 'bg-ok' : 'bg-label3'}`}
                aria-hidden="true"
              />
              {device.online ? '在线' : '离线'}
            </div>
          </div>

          <div className="mb-3 mt-3.5 h-[0.5px] bg-hairline" />

          {/* 连接 */}
          <section>
            <div className="text-tiny font-semibold tracking-[0.08em] text-label3">连接</div>
            <div className="mt-1">
              <InsRow
                k="链路"
                v={
                  <>
                    {live ? <span className="h-[6px] w-[6px] rounded-full bg-ok" /> : null}
                    {link}
                  </>
                }
              />
              <InsRow k="延迟" v={ping != null && device.online ? `${ping} ms` : '—'} />
              <InsRow
                k="画质"
                v={live ? `${quality ? '高清' : '流畅'} · ${fps || '—'} fps` : '—'}
              />
              <InsRow k="编码" v={live ? '自动协商' : '—'} />
              <InsRow k="码率" v={live && kbps > 0 ? `${(kbps / 1000).toFixed(1)} Mbps` : '—'} />
            </div>
          </section>

          {/* 控制权限 */}
          <section className="mt-3.5">
            <div className="text-tiny font-semibold tracking-[0.08em] text-label3">控制权限</div>
            <div className="mt-1">
              <ToggleRow
                k="远程控制"
                checked={!privacy}
                onChange={(v) => {
                  setPrivacy(!v);
                  toast(v ? '已关闭隐私模式，允许操作远端桌面' : '已开启隐私模式（隐藏远端画面）');
                }}
                label="远程控制"
              />
              <ToggleRow
                k="剪贴板同步"
                checked={settings?.allowClipboard !== false}
                onChange={(v) => void saveSettings({ allowClipboard: v })}
                label="剪贴板同步"
              />
              <ToggleRow
                k="声音传输"
                checked={audio}
                onChange={(v) => setAudio(v)}
                label="声音传输"
              />
              <ToggleRow
                k="高清画质"
                checked={quality}
                onChange={(v) => setQualityHigh(v)}
                label="高清画质"
              />
            </div>
          </section>

          {/* 快捷操作 */}
          <section className="mt-3.5">
            <div className="text-tiny font-semibold tracking-[0.08em] text-label3">快捷操作</div>
            <div className="mt-1.5 flex flex-col gap-2">
              <button
                type="button"
                onClick={() => void connect()}
                data-testid="inspector-connect"
                className="flex h-[34px] items-center justify-center gap-1.5 rounded-[10px] bg-accent text-callout font-semibold text-white shadow-btn transition-[filter] duration-fast hover:brightness-110 active:brightness-95"
              >
                <MonitorPlay size={15} />
                {live ? '进入远程桌面' : '开始远程控制'}
              </button>
              <div className="flex gap-2">
                <button
                  type="button"
                  onClick={() => void watchOnly()}
                  className="flex h-[32px] flex-1 items-center justify-center gap-1.5 rounded-[10px] bg-fill1 text-footnote font-medium text-label transition-colors duration-fast hover:bg-fill2"
                >
                  <Eye size={14} className="text-label2" />
                  仅观看
                </button>
                <button
                  type="button"
                  onClick={() => {
                    setSelected(device.id);
                    switchPage('files');
                  }}
                  className="flex h-[32px] flex-1 items-center justify-center gap-1.5 rounded-[10px] bg-fill1 text-footnote font-medium text-label transition-colors duration-fast hover:bg-fill2"
                >
                  <Upload size={14} className="text-label2" />
                  传输文件
                </button>
              </div>
            </div>
          </section>

          {/* 最近活动 */}
          <section className="mt-3.5">
            <div className="text-tiny font-semibold tracking-[0.08em] text-label3">最近活动</div>
            <div className="mt-2 flex flex-col gap-2.5">
              {logs.length === 0 ? (
                <div className="text-footnote text-label3">暂无活动记录</div>
              ) : (
                logs.slice(0, 2).map((l) => (
                  <div key={l.id} className="flex items-start gap-2.5">
                    <div className="grid h-[24px] w-[24px] shrink-0 place-items-center rounded-sm bg-accentSoft text-accentText">
                      <CheckSquare size={13} />
                    </div>
                    <div className="min-w-0">
                      <div className="truncate text-callout font-medium text-label">{l.text}</div>
                      <div className="mt-0.5 text-tiny text-label3">{l.at}</div>
                    </div>
                  </div>
                ))
              )}
              {logs.length > 0 ? (
                <button
                  type="button"
                  onClick={() => switchPage('activity')}
                  className="flex items-center gap-1 self-start text-footnote font-medium text-accentText hover:underline"
                >
                  <UploadCloud size={12} /> 查看全部活动
                </button>
              ) : null}
            </div>
          </section>
        </>
      )}

      <div className="mt-auto flex items-center justify-between gap-2 border-t-[0.5px] border-hairline pt-2.5">
        <span className="text-tiny tracking-[0.02em] text-label3">设备 ID</span>
        <button
          type="button"
          onClick={copyId}
          disabled={!device}
          className="flex items-center gap-1 text-tiny tracking-[0.02em] text-label2 transition-colors hover:text-label disabled:opacity-50"
        >
          <span className="font-mono">{device?.id || '——'}</span>
          <Copy size={12} className="text-label3" />
        </button>
      </div>
    </aside>
  );
}

function InsRow({ k, v }: { k: string; v: React.ReactNode }) {
  return (
    <div className="flex h-[28px] items-center justify-between gap-2">
      <span className="flex items-center gap-1.5 text-callout text-label2">{k}</span>
      <span className="tnum flex items-center gap-1.5 text-callout font-medium text-label">{v}</span>
    </div>
  );
}

function ToggleRow({
  k,
  checked,
  onChange,
  label,
}: {
  k: string;
  checked: boolean;
  onChange: (v: boolean) => void;
  label: string;
}) {
  return (
    <div className="flex h-[38px] items-center justify-between gap-2">
      <span className="text-callout text-label">{k}</span>
      <Switch checked={checked} onChange={onChange} label={label} />
    </div>
  );
}
