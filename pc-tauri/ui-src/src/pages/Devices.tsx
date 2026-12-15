/* 设备页（design/apple/pc.html）：
 *   页头（大标题 + 分段筛选）→ 在线会话 Hero（左预览 + 右详情/指标）→ 我的设备列表。
 *   选中行与右侧属性面板（Inspector）联动；行右键弹出操作菜单。 */
import { useMemo, useState } from 'react';
import {
  ChevronRight,
  Copy,
  Eye,
  Laptop,
  Monitor,
  MoreHorizontal,
  Pencil,
  RefreshCw,
  Smartphone,
  Trash2,
} from 'lucide-react';
import { useStore } from '../lib/store';
import type { Device, FilterKey } from '../lib/types';
import { cls } from '../lib/utils';
import { Modal, TextInput } from '../components/ui';
import { RemotePreview } from '../components/RemotePreview';

const FILTERS: { value: FilterKey; label: string }[] = [
  { value: 'all', label: '全部' },
  { value: 'online', label: '在线' },
  { value: 'offline', label: '离线' },
];

function osKind(os: string): 'mac' | 'win' | 'phone' | 'other' {
  const s = (os || '').toLowerCase();
  if (s.includes('mac') || s.includes('darwin') || s.includes('ios')) return 'mac';
  if (s.includes('win')) return 'win';
  if (s.includes('android') || s.includes('linux')) return 'phone';
  return 'other';
}

function OsIcon({ os, size = 18 }: { os: string; size?: number }) {
  const k = osKind(os);
  if (k === 'mac') return <Laptop size={size} />;
  if (k === 'win') return <Monitor size={size} />;
  return <Smartphone size={size} />;
}

function tileTone(d: Device): string {
  if (!d.online) return 'bg-fill2 text-label2';
  const k = osKind(d.os);
  if (k === 'mac') return 'bg-accentSoft text-accentText';
  if (k === 'win') return 'bg-tealSoft text-teal';
  if (k === 'phone') return 'bg-oksoft text-ok';
  return 'bg-purpleSoft text-purple';
}

export function Devices() {
  const acct = useStore((s) => s.acct);
  const devices = useStore((s) => s.devices);
  const pings = useStore((s) => s.pings);
  const filter = useStore((s) => s.filter);
  const setFilter = useStore((s) => s.setFilter);
  const refreshDevices = useStore((s) => s.refreshDevices);
  const renameDevice = useStore((s) => s.renameDevice);
  const deleteDevice = useStore((s) => s.deleteDevice);
  const connectToDevice = useStore((s) => s.connectToDevice);
  const switchPage = useStore((s) => s.switchPage);
  const setAcctModal = useStore((s) => s.setAcctModal);
  const selectedId = useStore((s) => s.selectedDeviceId);
  const setSelected = useStore((s) => s.setSelectedDevice);
  const connected = useStore((s) => s.connected);
  const wsId = useStore((s) => s.wsId);
  const privacy = useStore((s) => s.privacy);
  const setPrivacy = useStore((s) => s.setPrivacy);
  const fps = useStore((s) => s.fps);
  const kbps = useStore((s) => s.kbps);
  const toast = useStore((s) => s.toast);

  const [renaming, setRenaming] = useState<Device | null>(null);
  const [newName, setNewName] = useState('');
  const [confirmDel, setConfirmDel] = useState<Device | null>(null);
  const [menu, setMenu] = useState<{ device: Device; x: number; y: number } | null>(null);

  const onlineCount = devices.filter((d) => d.online).length;
  const offlineCount = devices.length - onlineCount;

  const list = useMemo(() => {
    return devices.filter((d) => {
      if (filter === 'online' && !d.online) return false;
      if (filter === 'offline' && d.online) return false;
      return true;
    });
  }, [devices, filter]);

  /* Hero 展示：已连接时展示会话设备，否则展示选中设备（默认第一台在线设备） */
  const heroDevice: Device | undefined = useMemo(() => {
    if (connected) {
      const ws = devices.find((d) => d.id === wsId);
      if (ws) return ws;
    }
    return (
      (selectedId ? devices.find((d) => d.id === selectedId) : undefined) ||
      devices.find((d) => d.online) ||
      devices[0]
    );
  }, [connected, devices, wsId, selectedId]);

  const heroLive = !!heroDevice && connected && wsId === heroDevice.id;
  const heroPing = heroDevice ? pings[heroDevice.id] : null;

  const doConnect = async (d: Device, watchOnly = false) => {
    if (!d.online) {
      toast('设备当前离线，无法连接', 'warn');
      return;
    }
    setSelected(d.id);
    if (watchOnly) setPrivacy(true);
    switchPage('workspace');
    await connectToDevice(d.name, d.id, d.verify, d.id);
  };

  const openMenu = (e: React.MouseEvent, d: Device) => {
    e.preventDefault();
    e.stopPropagation();
    setMenu({ device: d, x: e.clientX, y: e.clientY });
  };

  const copyId = (d: Device) => {
    void navigator.clipboard.writeText(d.id).then(() => toast('设备 ID 已复制', 'ok'));
  };

  const isLive = (d: Device) => connected && wsId === d.id;

  const rate =
    heroLive && kbps > 0 ? (kbps / 1000).toFixed(1) : '—';

  return (
    <div className="w-full">
      {/* 页头 */}
      <div className="mb-4 flex items-end justify-between gap-4">
        <div className="min-w-0">
          <h1 className="text-windowtitle text-label">设备</h1>
          <p className="mt-1.5 text-callout tracking-[0.005em] text-label2">
            管理所有设备，查看连接状态与访问权限。
          </p>
        </div>
        <div className="flex h-[32px] shrink-0 items-center gap-0.5 rounded-[10px] bg-fill1 p-[3px]" role="tablist" aria-label="设备筛选">
          {FILTERS.map((f) => {
            const on = filter === f.value;
            const n = f.value === 'all' ? devices.length : f.value === 'online' ? onlineCount : offlineCount;
            return (
              <button
                key={f.value}
                type="button"
                role="tab"
                aria-selected={on}
                onClick={() => setFilter(f.value)}
                className={cls(
                  'flex h-[26px] items-center gap-1.5 rounded-[8px] px-2.5 text-callout tracking-[0.01em] transition-colors duration-fast',
                  on ? 'font-semibold text-label' : 'font-medium text-label2 hover:text-label',
                )}
                style={on ? { background: 'var(--sys-seg-on)', boxShadow: 'var(--sys-seg-shadow)' } : undefined}
              >
                {f.label}
                <b className={cls('text-sub font-semibold', on ? 'text-label2' : 'text-label3')}>{n}</b>
              </button>
            );
          })}
        </div>
      </div>

      {!acct?.loggedIn && devices.length === 0 ? (
        <div className="rounded-list bg-content px-6 py-12 text-center shadow-panel">
          <p className="text-body font-medium text-label2">登录后才能同步设备列表</p>
          <p className="mx-auto mt-1.5 max-w-[46ch] text-callout leading-relaxed text-label3">
            没有账号也能直接连——让对方把「识别码 + 验证码」发给你，点右上角「发起连接」。
          </p>
          <button
            type="button"
            onClick={() => setAcctModal(true)}
            className="mt-4 inline-flex h-[34px] items-center rounded-[10px] bg-accent px-4 text-callout font-semibold text-white shadow-btn hover:brightness-110"
          >
            登录账号
          </button>
        </div>
      ) : (
        <>
          {/* 在线会话 Hero */}
          {heroDevice ? (
            <section className="flex h-[340px] gap-5 rounded-xl bg-content p-4 shadow-panel">
              <div className="w-[320px] shrink-0 lg:w-[380px] xl:w-[492px]">
                <RemotePreview
                  label={`${heroDevice.name} · ${heroLive ? '实时' : heroDevice.online ? '可连接' : '离线'}`}
                  fps={heroLive ? fps : undefined}
                />
              </div>

              <div className="flex min-w-0 flex-1 flex-col pb-0.5 pr-1 pt-1">
                <div className="flex items-center justify-between gap-2">
                  <span className="text-footnote font-semibold tracking-[0.06em] text-label3">
                    {heroLive ? '当前会话' : '选中设备'}
                  </span>
                  {heroLive ? (
                    <span className="flex h-[24px] shrink-0 items-center gap-1.5 rounded-full bg-oksoft px-2 text-footnote font-semibold text-ok">
                      <span className="h-[6px] w-[6px] rounded-full bg-ok" />
                      已连接 · {heroDevice.lanIps ? '局域网直连' : '中继'}
                    </span>
                  ) : (
                    <span
                      className={
                        heroDevice.online
                          ? 'flex h-[24px] shrink-0 items-center gap-1.5 rounded-full bg-oksoft px-2 text-footnote font-semibold text-ok'
                          : 'flex h-[24px] shrink-0 items-center gap-1.5 rounded-full bg-fill2 px-2 text-footnote font-semibold text-label2'
                      }
                    >
                      <span
                        className={`h-[6px] w-[6px] rounded-full ${heroDevice.online ? 'bg-ok' : 'bg-label3'}`}
                      />
                      {heroDevice.online ? '在线 · 可连接' : '离线'}
                    </span>
                  )}
                </div>

                <div className="mt-2.5 truncate text-large-title tracking-[-0.022em] text-label">
                  {heroDevice.name}
                </div>
                <div className="mt-1 truncate text-callout tracking-[0.005em] text-label2">
                  {heroDevice.os || '未知系统'}
                  {heroDevice.lanIps ? ` · ${heroDevice.lanIps}` : ''}
                </div>

                <div className="mt-4 flex gap-2">
                  <div className="min-w-0 flex-1 rounded-[10px] bg-fill1 px-2.5 pb-2.5 pt-2">
                    <div className="text-tiny font-medium tracking-[0.02em] text-label3">延迟</div>
                    <div className="tnum mt-1 text-headline font-semibold leading-tight tracking-[-0.01em] text-label">
                      {heroDevice.online && heroPing != null ? heroPing : '—'}
                      <span className="ml-0.5 text-tiny font-medium text-label3">ms</span>
                    </div>
                  </div>
                  <div className="min-w-0 flex-1 rounded-[10px] bg-fill1 px-2.5 pb-2.5 pt-2">
                    <div className="text-tiny font-medium tracking-[0.02em] text-label3">帧率</div>
                    <div className="tnum mt-1 text-headline font-semibold leading-tight tracking-[-0.01em] text-label">
                      {heroLive && fps > 0 ? fps : '—'}
                      <span className="ml-0.5 text-tiny font-medium text-label3">fps</span>
                    </div>
                  </div>
                  <div className="min-w-0 flex-1 rounded-[10px] bg-fill1 px-2.5 pb-2.5 pt-2">
                    <div className="text-tiny font-medium tracking-[0.02em] text-label3">码率</div>
                    <div className="tnum mt-1 text-headline font-semibold leading-tight tracking-[-0.01em] text-label">
                      {rate}
                      <span className="ml-0.5 text-tiny font-medium text-label3">Mbps</span>
                    </div>
                  </div>
                </div>

                <div className="mt-auto flex flex-wrap items-center gap-2">
                  <button
                    type="button"
                    disabled={!heroDevice.online}
                    onClick={() => (heroLive ? switchPage('workspace') : void doConnect(heroDevice))}
                    className="flex h-[36px] shrink-0 items-center gap-1.5 rounded-[10px] bg-accent px-3.5 text-body font-semibold tracking-[0.005em] text-white shadow-btn transition-[filter] duration-fast hover:brightness-110 active:brightness-95 disabled:pointer-events-none disabled:opacity-40"
                  >
                    <Monitor size={15} />
                  {heroLive ? '进入桌面' : '控制桌面'}
                  </button>
                  <button
                    type="button"
                    disabled={!heroDevice.online}
                    onClick={() => void doConnect(heroDevice, true)}
                    className="flex h-[36px] shrink-0 items-center gap-1.5 rounded-[10px] bg-fill1 px-3 text-body font-semibold tracking-[0.005em] text-label transition-colors duration-fast hover:bg-fill2 disabled:pointer-events-none disabled:opacity-40"
                  >
                    <Eye size={15} className="text-label2" />
                    仅观看
                  </button>
                  <button
                    type="button"
                    aria-label="更多操作"
                    onClick={(e) => openMenu(e, heroDevice)}
                    className="grid h-[36px] w-[36px] shrink-0 place-items-center rounded-[10px] bg-fill1 text-label2 transition-colors duration-fast hover:bg-fill2 hover:text-label"
                  >
                    <MoreHorizontal size={17} />
                  </button>
                  <span className="tnum ml-auto hidden text-footnote tracking-[0.01em] text-label3 lg:inline">
                    {heroLive ? (privacy ? '仅观看中' : '已连接') : heroDevice.online ? `延时 ${heroPing != null ? heroPing + ' ms' : '—'}` : '等待上线'}
                  </span>
                </div>
              </div>
            </section>
          ) : null}

          {/* 设备列表 */}
          <div className="mx-0.5 mb-2.5 mt-5 flex items-baseline gap-2">
            <h2 className="text-section tracking-[-0.01em] text-label">我的设备</h2>
            <span className="text-sub text-label3">
              {onlineCount} 台在线 · {offlineCount} 台离线
            </span>
            <button
              type="button"
              onClick={() => void refreshDevices()}
              className="ml-auto flex items-center gap-1 text-callout font-medium text-accentText transition-opacity hover:opacity-80"
            >
              <RefreshCw size={13} /> 刷新
            </button>
          </div>

          <div className="overflow-hidden rounded-list bg-content py-1 shadow-panel">
            {list.length === 0 ? (
              <div className="px-6 py-10 text-center">
                <p className="text-body font-medium text-label2">没有匹配的设备</p>
                <p className="mt-1.5 text-callout text-label3">
                  {devices.length ? '换个筛选条件试试' : '先到目标设备上打开 VANTA 并登录同一账号'}
                </p>
              </div>
            ) : (
              list.map((d, i) => {
                const sel = heroDevice?.id === d.id;
                const prev = i > 0 ? list[i - 1] : null;
                return (
                  <div key={d.id} className="relative">
                    {prev && heroDevice?.id !== prev.id ? (
                      <div className="absolute left-[62px] right-3.5 top-0 h-[0.5px] bg-hairline" aria-hidden="true" />
                    ) : null}
                    <button
                      type="button"
                      data-testid={`device-row-${d.id}`}
                      onClick={() => setSelected(d.id)}
                      onDoubleClick={() => void doConnect(d)}
                      onContextMenu={(e) => openMenu(e, d)}
                      className={cls(
                        'flex h-[58px] w-full items-center gap-3 px-3.5 text-left transition-colors duration-fast',
                        sel ? 'bg-accentSoft' : 'hover:bg-fill1',
                      )}
                    >
                      <span
                        className={cls(
                          'grid h-[36px] w-[36px] shrink-0 place-items-center rounded-[10px]',
                          tileTone(d),
                        )}
                      >
                        <OsIcon os={d.os} />
                      </span>
                      <span className="min-w-0 flex-1">
                        <span className="block truncate text-row tracking-[-0.005em] text-label">{d.name}</span>
                        <span className="mt-0.5 block truncate text-sub tracking-[0.005em] text-label2">
                          {d.os || '未知系统'}
                          {d.lanIps ? ` · ${d.lanIps}` : ''}
                        </span>
                      </span>
                      <span className="flex shrink-0 items-center gap-2.5">
                        {isLive(d) ? (
                          <span className="flex h-[22px] items-center gap-1 rounded-full bg-oksoft px-2 text-footnote font-semibold text-ok">
                            <span className="h-[5px] w-[5px] rounded-full bg-ok" />
                            控制中
                          </span>
                        ) : (
                          <span
                            className={cls(
                              'flex w-[52px] items-center gap-1.5 text-sub font-medium',
                              d.online ? 'text-label2' : 'text-label3',
                            )}
                          >
                            <span
                              className={`h-[6px] w-[6px] rounded-full ${d.online ? 'bg-ok' : 'bg-label3'}`}
                            />
                            {d.online ? '在线' : '离线'}
                          </span>
                        )}
                        <span className="tnum w-[42px] text-right text-sub text-label2">
                          {d.online && pings[d.id] != null ? `${pings[d.id]} ms` : '—'}
                        </span>
                        <ChevronRight size={13} className="text-label3" />
                      </span>
                    </button>
                  </div>
                );
              })
            )}
          </div>
        </>
      )}

      {/* 右键 / 更多菜单 */}
      {menu ? (
        <>
          <div className="fixed inset-0 z-40" onClick={() => setMenu(null)} onContextMenu={(e) => { e.preventDefault(); setMenu(null); }} />
          <div
            className="fixed z-50 min-w-[180px] overflow-hidden rounded-pop bg-matPopover p-1 shadow-pop backdrop-blur-mat"
            style={{
              left: Math.min(menu.x, window.innerWidth - 200),
              top: Math.min(menu.y, window.innerHeight - 220),
            }}
          >
            <MenuItem
              icon={<Monitor size={14} />}
              label="远程控制"
              disabled={!menu.device.online}
              onClick={() => {
                const d = menu.device;
                setMenu(null);
                void doConnect(d);
              }}
            />
            <MenuItem
              icon={<Eye size={14} />}
              label="仅观看"
              disabled={!menu.device.online}
              onClick={() => {
                const d = menu.device;
                setMenu(null);
                void doConnect(d, true);
              }}
            />
            <MenuItem
              icon={<Copy size={14} />}
              label="复制识别码"
              onClick={() => {
                copyId(menu.device);
                setMenu(null);
              }}
            />
            <MenuItem
              icon={<Pencil size={14} />}
              label="重命名"
              onClick={() => {
                setRenaming(menu.device);
                setNewName(menu.device.name);
                setMenu(null);
              }}
            />
            <MenuItem
              icon={<Trash2 size={14} />}
              label="删除设备"
              danger
              onClick={() => {
                setConfirmDel(menu.device);
                setMenu(null);
              }}
            />
          </div>
        </>
      ) : null}

      {/* 重命名弹窗 */}
      <Modal
        open={!!renaming}
        onClose={() => setRenaming(null)}
        title="重命名设备"
        subtitle={renaming ? `识别码 ${renaming.id}` : undefined}
        width={380}
      >
        <TextInput
          value={newName}
          onChange={(e) => setNewName(e.target.value)}
          autoFocus
          maxLength={32}
          onKeyDown={(e) => {
            if (e.key === 'Enter' && renaming && newName.trim()) {
              void renameDevice(renaming.id, newName.trim());
              setRenaming(null);
            }
          }}
        />
        <div className="mt-4 flex justify-end gap-2">
          <button
            type="button"
            onClick={() => setRenaming(null)}
            className="h-[32px] rounded-[10px] px-3 text-callout text-label2 hover:bg-fill1"
          >
            取消
          </button>
          <button
            type="button"
            onClick={() => {
              if (renaming && newName.trim()) void renameDevice(renaming.id, newName.trim());
              setRenaming(null);
            }}
            className="h-[32px] rounded-[10px] bg-accent px-3 text-callout font-semibold text-white shadow-btn hover:brightness-110"
          >
            保存
          </button>
        </div>
      </Modal>

      {/* 删除确认 */}
      <Modal
        open={!!confirmDel}
        onClose={() => setConfirmDel(null)}
        title="删除设备"
        subtitle={confirmDel ? `「${confirmDel.name}」将从账号中移除，本机仍可直连。` : undefined}
        width={380}
      >
        <div className="flex justify-end gap-2">
          <button
            type="button"
            onClick={() => setConfirmDel(null)}
            className="h-[32px] rounded-[10px] px-3 text-callout text-label2 hover:bg-fill1"
          >
            取消
          </button>
          <button
            type="button"
            onClick={() => {
              if (confirmDel) void deleteDevice(confirmDel.id);
              setConfirmDel(null);
            }}
            className="h-[32px] rounded-[10px] bg-danger px-3 text-callout font-semibold text-white hover:brightness-110"
          >
            删除
          </button>
        </div>
      </Modal>
    </div>
  );
}

function MenuItem({
  icon,
  label,
  onClick,
  disabled,
  danger,
}: {
  icon: React.ReactNode;
  label: string;
  onClick: () => void;
  disabled?: boolean;
  danger?: boolean;
}) {
  return (
    <button
      type="button"
      disabled={disabled}
      onClick={onClick}
      className={cls(
        'flex h-[32px] w-full items-center gap-2 rounded-sm px-2.5 text-left text-callout transition-colors duration-fast hover:bg-fill2 disabled:pointer-events-none disabled:opacity-40',
        danger ? 'text-danger' : 'text-label',
      )}
    >
      <span className={danger ? 'text-danger' : 'text-label2'}>{icon}</span>
      {label}
    </button>
  );
}
