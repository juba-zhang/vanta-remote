/* 设备：账号下全部终端，筛选 / 连接 / 改名 / 删除 */
import { useMemo, useState } from 'react';
import {
  ArrowUpRight,
  Laptop,
  Monitor,
  Pencil,
  RefreshCw,
  Search,
  Smartphone,
  Trash2,
  Wifi,
  WifiOff,
} from 'lucide-react';
import { useStore } from '../lib/store';
import { cls } from '../lib/utils';
import type { Device, FilterKey } from '../lib/types';
import { Button, Card, Dot, Empty, Modal, Segmented } from '../components/ui';

const FILTERS: { value: FilterKey; label: string }[] = [
  { value: 'all', label: '全部' },
  { value: 'online', label: '在线' },
  { value: 'macos', label: 'macOS' },
  { value: 'linux', label: 'Linux' },
];

function osIcon(os: string) {
  const s = (os || '').toLowerCase();
  if (s.includes('mac') || s.includes('darwin') || s.includes('ios')) return <Laptop size={16} />;
  if (s.includes('linux') || s.includes('android')) return <Monitor size={16} />;
  return <Smartphone size={16} />;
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
  const setConnectModal = useStore((s) => s.setConnectModal);

  const [q, setQ] = useState('');
  const [renaming, setRenaming] = useState<Device | null>(null);
  const [newName, setNewName] = useState('');
  const [confirmDel, setConfirmDel] = useState<Device | null>(null);

  const list = useMemo(() => {
    const s = q.trim().toLowerCase();
    return devices.filter((d) => {
      if (filter === 'online' && !d.online) return false;
      if (filter === 'macos' && !/mac|darwin|ios/i.test(d.os)) return false;
      if (filter === 'linux' && !/linux|android/i.test(d.os)) return false;
      if (s && !(d.name.toLowerCase().includes(s) || d.id.toLowerCase().includes(s))) return false;
      return true;
    });
  }, [devices, filter, q]);

  const doConnect = async (d: Device) => {
    setConnectModal(false);
    switchPage('workspace');
    await connectToDevice(d.name, d.id, d.verify, d.id);
  };

  return (
    <div className="space-y-4">
      <Card className="p-4">
        <div className="flex flex-wrap items-center gap-2.5">
          <Segmented value={filter} options={FILTERS} onChange={setFilter} />
          <div className="relative ml-1 w-[220px]">
            <Search size={14} className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-ink3" />
            <input
              value={q}
              onChange={(e) => setQ(e.target.value)}
              placeholder="搜索设备名 / 识别码"
              className="h-[34px] w-full rounded-lg border border-line bg-raised pl-8 pr-3 text-[12.5px] text-ink placeholder:text-ink3 focus:border-brand/50 focus:outline-none"
            />
          </div>
          <div className="ml-auto flex items-center gap-2">
            <span className="text-[11.5px] text-ink3">
              共 {devices.length} 台 · 在线 {devices.filter((d) => d.online).length}
            </span>
            <Button size="sm" variant="glass" onClick={() => void refreshDevices()}>
              <RefreshCw size={13} /> 刷新
            </Button>
          </div>
        </div>
      </Card>

      <Card padded={false} className="overflow-hidden">
        <div className="grid grid-cols-[minmax(0,2.2fr)_110px_minmax(0,1.4fr)_90px_100px_170px] items-center gap-3 border-b border-line bg-raised/40 px-5 py-2.5 text-[11px] font-medium text-ink3">
          <span>设备</span>
          <span>系统</span>
          <span>局域网地址</span>
          <span>延时</span>
          <span>状态</span>
          <span className="text-right">操作</span>
        </div>

        {!acct?.loggedIn ? (
          <Empty
            icon={<WifiOff size={26} />}
            title="登录后才能同步设备列表"
            hint="没有账号也能直接连——让被控端把「识别码 + 验证码」发给你，点右上角「发起连接」。"
          />
        ) : list.length === 0 ? (
          <Empty
            icon={<Wifi size={26} />}
            title="没有匹配的设备"
            hint={devices.length ? '换个筛选条件或关键词试试' : '先到目标设备上打开 VANTA 并登录同一账号'}
          />
        ) : (
          list.map((d) => (
            <div
              key={d.id}
              className="grid grid-cols-[minmax(0,2.2fr)_110px_minmax(0,1.4fr)_90px_100px_170px] items-center gap-3 border-b border-line/60 px-5 py-3 last:border-0 hover:bg-raised/40"
            >
              <div className="flex min-w-0 items-center gap-3">
                <span className="grid h-9 w-9 shrink-0 place-items-center rounded-lg bg-raised text-ink2">
                  {osIcon(d.os)}
                </span>
                <div className="min-w-0">
                  <div className="flex items-center gap-2">
                    <span className="truncate text-[13px] font-medium text-ink">{d.name}</span>
                    {d.online ? null : <span className="text-[10.5px] text-ink3">（离线）</span>}
                  </div>
                  <div className="truncate font-mono text-[10.5px] text-ink3">{d.id}</div>
                </div>
              </div>
              <span className="truncate text-[12px] text-ink2">{d.os || '未知'}</span>
              <span className="truncate font-mono text-[11.5px] text-ink3">{d.lanIps || '——'}</span>
              <span className="tnum text-[12px] text-ink2">{pings[d.id] != null ? `${pings[d.id]} ms` : '——'}</span>
              <span className={cls('flex items-center gap-1.5 text-[12px]', d.online ? 'text-ok' : 'text-ink3')}>
                <Dot tone={d.online ? 'ok' : 'idle'} />
                {d.online ? '在线' : '离线'}
              </span>
              <div className="flex items-center justify-end gap-1">
                <Button size="sm" variant="primary" disabled={!d.online} onClick={() => void doConnect(d)}>
                  连接 <ArrowUpRight size={13} />
                </Button>
                <Button
                  size="icon"
                  variant="ghost"
                  title="重命名"
                  onClick={() => {
                    setRenaming(d);
                    setNewName(d.name);
                  }}
                >
                  <Pencil size={14} />
                </Button>
                <Button size="icon" variant="ghost" title="删除" onClick={() => setConfirmDel(d)}>
                  <Trash2 size={14} />
                </Button>
              </div>
            </div>
          ))
        )}
      </Card>

      <div className="flex items-center justify-between px-1 text-[11.5px] text-ink3">
        <span>提示：连接时优先走局域网直连（约 1ms 内建连），失败自动切换中继。</span>
        {!acct?.loggedIn ? (
          <button className="text-brand hover:underline" onClick={() => setAcctModal(true)}>
            去登录
          </button>
        ) : null}
      </div>

      <Modal
        open={!!renaming}
        onClose={() => setRenaming(null)}
        title="重命名设备"
        subtitle={renaming ? `识别码 ${renaming.id}` : undefined}
        width={380}
      >
        <input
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
          className="h-[38px] w-full rounded-xl border border-line bg-raised px-3 text-[13px] text-ink focus:border-brand/60 focus:outline-none"
        />
        <div className="mt-4 flex justify-end gap-2">
          <Button variant="ghost" onClick={() => setRenaming(null)}>
            取消
          </Button>
          <Button
            variant="primary"
            onClick={() => {
              if (renaming && newName.trim()) void renameDevice(renaming.id, newName.trim());
              setRenaming(null);
            }}
          >
            保存
          </Button>
        </div>
      </Modal>

      <Modal
        open={!!confirmDel}
        onClose={() => setConfirmDel(null)}
        title="删除设备"
        subtitle={confirmDel ? `「${confirmDel.name}」将从账号中移除，本机仍可直连。` : undefined}
        width={380}
      >
        <div className="flex justify-end gap-2">
          <Button variant="ghost" onClick={() => setConfirmDel(null)}>
            取消
          </Button>
          <Button
            variant="danger"
            onClick={() => {
              if (confirmDel) void deleteDevice(confirmDel.id);
              setConfirmDel(null);
            }}
          >
            删除
          </Button>
        </div>
      </Modal>
    </div>
  );
}
