/* 设置 —— macOS 系统设置范式（v0.14）
 *
 * 结构：一个大标题 + 若干分组列表。每组一块内容面（ListGroup），
 * 组内每行是 ListRow：左侧标题 + 说明，右侧直接给控件（Switch / 输入 / 分段）。
 * 不再用「卡片网格 + 两栏表单」，也不在行里手写按钮/输入框样式。
 *
 * 行为约定（勿改）：所有受控输入、校验、patch 动作、testid 与可见文案保持原样。
 */
import { useEffect, useState } from 'react';
import {
  Activity,
  Clipboard,
  ExternalLink,
  FileText,
  Globe,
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
import {
  Button,
  Dot,
  ListGroup,
  ListRow,
  PageHeader,
  Segmented,
  Switch,
  TextInput,
} from '../components/ui';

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
      <div className="grid place-items-center py-24">
        <div className="flex flex-col items-center text-label3">
          <Activity size={20} className="mb-2 animate-pulse" />
          <span className="text-body">正在读取设置…</span>
        </div>
      </div>
    );
  }

  const patch = (p: Partial<S>) => void save(p as Partial<S>);
  const on = (k: keyof S) => !!settings[k];
  const quality = settings.quality === 'hd' ? 'hd' : 'smooth';

  return (
    <div className="mx-auto w-full max-w-3xl space-y-7">
      <PageHeader title="设置" subtitle="被控服务 · 网络与中继 · 体验" />

      {/* ---------- 被控服务 ---------- */}
      <ListGroup title="被控服务" footer="允许其他设备远程控制这台电脑">
        <ListRow
          icon={<Power size={15} />}
          title="开启被控服务"
          subtitle="开启后本机可被远程控制，验证码会显示在总览页"
          trailing={
            <>
              <span
                className={cls(
                  'flex items-center gap-1.5 text-callout',
                  host?.running ? 'text-ok' : 'text-label3',
                )}
              >
                <Dot tone={host?.running ? 'ok' : 'idle'} pulse={!!host?.running} />
                {host?.running ? '运行中' : '未运行'}
              </span>
              <Switch
                checked={!!host?.running}
                onChange={() => void toggleHostService()}
                testId="settings-host-switch"
                label="被控服务开关"
              />
            </>
          }
        />

        <ListRow
          icon={<Lock size={15} />}
          title="固定验证码"
          subtitle="关闭时每次启动服务随机生成 6 位验证码，更安全"
          trailing={
            <>
              {on('fixedPin') ? (
                <div className="w-24">
                  <TextInput
                    value={draftPin}
                    onChange={(e) => setDraftPin(e.target.value)}
                    placeholder="6 位数字"
                    aria-label="固定验证码"
                    className="font-mono"
                  />
                </div>
              ) : null}
              <Switch
                checked={on('fixedPin')}
                onChange={(v) => {
                  patch({ fixedPin: v, customPin: v ? draftPin : '' });
                }}
                label="固定验证码"
              />
            </>
          }
        />

        <ListRow
          icon={<Clipboard size={15} />}
          title="允许剪贴板同步"
          subtitle="被控时远端复制的内容会同步到本机剪贴板"
          trailing={
            <Switch
              checked={on('allowClipboard')}
              onChange={(v) => patch({ allowClipboard: v })}
              label="允许剪贴板同步"
            />
          }
        />

        <ListRow
          icon={<Keyboard size={15} />}
          title="允许键盘与鼠标注入"
          subtitle="关闭后只读画面，不接受远端输入"
          trailing={
            <Switch
              checked={on('allowInput')}
              onChange={(v) => patch({ allowInput: v })}
              label="允许键盘与鼠标注入"
            />
          }
        />

        <ListRow
          icon={<ShieldCheck size={15} />}
          title="单字符直接输入"
          subtitle="输入法场景下逐字符发送，长文本可改用整段粘贴"
          trailing={
            <Switch
              checked={on('textWhole')}
              onChange={(v) => patch({ textWhole: v })}
              label="单字符直接输入"
            />
          }
        />

        <ListRow
          icon={<Server size={15} />}
          title="被控端口"
          subtitle="局域网直连时使用，需与对方网络互通"
          trailing={
            <>
              <div className="w-24">
                <TextInput
                  value={settings.hostPort}
                  type="number"
                  aria-label="被控端口"
                  className="font-mono"
                  onChange={(e) => setDraftPort(e.target.value)}
                />
              </div>
              <Button
                size="sm"
                variant="glass"
                onClick={() => {
                  const n = Number(draftPort) || 9200;
                  patch({ hostPort: n });
                }}
              >
                应用
              </Button>
            </>
          }
        />
      </ListGroup>

      {/* ---------- 网络与中继 ---------- */}
      <div className="space-y-3">
        <ListGroup
          title="网络与中继"
          footer="修改后立即生效，下一次连接会使用新配置。"
        >
          <ListRow
            icon={<Globe size={15} />}
            title="中继服务器地址"
            subtitle="局域网不可达时，通过中继服务器建立连接"
            trailing={
              <div className="w-56">
                <TextInput
                  value={draftRelay}
                  onChange={(e) => setDraftRelay(e.target.value)}
                  placeholder="relay.example.com 或 IP"
                  aria-label="中继服务器地址"
                  className="font-mono"
                />
              </div>
            }
          />

          <ListRow
            icon={<Server size={15} />}
            title="端口"
            trailing={
              <div className="w-24">
                <TextInput
                  value={draftPort}
                  type="number"
                  aria-label="中继端口"
                  className="font-mono"
                  onChange={(e) => setDraftPort(e.target.value)}
                />
              </div>
            }
          />

          <ListRow
            icon={<ShieldCheck size={15} />}
            iconTone="accent"
            title="TLS 加密中继"
            subtitle="中继链路使用 TLS；局域网直连不受影响"
            trailing={
              <Switch
                checked={on('relayTls')}
                onChange={(v) => patch({ relayTls: v })}
                label="TLS 加密中继"
              />
            }
          />
        </ListGroup>

        <div className="flex justify-end">
          <Button
            variant="primary"
            onClick={() => {
              patch({ relayHost: draftRelay.trim(), relayPort: Number(draftPort) || 9000 });
            }}
          >
            保存中继配置
          </Button>
        </div>
      </div>

      {/* ---------- 体验 ---------- */}
      <ListGroup title="体验" footer="默认画质与全局快捷键">
        <ListRow
          icon={<MonitorPlay size={15} />}
          title="默认画质"
          subtitle="连接时优先使用高清；网络差时可切到流畅"
          trailing={
            <div className="w-32">
              <Segmented<'hd' | 'smooth'>
                value={quality}
                options={[
                  { value: 'hd', label: '高清' },
                  { value: 'smooth', label: '流畅' },
                ]}
                onChange={(v) => patch({ quality: v })}
              />
            </div>
          }
        />

        <ListRow
          icon={<Keyboard size={15} />}
          title="远程会话快捷键"
          subtitle="Ctrl+Alt+1/2 切换画质、Ctrl+Alt+D 断开；关闭后完全交给远端"
          trailing={
            <Switch
              checked={on('hotkeys')}
              onChange={(v) => patch({ hotkeys: v })}
              label="远程会话快捷键"
            />
          }
        />

        <ListRow
          icon={<Zap size={15} />}
          title="防止系统休眠"
          subtitle="被控服务运行期间保持系统唤醒，避免中途断线"
          trailing={
            <Switch
              checked={on('preventSleep')}
              onChange={(v) => patch({ preventSleep: v })}
              label="防止系统休眠"
            />
          }
        />
      </ListGroup>

      {/* ---------- 启动与登录 ---------- */}
      <ListGroup
        title="启动与登录"
        footer={
          settings.autoStartReal
            ? '已写入系统启动项'
            : '开机自启尚未写入系统（可能被安全软件拦截）'
        }
      >
        <ListRow
          icon={<Power size={15} />}
          title="开机自启"
          subtitle="登录 Windows 后自动启动 VANTA"
          trailing={
            <Switch
              checked={on('autoStart')}
              onChange={(v) => patch({ autoStart: v })}
              label="开机自启"
            />
          }
        />

        <ListRow
          icon={<Sun size={15} />}
          title="启动时自动开启被控"
          subtitle="方便随时被家人连接，注意验证码安全"
          trailing={
            <Switch
              checked={on('autoHost')}
              onChange={(v) => patch({ autoHost: v })}
              label="启动时自动开启被控"
            />
          }
        />
      </ListGroup>

      {/* ---------- 关于 VANTA ---------- */}
      <ListGroup title="关于 VANTA">
        <ListRow
          icon={<Activity size={15} />}
          title="版本"
          trailing={<span className="font-mono text-callout text-label2">{ver || '0.12.0'}</span>}
        />

        <ListRow
          icon={<FileText size={15} />}
          title="配置文件"
          trailing={
            <span
              className="w-64 truncate text-right font-mono text-footnote text-label3"
              title={settings.settingsPath}
            >
              {settings.settingsPath || '——'}
            </span>
          }
        />

        <ListRow
          icon={<ExternalLink size={15} />}
          title="项目主页"
          onClick={() =>
            void invoke('open_url', { url: 'https://github.com/juba-zhang/vanta-remote' }).catch(() =>
              toast('打开失败', 'error'),
            )
          }
        />

        <ListRow
          icon={<RotateCcw size={15} />}
          title="重读"
          onClick={() => void load().then(() => toast('已重新读取配置', 'ok'))}
        />
      </ListGroup>

      {/* ---------- 隐私与安全 ---------- */}
      <ListGroup title="隐私与安全">
        <div className="flex items-start gap-3 px-4 py-4">
          <span className="grid h-8 w-8 shrink-0 place-items-center rounded-md bg-accentSoft text-accentText">
            <ShieldCheck size={16} />
          </span>
          <p className="min-w-0 flex-1 text-callout leading-relaxed text-label2">
            画面与文件默认点对点直传；验证码只保存在本机。离开电脑时记得关闭被控服务。
          </p>
        </div>
      </ListGroup>
    </div>
  );
}
