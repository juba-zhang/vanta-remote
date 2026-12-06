/* 设置：被控服务 / 启动与休眠 / 网络与中继 / 体验 / 关于 */
import { useEffect, useState } from 'react';
import {
  Activity,
  Clipboard,
  ExternalLink,
  Globe,
  Info,
  Keyboard,
  Lock,
  MonitorPlay,
  Power,
  RotateCcw,
  Server,
  ShieldCheck,
  Sun,
  Zap,
} from 'lucide-react';
import { useStore } from '../lib/store';
import { invoke } from '../lib/tauri';
import { cls } from '../lib/utils';
import type { Settings as S } from '../lib/types';
import { Button, Card, FieldLabel, SectionTitle, Switch } from '../components/ui';

function Row({
  icon,
  title,
  desc,
  right,
}: {
  icon: React.ReactNode;
  title: string;
  desc: string;
  right: React.ReactNode;
}) {
  return (
    <div className="flex items-center gap-3 border-b border-line/60 py-3 first:pt-0 last:border-0 last:pb-0">
      <span className="grid h-8 w-8 shrink-0 place-items-center rounded-lg bg-raised text-ink2">{icon}</span>
      <div className="min-w-0 flex-1">
        <div className="text-[12.5px] font-medium text-ink">{title}</div>
        <div className="mt-0.5 text-[11px] leading-relaxed text-ink3">{desc}</div>
      </div>
      <div className="shrink-0">{right}</div>
    </div>
  );
}

function TextInput({
  value,
  onChange,
  placeholder,
  mono,
  type = 'text',
  width,
}: {
  value: string | number;
  onChange: (v: string) => void;
  placeholder?: string;
  mono?: boolean;
  type?: string;
  width?: number;
}) {
  return (
    <input
      value={value}
      type={type}
      onChange={(e) => onChange(e.target.value)}
      placeholder={placeholder}
      style={width ? { width } : undefined}
      className={cls(
        'h-[32px] rounded-lg border border-line bg-raised px-2.5 text-[12px] text-ink placeholder:text-ink3 focus:border-brand/60 focus:outline-none',
        mono && 'font-mono',
      )}
    />
  );
}

export function SettingsPage() {
  const settings = useStore((s) => s.settings);
  const save = useStore((s) => s.saveSettings);
  const load = useStore((s) => s.loadSettings);
  const host = useStore((s) => s.host);
  const toggleHostService = useStore((s) => s.toggleHostService);
  const toast = useStore((s) => s.toast);

  const [ver, setVer] = useState('');
  const [draftPin, setDraftPin] = useState('');
  const [draftRelay, setDraftRelay] = useState('');
  const [draftPort, setDraftPort] = useState('');

  useEffect(() => {
    void load();
    void invoke<string>('vanta_version').then(setVer).catch(() => {});
  }, [load]);

  useEffect(() => {
    if (!settings) return;
    setDraftRelay(settings.relayHost || '');
    setDraftPort(String(settings.relayPort || 9000));
    setDraftPin(settings.customPin || '');
  }, [settings?.relayHost, settings?.relayPort, settings?.customPin]);

  if (!settings) {
    return (
      <div className="grid place-items-center py-24 text-[12.5px] text-ink3">
        <Activity size={20} className="mb-2 animate-pulse text-ink3" />
        正在读取设置…
      </div>
    );
  }

  const patch = (p: Partial<S>) => void save(p as Partial<S>);
  const on = (k: keyof S) => !!settings[k];

  return (
    <div className="grid grid-cols-12 gap-4">
      <div className="col-span-8 space-y-4">
        {/* 被控服务 */}
        <Card>
          <SectionTitle
            title="被控服务"
            hint="允许其他设备远程控制这台电脑"
            right={
              <span className={cls('flex items-center gap-1.5 text-[11.5px]', host?.running ? 'text-ok' : 'text-ink3')}>
                <span className={cls('h-[6px] w-[6px] rounded-full', host?.running ? 'bg-ok' : 'bg-ink3')} />
                {host?.running ? '运行中' : '未运行'}
              </span>
            }
          />
          <div className="mt-3">
            <Row
              icon={<Power size={15} />}
              title="开启被控服务"
              desc="开启后本机可被远程控制，验证码会显示在总览页"
              right={<Switch checked={!!host?.running} onChange={() => void toggleHostService()} testId="settings-host-switch" />}
            />
            <Row
              icon={<Lock size={15} />}
              title="固定验证码"
              desc="关闭时每次启动服务随机生成 6 位验证码，更安全"
              right={
                <div className="flex items-center gap-2">
                  {on('fixedPin') ? (
                    <TextInput
                      value={draftPin}
                      onChange={setDraftPin}
                      placeholder="6 位数字"
                      mono
                      width={110}
                    />
                  ) : null}
                  <Switch
                    checked={on('fixedPin')}
                    onChange={(v) => {
                      patch({ fixedPin: v, customPin: v ? draftPin : '' });
                    }}
                  />
                </div>
              }
            />
            <Row
              icon={<Clipboard size={15} />}
              title="允许剪贴板同步"
              desc="被控时远端复制的内容会同步到本机剪贴板"
              right={<Switch checked={on('allowClipboard')} onChange={(v) => patch({ allowClipboard: v })} />}
            />
            <Row
              icon={<Keyboard size={15} />}
              title="允许键盘与鼠标注入"
              desc="关闭后只读画面，不接受远端输入"
              right={<Switch checked={on('allowInput')} onChange={(v) => patch({ allowInput: v })} />}
            />
            <Row
              icon={<ShieldCheck size={15} />}
              title="单字符直接输入"
              desc="输入法场景下逐字符发送，长文本可改用整段粘贴"
              right={<Switch checked={on('textWhole')} onChange={(v) => patch({ textWhole: v })} />}
            />
            <Row
              icon={<Server size={15} />}
              title="被控端口"
              desc="局域网直连时使用，需与对方网络互通"
              right={
                <div className="flex items-center gap-2">
                  <TextInput
                    value={settings.hostPort}
                    type="number"
                    mono
                    width={90}
                    onChange={(v) => setDraftPort(v)}
                  />
                  <Button
                    size="sm"
                    variant="ghost"
                    onClick={() => {
                      const n = Number(draftPort) || 9200;
                      patch({ hostPort: n });
                    }}
                  >
                    应用
                  </Button>
                </div>
              }
            />
          </div>
        </Card>

        {/* 网络与中继 */}
        <Card>
          <SectionTitle
            title="网络与中继"
            hint="局域网不可达时，通过中继服务器建立连接"
            right={<Globe size={15} className="text-ink3" />}
          />
          <div className="mt-3 space-y-3">
            <div className="grid grid-cols-[1fr_120px] gap-3">
              <div>
                <FieldLabel>中继服务器地址</FieldLabel>
                <TextInput
                  value={draftRelay}
                  onChange={setDraftRelay}
                  placeholder="relay.example.com 或 IP"
                  mono
                />
              </div>
              <div>
                <FieldLabel>端口</FieldLabel>
                <TextInput value={draftPort} onChange={setDraftPort} mono type="number" />
              </div>
            </div>
            <div className="flex items-center justify-between rounded-xl border border-line bg-raised/50 px-3.5 py-2.5">
              <div>
                <div className="text-[12.5px] font-medium text-ink">TLS 加密中继</div>
                <div className="mt-0.5 text-[11px] text-ink3">中继链路使用 TLS；局域网直连不受影响</div>
              </div>
              <Switch checked={on('relayTls')} onChange={(v) => patch({ relayTls: v })} />
            </div>
            <div className="flex items-center justify-between">
              <p className="text-[11px] text-ink3">修改后立即生效，下一次连接会使用新配置。</p>
              <Button
                size="sm"
                variant="glass"
                onClick={() => {
                  patch({ relayHost: draftRelay.trim(), relayPort: Number(draftPort) || 9000 });
                }}
              >
                保存中继配置
              </Button>
            </div>
          </div>
        </Card>

        {/* 体验 */}
        <Card>
          <SectionTitle title="体验" hint="默认画质与全局快捷键" />
          <div className="mt-3">
            <Row
              icon={<MonitorPlay size={15} />}
              title="默认画质"
              desc="连接时优先使用高清；网络差时可切到流畅"
              right={
                <div className="grid grid-cols-2 gap-1 rounded-lg bg-raised p-1">
                  {[
                    { v: 'hd', label: '高清' },
                    { v: 'smooth', label: '流畅' },
                  ].map((o) => (
                    <button
                      key={o.v}
                      onClick={() => patch({ quality: o.v })}
                      className={cls(
                        'h-[26px] rounded-md px-3 text-[11.5px] transition-colors',
                        (settings.quality === 'hd' ? 'hd' : 'smooth') === o.v
                          ? 'bg-surface font-medium text-ink shadow'
                          : 'text-ink3 hover:text-ink2',
                      )}
                    >
                      {o.label}
                    </button>
                  ))}
                </div>
              }
            />
            <Row
              icon={<Keyboard size={15} />}
              title="远程会话快捷键"
              desc="Ctrl+Alt+1/2 切换画质、Ctrl+Alt+D 断开；关闭后完全交给远端"
              right={<Switch checked={on('hotkeys')} onChange={(v) => patch({ hotkeys: v })} />}
            />
            <Row
              icon={<Zap size={15} />}
              title="防止系统休眠"
              desc="被控服务运行期间保持系统唤醒，避免中途断线"
              right={<Switch checked={on('preventSleep')} onChange={(v) => patch({ preventSleep: v })} />}
            />
          </div>
        </Card>
      </div>

      <div className="col-span-4 space-y-4">
        {/* 启动 */}
        <Card>
          <SectionTitle title="启动与登录" />
          <div className="mt-2">
            <Row
              icon={<Power size={15} />}
              title="开机自启"
              desc="登录 Windows 后自动启动 VANTA"
              right={<Switch checked={on('autoStart')} onChange={(v) => patch({ autoStart: v })} />}
            />
            <Row
              icon={<Sun size={15} />}
              title="启动时自动开启被控"
              desc="方便随时被家人连接，注意验证码安全"
              right={<Switch checked={on('autoHost')} onChange={(v) => patch({ autoHost: v })} />}
            />
            <div className="mt-3 flex items-start gap-2 rounded-lg bg-raised/60 px-3 py-2 text-[10.5px] text-ink3">
              <Info size={12} className="mt-[1px] shrink-0" />
              {settings.autoStartReal ? '已写入系统启动项' : '开机自启尚未写入系统（可能被安全软件拦截）'}
            </div>
          </div>
        </Card>

        {/* 关于 */}
        <Card>
          <SectionTitle title="关于 VANTA" right={<Info size={15} className="text-ink3" />} />
          <div className="mt-3 space-y-2.5 text-[12px]">
            <div className="flex items-center justify-between">
              <span className="text-ink3">版本</span>
              <span className="font-mono text-ink2">{ver || '0.12.0'}</span>
            </div>
            <div className="flex items-center justify-between gap-3">
              <span className="shrink-0 text-ink3">配置文件</span>
              <span className="truncate font-mono text-[10.5px] text-ink3" title={settings.settingsPath}>
                {settings.settingsPath || '——'}
              </span>
            </div>
            <div className="my-1 h-px bg-line" />
            <div className="flex gap-2">
              <Button
                size="sm"
                variant="glass"
                className="flex-1 justify-center"
                onClick={() => void invoke('open_url', { url: 'https://github.com/juba-zhang/vanta-remote' }).catch(() => toast('打开失败', 'error'))}
              >
                <ExternalLink size={12} /> 项目主页
              </Button>
              <Button
                size="sm"
                variant="ghost"
                onClick={() => void load().then(() => toast('已重新读取配置', 'ok'))}
              >
                <RotateCcw size={12} /> 重读
              </Button>
            </div>
          </div>
        </Card>

        <Card className="bg-gradient-to-b from-brand/10 to-transparent">
          <div className="flex items-start gap-2.5">
            <span className="grid h-9 w-9 shrink-0 place-items-center rounded-xl bg-brand/15 text-brand">
              <ShieldCheck size={17} />
            </span>
            <div>
              <div className="text-[12.5px] font-semibold text-ink">隐私与安全</div>
              <p className="mt-1 text-[11px] leading-relaxed text-ink3">
                画面与文件默认点对点直传；验证码只保存在本机。离开电脑时记得关闭被控服务。
              </p>
            </div>
          </div>
        </Card>
      </div>
    </div>
  );
}
