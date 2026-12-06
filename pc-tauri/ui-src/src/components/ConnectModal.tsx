/* 发起连接弹窗：从在线设备挑选，或输入识别码来一次协助 */
import { useEffect, useMemo, useState } from 'react';
import { ArrowRight, Hash, Monitor, RefreshCw, Smartphone } from 'lucide-react';
import { useStore } from '../lib/store';
import { cls } from '../lib/utils';
import { Button, FieldLabel, Modal } from './ui';
import { Dot } from './ui';

export function ConnectModal() {
  const open = useStore((s) => s.connectModalOpen);
  const target = useStore((s) => s.connectTarget);
  const setModal = useStore((s) => s.setConnectModal);
  const devices = useStore((s) => s.devices);
  const pings = useStore((s) => s.pings);
  const acct = useStore((s) => s.acct);
  const refreshDevices = useStore((s) => s.refreshDevices);
  const connectToDevice = useStore((s) => s.connectToDevice);
  const switchPage = useStore((s) => s.switchPage);
  const toast = useStore((s) => s.toast);
  const [tab, setTab] = useState<'devices' | 'hand'>('devices');
  const [code, setCode] = useState('');
  const [busyId, setBusyId] = useState<string | null>(null);

  useEffect(() => {
    if (!open) return;
    setTab(target ? 'hand' : 'devices');
    setCode('');
    void refreshDevices();
  }, [open, target, refreshDevices]);

  const online = useMemo(() => devices.filter((d) => d.online), [devices]);

  const go = async (id: string, name: string, verify: string) => {
    if (!acct?.loggedIn) {
      setModal(false);
      useStore.getState().setAcctModal(true);
      return;
    }
    setBusyId(id);
    setModal(false);
    switchPage('workspace');
    try {
      await connectToDevice(name, id, verify, id);
    } finally {
      setBusyId(null);
    }
  };

  const submitCode = () => {
    const id = (target?.deviceId || '').trim();
    const pin = code.replace(/\D/g, '').slice(0, 6);
    if (!id) {
      toast('请先选择要连接的设备', 'warn');
      return;
    }
    if (pin.length !== 6) {
      toast('请输入对方屏幕上的 6 位验证码', 'warn');
      return;
    }
    void go(id, target?.name || id, pin);
  };

  return (
    <Modal
      open={open}
      onClose={() => setModal(false)}
      title={target ? `连接「${target.name}」` : '发起远程连接'}
      subtitle="对方需要开机并打开 VANTA，被控屏幕会显示 6 位验证码。"
      width={480}
      testId="connect-modal"
    >
      <div className="space-y-4">
        <div className="grid grid-cols-2 gap-1 rounded-xl bg-raised p-1">
          {(['devices', 'hand'] as const).map((k) => (
            <button
              key={k}
              onClick={() => setTab(k)}
              disabled={k === 'devices' && !acct?.loggedIn}
              className={cls(
                'h-[32px] rounded-lg text-[12.5px] transition-colors disabled:opacity-40',
                tab === k ? 'bg-surface font-medium text-ink shadow' : 'text-ink3 hover:text-ink2',
              )}
            >
              {k === 'devices' ? '我的在线设备' : target ? '输入验证码' : '按识别码协助'}
            </button>
          ))}
        </div>

        {tab === 'devices' ? (
          <div className="space-y-1.5">
            {!acct?.loggedIn ? (
              <div className="rounded-xl border border-line bg-raised px-4 py-6 text-center text-[12.5px] text-ink3">
                登录账号后可看到设备列表
              </div>
            ) : online.length === 0 ? (
              <div className="rounded-xl border border-line bg-raised px-4 py-8 text-center">
                <p className="text-[12.5px] text-ink2">没有在线设备</p>
                <p className="mt-1 text-[11.5px] text-ink3">请先在该设备上打开 VANTA 并登录同一账号</p>
                <Button size="sm" variant="glass" className="mt-3" onClick={() => void refreshDevices()}>
                  <RefreshCw size={13} /> 刷新
                </Button>
              </div>
            ) : (
              online.map((d) => (
                <button
                  key={d.id}
                  onClick={() => void go(d.id, d.name, d.verify)}
                  className="flex w-full items-center gap-3 rounded-xl border border-line bg-raised px-3.5 py-2.5 text-left transition-colors hover:bg-hover"
                >
                  <span className="grid h-9 w-9 place-items-center rounded-lg bg-surface text-ink2">
                    {d.os?.toLowerCase().includes('mac') ? <Monitor size={16} /> : <Smartphone size={16} />}
                  </span>
                  <span className="min-w-0 flex-1">
                    <span className="flex items-center gap-2 text-[13px] font-medium text-ink">
                      {d.name}
                      <Dot tone="ok" />
                    </span>
                    <span className="mt-0.5 block truncate font-mono text-[10.5px] text-ink3">
                      {d.lanIps || '无局域网地址'} · {pings[d.id] != null ? `${pings[d.id]} ms` : '——'}
                    </span>
                  </span>
                  {busyId === d.id ? (
                    <RefreshCw size={14} className="animate-spin text-ink3" />
                  ) : (
                    <ArrowRight size={15} className="text-ink3" />
                  )}
                </button>
              ))
            )}
          </div>
        ) : (
          <div className="space-y-4">
            {target?.deviceId ? (
              <div className="flex items-center justify-between rounded-xl border border-line bg-raised px-3.5 py-2.5">
                <div>
                  <div className="text-[11px] text-ink3">目标设备</div>
                  <div className="mt-0.5 text-[13px] font-medium text-ink">{target.name}</div>
                </div>
                <span className="font-mono text-[10.5px] text-ink3">{target.deviceId}</span>
              </div>
            ) : (
              <div className="rounded-xl border border-dashed border-line bg-raised/40 px-4 py-5 text-center text-[12px] text-ink3">
                请在上方「我的在线设备」里选择目标；好友的邀请请在「远程协助」页发起。
              </div>
            )}
            <div>
              <FieldLabel>6 位验证码</FieldLabel>
              <div className="relative">
                <Hash size={15} className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-ink3" />
                <input
                  value={code}
                  onChange={(e) => setCode(e.target.value.replace(/\D/g, '').slice(0, 6))}
                  onKeyDown={(e) => e.key === 'Enter' && submitCode()}
                  inputMode="numeric"
                  placeholder="000000"
                  autoFocus
                  data-testid="connect-pin"
                  className="tnum h-[42px] w-full rounded-xl border border-line bg-raised pl-9 pr-3 font-mono text-[17px] tracking-[0.4em] text-ink placeholder:tracking-[0.3em] placeholder:text-ink3/60 focus:border-brand/60 focus:outline-none"
                />
              </div>
              <p className="mt-1.5 text-[11px] text-ink3">验证码显示在被控端「本机被控服务」卡片上。</p>
            </div>
            <Button
              variant="primary"
              size="lg"
              className="w-full justify-center"
              disabled={!!busyId}
              onClick={submitCode}
              data-testid="connect-submit"
            >
              {busyId ? '连接中…' : '建立连接'}
            </Button>
          </div>
        )}
      </div>
    </Modal>
  );
}
