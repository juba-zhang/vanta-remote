/* 远程协助：一键把本机交给对方控制，或输入对方的识别码/验证码接管对方屏幕
 * v0.14（Apple 语义重构）：页面唯一大标题交给 PageHeader，区块之间用 24 间距；
 * 识别码/验证码做成一块内容面里的两个凹陷填充块（fill1），步骤用分组列表，
 * 表单只用 FieldLabel + TextInput，正文最细到 footnote(11px)。 */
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
import {
  Button,
  Card,
  Divider,
  Dot,
  FieldLabel,
  ListGroup,
  PageHeader,
  SectionTitle,
  Switch,
  TextInput,
} from '../components/ui';

const STEPS = [
  '被控端打开 VANTA，开启「本机被控服务」，屏幕会显示 6 位验证码。',
  '把「设备识别码 + 验证码」发给对方（用微信/电话都行）。',
  '对方在「远程协助」里填入后，即可看到并操作你的屏幕。',
  '结束后点击被控服务开关即可断开，验证码会重新生成。',
];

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
    if (!acct?.loggedIn) {
      toast('请先登录账号；同账号设备登录后无需验证码', 'warn');
      useStore.getState().setAcctModal(true);
      return;
    }
    if (p.length !== 0 && p.length !== 6) return toast('验证码需为 6 位数字，同账号可留空', 'warn');
    setBusy(true);
    switchPage('workspace');
    try {
      await connectToDevice('远程协助 · ' + id.slice(-6), id, p, id);
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="space-y-6">
      <PageHeader
        title="远程协助"
        subtitle="两个方向：把本机交给对方接管，或拿对方的识别码与验证码去控制对方屏幕。"
        actions={
          <Button variant="glass" onClick={() => void copyInvite()}>
            <Copy size={14} /> 复制邀请
          </Button>
        }
      />

      <div className="grid grid-cols-12 items-start gap-6">
        {/* ---------- 让对方控制本机 ---------- */}
        <div className="col-span-7 space-y-6">
          <Card>
            <SectionTitle
              title="让对方控制本机"
              hint="适合帮家人修电脑：把你的识别码和验证码发过去，对方就能接管屏幕。"
              right={
                <span
                  className={cls(
                    'flex items-center gap-2 text-callout',
                    host?.running ? 'text-ok' : 'text-label3',
                  )}
                >
                  <Dot tone={host?.running ? 'ok' : 'idle'} pulse={!!host?.running} />
                  {host?.running ? '可被控制' : '未开启'}
                </span>
              }
            />

            <div className="mt-5 grid grid-cols-2 gap-3">
              <div className="min-w-0 rounded-lg bg-fill1 px-4 py-3">
                <div className="flex items-center gap-2 text-footnote text-label3">
                  <Monitor size={12} /> 设备识别码
                </div>
                <div className="mt-1 flex items-center gap-2">
                  <span className="truncate font-mono text-body text-label">{myId || '——'}</span>
                  {myId ? (
                    <Button
                      size="icon"
                      variant="ghost"
                      title="复制识别码"
                      aria-label="复制识别码"
                      onClick={() =>
                        void navigator.clipboard.writeText(myId).then(() => toast('已复制识别码', 'ok'))
                      }
                    >
                      <Copy size={13} />
                    </Button>
                  ) : null}
                </div>
              </div>

              <div className="min-w-0 rounded-lg bg-fill1 px-4 py-3">
                <div className="flex items-center gap-2 text-footnote text-label3">
                  <KeyRound size={12} /> 本次验证码
                </div>
                <div className="mt-1">
                  <span className="tnum font-mono text-large-title tracking-[0.24em] text-label">
                    {host?.running ? host.pin : '······'}
                  </span>
                </div>
              </div>
            </div>

            <Divider className="my-5" />

            <div className="flex flex-wrap items-center justify-between gap-3">
              <div className="flex items-center gap-3">
                <Switch
                  checked={!!host?.running}
                  onChange={() => void toggleHostService()}
                  testId="assist-host-switch"
                  label="被控服务开关"
                />
                <span className="text-body text-label2">
                  {host?.running ? '被控服务运行中' : '开启被控服务'}
                </span>
              </div>
              <Button size="sm" variant="ghost" onClick={() => void regenerateCode()}>
                刷新验证码
              </Button>
            </div>
          </Card>

          <ListGroup title="操作步骤">
            {STEPS.map((t, i) => (
              <div key={i} className="flex items-start gap-3 px-4 py-3">
                <span className="grid h-5 w-5 shrink-0 place-items-center rounded-full bg-accentSoft text-footnote font-semibold text-accentText">
                  {i + 1}
                </span>
                <p className="text-callout leading-relaxed text-label2">{t}</p>
              </div>
            ))}
          </ListGroup>

          <p className="flex items-start gap-2 px-1 text-footnote leading-relaxed text-label3">
            <ShieldCheck size={13} className="shrink-0 text-ok" />
            验证码每次开启服务都会重新生成；隐私模式开启时，对方只能看到黑屏，不会看到你的操作。
          </p>
        </div>

        {/* ---------- 我去控制对方 ---------- */}
        <div className="col-span-5 space-y-6">
          <Card>
            <SectionTitle
              title="控制对方的电脑"
              hint="对象需要先开启被控服务；同一账号登录的设备可免验证码直接连接"
            />

            <div className="mt-5 space-y-4">
              <div>
                <FieldLabel>
                  <span className="flex items-center gap-2">
                    <Link2 size={12} /> 设备识别码
                  </span>
                </FieldLabel>
                <TextInput
                  value={code}
                  onChange={(e) => setCode(e.target.value.trim())}
                  placeholder="例如 76d20fd8"
                  className="font-mono"
                />
              </div>

              <div>
                <FieldLabel>
                  <span className="flex items-center gap-2">
                    <Hash size={12} /> 6 位验证码（同账号可留空）
                  </span>
                </FieldLabel>
                <input
                  value={pin}
                  onChange={(e) => setPin(e.target.value.replace(/\D/g, '').slice(0, 6))}
                  onKeyDown={(e) => e.key === 'Enter' && void join()}
                  inputMode="numeric"
                  placeholder="同账号可留空"
                  data-testid="assist-pin"
                  className="tnum h-11 w-full rounded-md border border-sep bg-fill1 px-3 text-center font-mono text-title tracking-[0.32em] text-label placeholder:tracking-[0.3em] placeholder:text-label3 hover:border-sepstrong focus:border-accent focus:bg-content"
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
          </Card>

          <Card>
            <SectionTitle
              title={
                <span className="flex items-center gap-2">
                  <Smartphone size={14} className="text-accentText" /> 手机也能被协助
                </span>
              }
            />
            <p className="mt-2 text-callout leading-relaxed text-label3">
              安卓端打开后同样显示识别码与验证码；在「设置 → 无障碍」里授权后，还能实现手势与返回键的完整控制。
            </p>
            <div className="mt-4 space-y-2">
              <span className="flex items-center gap-2 text-footnote text-label2">
                <CheckCircle2 size={12} className="shrink-0 text-ok" /> 端到端加密 · 点对点直传
              </span>
              <span className="flex items-center gap-2 text-footnote text-label2">
                <CheckCircle2 size={12} className="shrink-0 text-ok" /> 剪贴板同步 · 文件互传
              </span>
            </div>
          </Card>

          <p className="flex items-center gap-2 px-1 text-footnote text-label3">
            <Power size={12} className="shrink-0" /> 需要自己这台机器被控制？看左边的「让对方控制本机」。
          </p>
        </div>
      </div>
    </div>
  );
}
