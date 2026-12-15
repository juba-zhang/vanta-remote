/* 发起连接弹窗：从在线设备挑选，或输入识别码来一次协助
 *
 * v0.14：材质面 <Modal> + 设备列表走 ListGroup/ListRow（52 行高），
 * 分段切换用 Button 拼装（保留未登录时禁用「我的在线设备」），按钮区右对齐。 */
import { useEffect, useMemo, useState } from 'react';
import { ArrowRight, Hash, Monitor, RefreshCw, Smartphone } from 'lucide-react';
import { useStore } from '../lib/store';
import { Button, Dot, FieldLabel, ListGroup, ListRow, Modal, TextInput } from './ui';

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
    if (pin.length !== 0 && pin.length !== 6) {
      toast('验证码需为 6 位数字，同账号可留空', 'warn');
      return;
    }
    // 同账号设备可免验证码：留空时由服务端 lookup 直接通过并下发当前 PIN
    const sameAccount = !!acct?.loggedIn && devices.some((d) => d.id === id);
    if (pin.length === 0 && !sameAccount) {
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
        <div className="grid grid-cols-2 gap-1 rounded-lg bg-fill2 p-1">
          {(['devices', 'hand'] as const).map((k) => (
            <Button
              key={k}
              size="sm"
              variant={tab === k ? 'plain' : 'ghost'}
              className={tab === k ? 'bg-fill1 text-label shadow-card' : undefined}
              disabled={k === 'devices' && !acct?.loggedIn}
              onClick={() => setTab(k)}
            >
              {k === 'devices' ? '我的在线设备' : target ? '输入验证码' : '按识别码协助'}
            </Button>
          ))}
        </div>

        {tab === 'devices' ? (
          !acct?.loggedIn ? (
            <div className="rounded-xl bg-fill1 px-4 py-6 text-center text-callout text-label3">
              登录账号后可看到设备列表
            </div>
          ) : online.length === 0 ? (
            <div className="rounded-xl bg-fill1 px-4 py-8 text-center">
              <p className="text-body text-label2">没有在线设备</p>
              <p className="mt-1 text-footnote text-label3">请先在该设备上打开 VANTA 并登录同一账号</p>
              <div className="mt-3 flex justify-center">
                <Button size="sm" variant="glass" onClick={() => void refreshDevices()}>
                  <RefreshCw size={13} /> 刷新
                </Button>
              </div>
            </div>
          ) : (
            <ListGroup>
              {online.map((d) => (
                <ListRow
                  key={d.id}
                  icon={d.os?.toLowerCase().includes('mac') ? <Monitor size={15} /> : <Smartphone size={15} />}
                  title={
                    <span className="flex items-center gap-2">
                      {d.name}
                      <Dot tone="ok" />
                    </span>
                  }
                  subtitle={
                    <span className="font-mono">
                      {d.lanIps || '无局域网地址'} · {pings[d.id] != null ? `${pings[d.id]} ms` : '——'}
                    </span>
                  }
                  trailing={
                    busyId === d.id ? (
                      <RefreshCw size={14} className="animate-spin" />
                    ) : (
                      <ArrowRight size={15} />
                    )
                  }
                  onClick={() => void go(d.id, d.name, d.verify)}
                />
              ))}
            </ListGroup>
          )
        ) : (
          <div className="space-y-4">
            {target?.deviceId ? (
              <div className="flex items-center justify-between gap-4 rounded-xl bg-fill1 px-4 py-3">
                <div className="min-w-0">
                  <div className="text-footnote text-label3">目标设备</div>
                  <div className="mt-0.5 truncate text-body font-medium text-label">{target.name}</div>
                </div>
                <span className="shrink-0 font-mono text-footnote text-label3">{target.deviceId}</span>
              </div>
            ) : (
              <div className="rounded-xl border border-dashed border-sep px-4 py-5 text-center text-callout text-label3">
                请在上方「我的在线设备」里选择目标；好友的邀请请在「远程协助」页发起。
              </div>
            )}
            <div>
              <FieldLabel>6 位验证码（同账号可留空）</FieldLabel>
              <div className="relative">
                <Hash size={15} className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-label3" />
                <TextInput
                  value={code}
                  onChange={(e) => setCode(e.target.value.replace(/\D/g, '').slice(0, 6))}
                  onKeyDown={(e) => e.key === 'Enter' && submitCode()}
                  inputMode="numeric"
                  placeholder="同账号可留空"
                  autoFocus
                  data-testid="connect-pin"
                  className="tnum pl-9 font-mono tracking-[0.3em] placeholder:font-sans placeholder:tracking-normal"
                />
              </div>
              <p className="mt-1.5 text-footnote text-label3">验证码显示在被控端「本机被控服务」卡片上；登录同一账号的设备可直接留空连接。</p>
            </div>
            <div className="flex justify-end gap-2">
              <Button variant="primary" disabled={!!busyId} onClick={submitCode} data-testid="connect-submit">
                {busyId ? '连接中…' : '建立连接'}
              </Button>
            </div>
          </div>
        )}
      </div>
    </Modal>
  );
}
