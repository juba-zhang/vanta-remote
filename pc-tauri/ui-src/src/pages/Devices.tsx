/* 设备：账号下全部终端，筛选 / 连接 / 改名 / 删除
 * v0.14（Apple 语义重构）：去掉「后台式表格 + 表头行」，改成分组列表——
 * 一块内容面 + 行间发丝线，行高 52；系统/局域网地址/延时并进行副标题；
 * 在线状态用 Dot + Badge；trailing 只留 2 个操作（连接 / 删除），
 * 改名收进标题后的 28×28 铅笔按钮（icon 按钮命中区达标，且不在行按钮里套按钮）。 */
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
import type { Device, FilterKey } from '../lib/types';
import {
  Badge,
  Button,
  Dot,
  Empty,
  ListGroup,
  ListRow,
  Modal,
  PageHeader,
  SectionTitle,
  Segmented,
  TextInput,
} from '../components/ui';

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

  const onlineCount = devices.filter((d) => d.online).length;

  const doConnect = async (d: Device) => {
    setConnectModal(false);
    switchPage('workspace');
    await connectToDevice(d.name, d.id, d.verify, d.id);
  };

  return (
    <div className="space-y-6">
      <PageHeader
        title="设备"
        subtitle={
          acct?.loggedIn
            ? '同一账号下的全部终端。点「连接」立即建立会话；在线设备局域网直连，其余自动走中继。'
            : '本地模式下列表为空，但你仍然可以直接连——让对方把识别码与验证码发给你。'
        }
        actions={
          <>
            <Button variant="glass" onClick={() => void refreshDevices()}>
              <RefreshCw size={14} /> 刷新
            </Button>
            <Button variant="primary" onClick={() => setConnectModal(true)}>
              <Monitor size={15} /> 发起连接
            </Button>
          </>
        }
      />

      {/* 筛选与搜索：一条工具行，不再套一张卡片 */}
      <div className="flex flex-wrap items-center gap-3">
        <Segmented value={filter} options={FILTERS} onChange={setFilter} />
        <div className="relative w-[220px] min-w-0">
          <Search
            size={14}
            className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-label3"
          />
          <TextInput
            value={q}
            onChange={(e) => setQ(e.target.value)}
            placeholder="搜索设备名 / 识别码"
            className="pl-8"
          />
        </div>
      </div>

      <div className="space-y-3">
        <SectionTitle
          title="设备列表"
          hint={
            acct?.loggedIn
              ? '行内显示系统、局域网地址与延时；离线设备走中继或等待其上线。'
              : undefined
          }
          right={
            <span className="tnum text-footnote text-label3">
              共 {devices.length} 台 · 在线 {onlineCount}
            </span>
          }
        />

        <ListGroup>
          {!acct?.loggedIn ? (
            <Empty
              icon={<WifiOff size={22} />}
              title="登录后才能同步设备列表"
              hint="没有账号也能直接连——让被控端把「识别码 + 验证码」发给你，点右上角「发起连接」。"
            />
          ) : list.length === 0 ? (
            <Empty
              icon={<Wifi size={22} />}
              title="没有匹配的设备"
              hint={devices.length ? '换个筛选条件或关键词试试' : '先到目标设备上打开 VANTA 并登录同一账号'}
            />
          ) : (
            list.map((d) => (
              <ListRow
                key={d.id}
                icon={osIcon(d.os)}
                iconTone={d.online ? 'accent' : 'neutral'}
                title={d.name}
                subtitle={`${d.os || '未知'} · ${d.lanIps || '——'} · 延时 ${
                  pings[d.id] != null ? `${pings[d.id]} ms` : '——'
                }`}
                trailing={
                  <>
                    <Badge tone={d.online ? 'ok' : 'neutral'}>
                      <span className="flex items-center gap-1">
                        <Dot tone={d.online ? 'ok' : 'idle'} />
                        {d.online ? '在线' : '离线'}
                      </span>
                    </Badge>
                    <Button
                      size="icon"
                      variant="ghost"
                      title="重命名"
                      aria-label="重命名设备"
                      onClick={() => {
                        setRenaming(d);
                        setNewName(d.name);
                      }}
                    >
                      <Pencil size={13} />
                    </Button>
                    <Button
                      size="sm"
                      variant="glass"
                      disabled={!d.online}
                      onClick={() => void doConnect(d)}
                    >
                      连接 <ArrowUpRight size={13} />
                    </Button>
                    <Button
                      size="icon"
                      variant="ghost"
                      title="删除"
                      aria-label="删除设备"
                      onClick={() => setConfirmDel(d)}
                    >
                      <Trash2 size={14} />
                    </Button>
                  </>
                }
              />
            ))
          )}
        </ListGroup>
      </div>

      <div className="flex flex-wrap items-center justify-between gap-3 px-1 text-footnote text-label3">
        <span>提示：连接时优先走局域网直连（约 1ms 内建连），失败自动切换中继。</span>
        {!acct?.loggedIn ? (
          <button
            type="button"
            className="no-drag shrink-0 text-accentText hover:underline"
            onClick={() => setAcctModal(true)}
          >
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
