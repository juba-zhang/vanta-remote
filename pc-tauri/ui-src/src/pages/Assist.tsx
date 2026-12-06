/* 远程协助：一键把本机交给对方控制，或输入对方的识别码/验证码接管对方屏幕 */
import { useState } from 'react';
import {
  ArrowRight,
  CheckCircle2,
  Copy,
  Hash,
  KeyRound,
  Link2,
  Monitor,
  Power,
  ShieldCheck,
  Smartphone,
} from 'lucide-react';
import { useStore } from '../lib/store';
import { cls } from '../lib/utils';
import { Button, Card, Dot, FieldLabel, SectionTitle, Switch } from '../components/ui';

export function Assist() {
  const acct = useStore((s) => s.acct);
  const host = useStore((s) => s.host);
  const connected = useStore((s) => s.connected);
  const toggleHostService = useStore((s) => s.toggleHostService);
  const regenerateCode = useStore((s) => s.regenerateCode);
  const connectToDevice = useStore((s) => s.connectToDevice);
  const switchPage = useStore((s) => s.switchPage);
  const toast = useStore((s) => s.toast);

  const [code, setCode] = useState('');
  const [pin, setPin] = useState('');
  const [busy, setBusy] = useState(false);

  const myId = acct?.deviceId || host?.deviceId || '';

  const inviteText = `VANTA 远程协助邀请\n设备识别码：${myId || '（未登录）'}\n验证码：${host?.running ? host.pin : '（请先开启被控服务）'}\n\n在 VANTA 桌面端「远程协助」里填入以上信息，即可控制本机。`;

  const copyInvite = async () => {
    try {
      await navigator.clipboard.writeText(inviteText);
      toast('邀请信息已复制，粘贴给对方即可', 'ok');
    } catch {
      toast('复制失败', 'error');
    }
  };

  const join = async () => {
    const id = code.trim();
    const p = pin.replace(/\D/g, '');
    if (!id) return toast('请输入对方的设备识别码', 'warn');
    if (p.length !== 6) return toast('请输入对方屏幕上的 6 位验证码', 'warn');
    setBusy(true);
    switchPage('workspace');
    try {
      await connectToDevice('远程协助 · ' + id.slice(-6), id, p, id);
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="grid grid-cols-12 gap-4">
      {/* 让对方控制我 */}
      <Card className="col-span-7">
        <SectionTitle
          title="让对方控制本机"
          hint="适合帮家人修电脑：把你的识别码和验证码发过去，对方就能接管屏幕。"
          right={
            <span className={cls('flex items-center gap-1.5 text-[11.5px]', host?.running ? 'text-ok' : 'text-ink3')}>
              <Dot tone={host?.running ? 'ok' : 'idle'} pulse={!!host?.running} />
              {host?.running ? '可被控制' : '未开启'}
            </span>
          }
        />

        <div className="mt-4 rounded-xl border border-line bg-raised/60 p-4">
          <div className="grid grid-cols-2 gap-4">
            <div>
              <div className="flex items-center gap-1.5 text-[11px] text-ink3">
                <Monitor size={12} /> 设备识别码
              </div>
              <div className="mt-1 flex items-center gap-2">
                <span className="truncate font-mono text-[16px] text-ink">{myId || '——'}</span>
                {myId ? (
                  <button
                    className="text-ink3 hover:text-ink"
                    onClick={() => void navigator.clipboard.writeText(myId).then(() => toast('已复制识别码', 'ok'))}
                  >
                    <Copy size={13} />
                  </button>
                ) : null}
              </div>
            </div>
            <div>
              <div className="flex items-center gap-1.5 text-[11px] text-ink3">
                <KeyRound size={12} /> 本次验证码
              </div>
              <div className="mt-1">
                <span className="tnum font-mono text-[22px] font-semibold tracking-[0.24em] text-ink">
                  {host?.running ? host.pin : '······'}
                </span>
              </div>
            </div>
          </div>

          <div className="mt-4 flex flex-wrap items-center gap-3">
            <div className="flex items-center gap-2.5">
              <Switch checked={!!host?.running} onChange={() => void toggleHostService()} testId="assist-host-switch" />
              <span className="text-[12px] text-ink2">{host?.running ? '被控服务运行中' : '开启被控服务'}</span>
            </div>
            <Button size="sm" variant="ghost" onClick={() => void regenerateCode()}>
              刷新验证码
            </Button>
            <Button size="sm" variant="glass" className="ml-auto" onClick={() => void copyInvite()}>
              <Copy size={13} /> 复制邀请
            </Button>
          </div>
        </div>

        <div className="mt-4 space-y-2 rounded-xl border border-line bg-raised/30 p-4">
          {[
            '被控端打开 VANTA，开启「本机被控服务」，屏幕会显示 6 位验证码。',
            '把「设备识别码 + 验证码」发给对方（用微信/电话都行）。',
            '对方在「远程协助」里填入后，即可看到并操作你的屏幕。',
            '结束后点击被控服务开关即可断开，验证码会重新生成。',
          ].map((t, i) => (
            <div key={i} className="flex items-start gap-2.5">
              <span className="mt-[1px] grid h-[18px] w-[18px] shrink-0 place-items-center rounded-full bg-brand/15 text-[10.5px] font-semibold text-brand">
                {i + 1}
              </span>
              <p className="text-[12px] leading-relaxed text-ink2">{t}</p>
            </div>
          ))}
        </div>

        <div className="mt-4 flex items-start gap-2 rounded-xl border border-line bg-raised/40 px-3.5 py-2.5">
          <ShieldCheck size={14} className="mt-[1px] shrink-0 text-ok" />
          <p className="text-[11.5px] leading-relaxed text-ink3">
            验证码每次开启服务都会重新生成；隐私模式开启时，对方只能看到黑屏，不会看到你的操作。
          </p>
        </div>
      </Card>

      {/* 我去控制对方 */}
      <Card className="col-span-5 flex flex-col">
        <SectionTitle title="控制对方的电脑" hint="对象需要先开启被控服务，并把下方信息发给你" />
        <div className="mt-4 space-y-3.5">
          <div>
            <FieldLabel>
              <span className="flex items-center gap-1.5">
                <Link2 size={12} /> 设备识别码
              </span>
            </FieldLabel>
            <input
              value={code}
              onChange={(e) => setCode(e.target.value.trim())}
              placeholder="例如 76d20fd8"
              className="h-[38px] w-full rounded-xl border border-line bg-raised px-3 font-mono text-[13px] text-ink placeholder:text-ink3 focus:border-brand/60 focus:outline-none"
            />
          </div>
          <div>
            <FieldLabel>
              <span className="flex items-center gap-1.5">
                <Hash size={12} /> 6 位验证码
              </span>
            </FieldLabel>
            <input
              value={pin}
              onChange={(e) => setPin(e.target.value.replace(/\D/g, '').slice(0, 6))}
              onKeyDown={(e) => e.key === 'Enter' && void join()}
              inputMode="numeric"
              placeholder="000000"
              data-testid="assist-pin"
              className="tnum h-[42px] w-full rounded-xl border border-line bg-raised px-3 font-mono text-[17px] tracking-[0.4em] text-ink placeholder:tracking-[0.3em] placeholder:text-ink3/60 focus:border-brand/60 focus:outline-none"
            />
          </div>
          <Button
            variant="primary"
            size="lg"
            className="w-full justify-center"
            disabled={busy || connected}
            onClick={() => void join()}
            data-testid="assist-join"
          >
            {connected ? '已有进行中的会话' : busy ? '连接中…' : '开始控制'} <ArrowRight size={15} />
          </Button>
        </div>

        <div className="mt-4 flex-1 rounded-xl border border-line bg-raised/40 p-4">
          <div className="flex items-center gap-2 text-[12px] font-medium text-ink2">
            <Smartphone size={13} className="text-brand" /> 手机也能被协助
          </div>
          <p className="mt-1.5 text-[11.5px] leading-relaxed text-ink3">
            安卓端打开后同样显示识别码与验证码；在「设置 → 无障碍」里授权后，还能实现手势与返回键的完整控制。
          </p>
          <div className="mt-3 flex items-center gap-2 text-[11px] text-ink3">
            <CheckCircle2 size={12} className="text-ok" /> 端到端加密 · 点对点直传
          </div>
          <div className="mt-1 flex items-center gap-2 text-[11px] text-ink3">
            <CheckCircle2 size={12} className="text-ok" /> 剪贴板同步 · 文件互传
          </div>
        </div>

        <div className="mt-3 flex items-center gap-2 text-[11px] text-ink3">
          <Power size={12} /> 需要自己这台机器被控制？看左边的「让对方控制本机」。
        </div>
      </Card>
    </div>
  );
}
