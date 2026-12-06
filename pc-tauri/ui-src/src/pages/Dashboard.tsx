/* 总览：本机身份卡 + 快捷动作 + 实时状态 + 最近设备 + 活动日志 */
import { useEffect } from 'react';
import {
  Activity,
  ArrowRight,
  ArrowUpRight,
  Clock3,
  Copy,
  Download,
  Gauge,
  Monitor,
  Power,
  QrCode,
  RefreshCw,
  Share2,
  Smartphone,
  Sparkles,
  Wifi,
} from 'lucide-react';
import { useStore } from '../lib/store';
import { cls, hhmmss } from '../lib/utils';
import { Button, Card, Dot, Kbd, SectionTitle, Switch } from '../components/ui';

export function Dashboard() {
  const acct = useStore((s) => s.acct);
  const host = useStore((s) => s.host);
  const devices = useStore((s) => s.devices);
  const pings = useStore((s) => s.pings);
  const logs = useStore((s) => s.logs);
  const connected = useStore((s) => s.connected);
  const fps = useStore((s) => s.fps);
  const toggleHostService = useStore((s) => s.toggleHostService);
  const regenerateCode = useStore((s) => s.regenerateCode);
  const refreshHostStatus = useStore((s) => s.refreshHostStatus);
  const refreshDevices = useStore((s) => s.refreshDevices);
  const setConnectModal = useStore((s) => s.setConnectModal);
  const switchPage = useStore((s) => s.switchPage);
  const toast = useStore((s) => s.toast);
  const setPalette = useStore((s) => s.setPalette);

  useEffect(() => {
    void refreshHostStatus();
  }, [refreshHostStatus]);

  const myId = acct?.deviceId || host?.deviceId || '';
  const pin = host?.pin || '——';
  const onlineDevices = devices.filter((d) => d.online);

  const copy = async (text: string, what: string) => {
    if (!text) return toast('暂无可复制内容', 'warn');
    try {
      await navigator.clipboard.writeText(text);
      toast(what + '已复制', 'ok');
    } catch {
      toast('复制失败', 'error');
    }
  };

  const invite = async () => {
    const text = `VANTA 远程协助邀请\n设备识别码：${myId || '（未登录）'}\n验证码：${host?.running ? pin : '（请先开启被控服务）'}`;
    try {
      await navigator.clipboard.writeText(text);
      toast('邀请信息已复制，发给对方即可', 'ok');
    } catch {
      toast('复制失败', 'error');
    }
  };

  return (
    <div className="space-y-4">
      {/* 顶部：本机身份 + 快捷动作 */}
      <div className="grid grid-cols-12 gap-4">
        <Card className="relative col-span-8 overflow-hidden p-0">
          <div className="pointer-events-none absolute -right-16 -top-24 h-[260px] w-[260px] rounded-full bg-brand/20 blur-[70px]" />
          <div className="relative p-6">
            <div className="flex items-center gap-2 text-[11.5px] font-medium tracking-[0.18em] text-ink3">
              <Sparkles size={12} className="text-brand" />
              THIS DEVICE
            </div>
            <div className="mt-3 flex flex-wrap items-end gap-x-6 gap-y-3">
              <div>
                <div className="text-[26px] font-semibold leading-tight text-ink">
                  {host?.device || '本机'} <span className="text-[15px] font-normal text-ink3">· 控制端</span>
                </div>
                <div className="mt-1 flex items-center gap-2 text-[12px] text-ink3">
                  <span className="font-mono">{myId || '未登录，本地模式下无识别码'}</span>
                  {myId ? (
                    <button onClick={() => void copy(myId, '识别码')} className="text-ink3 hover:text-ink">
                      <Copy size={12} />
                    </button>
                  ) : null}
                </div>
              </div>
              <div className="ml-auto flex items-center gap-2">
                <Button variant="primary" size="lg" onClick={() => setConnectModal(true)}>
                  <Monitor size={16} /> 发起连接
                </Button>
                <Button variant="glass" size="lg" onClick={() => void invite()}>
                  <Share2 size={15} /> 复制邀请
                </Button>
              </div>
            </div>

            <div className="mt-5 grid grid-cols-3 gap-2.5">
              <div className="rounded-xl border border-line bg-raised/70 px-3.5 py-3">
                <div className="flex items-center gap-1.5 text-[11px] text-ink3">
                  <QrCode size={12} /> 连接验证码
                </div>
                <div className="mt-1 flex items-baseline gap-2">
                  <span className="tnum font-mono text-[22px] font-semibold tracking-[0.22em] text-ink">
                    {host?.running ? pin : '······'}
                  </span>
                  <button
                    onClick={() => void regenerateCode()}
                    className="text-ink3 transition-colors hover:text-ink"
                    title="刷新验证码"
                  >
                    <RefreshCw size={12} />
                  </button>
                </div>
              </div>
              <div className="rounded-xl border border-line bg-raised/70 px-3.5 py-3">
                <div className="flex items-center gap-1.5 text-[11px] text-ink3">
                  <Power size={12} /> 被控服务
                </div>
                <div className="mt-1.5 flex items-center justify-between">
                  <span className={cls('text-[13px] font-medium', host?.running ? 'text-ok' : 'text-ink3')}>
                    {host?.running ? '运行中' : '已停止'}
                  </span>
                  <Switch checked={!!host?.running} onChange={() => void toggleHostService()} testId="dash-host-switch" />
                </div>
              </div>
              <div className="rounded-xl border border-line bg-raised/70 px-3.5 py-3">
                <div className="flex items-center gap-1.5 text-[11px] text-ink3">
                  <Activity size={12} /> 实时会话
                </div>
                <div className="mt-1.5 flex items-baseline gap-1.5">
                  <span className="tnum text-[19px] font-semibold text-ink">
                    {connected ? (fps || '—') : '空闲'}
                  </span>
                  <span className="text-[11px] text-ink3">{connected ? 'fps' : '没有进行中的会话'}</span>
                </div>
              </div>
            </div>
          </div>
        </Card>

        {/* 账号卡 */}
        <Card className="col-span-4 flex flex-col">
          <SectionTitle
            title="账号与配额"
            hint={acct?.loggedIn ? '跨设备同步正常' : '登录后可跨设备管理'}
            right={
              <span className={cls('flex items-center gap-1.5 text-[11.5px]', acct?.loggedIn ? 'text-ok' : 'text-ink3')}>
                <Dot tone={acct?.loggedIn ? 'ok' : 'idle'} pulse={!!acct?.loggedIn} />
                {acct?.loggedIn ? '在线' : '离线'}
              </span>
            }
          />
          <div className="mt-4 flex items-center gap-3">
            <span className="grid h-11 w-11 place-items-center rounded-xl bg-raised text-[17px] font-semibold text-ink2">
              {(acct?.username || '?').slice(0, 1).toUpperCase()}
            </span>
            <div className="min-w-0">
              <div className="truncate text-[14px] font-semibold text-ink">
                {acct?.loggedIn ? acct.username : '未登录'}
              </div>
              <div className="truncate font-mono text-[11px] text-ink3">{acct?.uid || 'UID ——'}</div>
            </div>
          </div>
          <div className="mt-4 grid grid-cols-2 gap-2">
            <Metric label="在线设备" value={`${onlineDevices.length}`} unit={`/ ${devices.length}`} />
            <Metric label="剩余时长" value={hhmmss(acct?.remainSecs)} unit="" />
          </div>
          <div className="mt-auto pt-4">
            {acct?.loggedIn ? (
              <div className="flex gap-2">
                <Button variant="glass" className="flex-1 justify-center" onClick={() => switchPage('devices')}>
                  设备管理
                </Button>
                <Button variant="ghost" className="flex-1 justify-center" onClick={() => void refreshDevices()}>
                  <RefreshCw size={13} /> 同步
                </Button>
              </div>
            ) : (
              <Button
                variant="primary"
                className="w-full justify-center"
                onClick={() => useStore.getState().setAcctModal(true)}
              >
                登录账号
              </Button>
            )}
          </div>
        </Card>
      </div>

      {/* 中间：在线设备 + 快捷动作 */}
      <div className="grid grid-cols-12 gap-4">
        <Card className="col-span-8">
          <SectionTitle
            title="在线设备"
            hint="点击直接发起连接；局域网优先，失败自动走中继"
            right={
              <Button size="sm" variant="ghost" onClick={() => switchPage('devices')}>
                全部设备 <ArrowRight size={13} />
              </Button>
            }
          />
          <div className="mt-3 grid grid-cols-2 gap-2">
            {onlineDevices.length === 0 ? (
              <div className="col-span-2 rounded-xl border border-dashed border-line py-8 text-center">
                <p className="text-[12.5px] text-ink2">暂无在线设备</p>
                <p className="mt-1 text-[11.5px] text-ink3">让目标设备打开 VANTA 并登录同一账号</p>
              </div>
            ) : (
              onlineDevices.slice(0, 4).map((d) => (
                <button
                  key={d.id}
                  onClick={() => {
                    switchPage('workspace');
                    void useStore.getState().connectToDevice(d.name, d.id, d.verify, d.id);
                  }}
                  className="group flex items-center gap-3 rounded-xl border border-line bg-raised px-3 py-2.5 text-left transition-all hover:border-brand/40 hover:bg-hover"
                >
                  <span className="grid h-9 w-9 place-items-center rounded-lg bg-surface text-ink2 group-hover:text-brand">
                    {/mac/i.test(d.os) ? <Monitor size={15} /> : <Smartphone size={15} />}
                  </span>
                  <span className="min-w-0 flex-1">
                    <span className="block truncate text-[12.5px] font-medium text-ink">{d.name}</span>
                    <span className="mt-0.5 block truncate text-[10.5px] text-ink3">
                      {pings[d.id] != null ? `延时 ${pings[d.id]} ms` : d.lanIps || d.os || '在线'}
                    </span>
                  </span>
                  <ArrowUpRight size={14} className="text-ink3 group-hover:text-brand" />
                </button>
              ))
            )}
          </div>
        </Card>

        <Card className="col-span-4">
          <SectionTitle title="快捷操作" hint="按 ⌘K 打开命令面板" />
          <div className="mt-3 space-y-1.5">
            <Quick icon={<Monitor size={15} />} label="发起远程连接" hint="局域网优先" onClick={() => setConnectModal(true)} />
            <Quick icon={<Share2 size={15} />} label="远程协助好友" hint="邀请码" onClick={() => switchPage('assist')} />
            <Quick icon={<Download size={15} />} label="传输文件" hint="点对点" onClick={() => switchPage('files')} />
            <Quick icon={<Gauge size={15} />} label="调整体验设置" hint="画质/热键" onClick={() => switchPage('settings')} />
            <Quick icon={<Sparkles size={15} />} label="命令面板" hint={<Kbd>⌘K</Kbd>} onClick={() => setPalette(true)} />
          </div>
        </Card>
      </div>

      {/* 底部：活动日志 */}
      <Card>
        <SectionTitle
          title="活动日志"
          hint="最近 60 条 · 连接、传输、被控事件"
          right={
            <span className="flex items-center gap-1.5 text-[11px] text-ink3">
              <Clock3 size={12} /> 实时
            </span>
          }
        />
        <div className="mt-3 grid gap-1">
          {logs.length === 0 ? (
            <div className="rounded-xl border border-dashed border-line py-6 text-center text-[12px] text-ink3">
              还没有活动记录
            </div>
          ) : (
            logs.slice(0, 6).map((l) => (
              <div key={l.id} className="flex items-center gap-3 rounded-lg px-2 py-1.5 hover:bg-raised/60">
                <span className="font-mono text-[10.5px] text-ink3">{l.at}</span>
                <span className="h-[5px] w-[5px] rounded-full bg-brand/70" />
                <span className="truncate text-[12px] text-ink2">{l.text}</span>
              </div>
            ))
          )}
        </div>
        {!connected && !acct?.loggedIn ? (
          <div className="mt-3 flex items-center gap-2 rounded-xl border border-line bg-raised/60 px-3 py-2 text-[11.5px] text-ink3">
            <Wifi size={13} />
            本地模式下仍可作为控制端直连——只要对方告诉过你识别码与验证码。
          </div>
        ) : null}
      </Card>
    </div>
  );
}

function Metric({ label, value, unit }: { label: string; value: string; unit: string }) {
  return (
    <div className="rounded-xl bg-raised px-3 py-2.5">
      <div className="text-[10.5px] text-ink3">{label}</div>
      <div className="mt-0.5 flex items-baseline gap-1">
        <span className="tnum text-[17px] font-semibold text-ink">{value}</span>
        {unit ? <span className="text-[10.5px] text-ink3">{unit}</span> : null}
      </div>
    </div>
  );
}

function Quick({
  icon,
  label,
  hint,
  onClick,
}: {
  icon: React.ReactNode;
  label: string;
  hint: React.ReactNode;
  onClick: () => void;
}) {
  return (
    <button
      onClick={onClick}
      className="group flex h-[40px] w-full items-center gap-3 rounded-lg px-2.5 text-left transition-colors hover:bg-raised"
    >
      <span className="text-ink3 group-hover:text-brand">{icon}</span>
      <span className="flex-1 text-[12.5px] text-ink2 group-hover:text-ink">{label}</span>
      <span className="text-[10.5px] text-ink3">{hint}</span>
    </button>
  );
}
