/* 总览页 —— 0.13.0 Apple 语义重构的参考实现
 *
 * 重构要点（其他页照这个来）：
 * 1. 一个页面只有一个大标题（PageHeader 22px），页内分区用 SectionTitle（15px）。
 * 2. 不再「卡片里套小卡」：本机身份用一块内容面 + Divider 分栏；
 *    列表用 ListGroup + ListRow（行间发丝线），不是每行一张圆角卡。
 * 3. 删掉装饰性光斑（原来的 bg-brand/20 blur-[70px]）——Apple 不靠发光堆层次。
 * 4. 一屏着色主操作只有 1 个（发起连接）；其余是次级/幽灵。
 * 5. 字号只用六档，元信息最低到 footnote(11px)，不再有 10.5/11.5/12.5。
 */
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
import {
  Badge,
  Button,
  Card,
  Divider,
  Dot,
  Empty,
  Kbd,
  ListGroup,
  ListRow,
  PageHeader,
  SectionTitle,
  Stat,
  Switch,
} from '../components/ui';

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
    <div className="mx-auto w-full max-w-[1120px]">
      <PageHeader
        title="总览"
        subtitle={
          acct?.loggedIn
            ? `已登录 ${acct.username} · 跨设备同步中，局域网优先、失败自动走中继。`
            : '本地模式：仍可作为控制端直连，只要对方把识别码与验证码告诉你。'
        }
        actions={
          <>
            <Button variant="glass" onClick={() => void invite()}>
              <Share2 size={14} /> 复制邀请
            </Button>
            <Button variant="primary" onClick={() => setConnectModal(true)}>
              <Monitor size={15} /> 发起连接
            </Button>
          </>
        }
      />

      {/* ---------- 本机身份：一块内容面，三栏 + 发丝线分隔 ---------- */}
      <Card padded={false} className="mb-6">
        <div className="flex flex-wrap items-center gap-x-6 gap-y-3 px-5 pb-4 pt-5">
          <div className="min-w-0 flex-1">
            <div className="flex items-center gap-2 text-footnote font-medium uppercase tracking-[0.08em] text-label3">
              <Sparkles size={12} className="text-accent" />
              本机 · 控制端
            </div>
            <div className="mt-1.5 flex items-baseline gap-2">
              <span className="truncate text-large-title font-semibold text-label">{host?.device || '本机'}</span>
              <Dot tone={host?.running ? 'ok' : 'idle'} pulse={!!host?.running} />
            </div>
            <div className="mt-1 flex items-center gap-2 text-callout text-label3">
              <span className="truncate font-mono">{myId || '未登录，本地模式下无识别码'}</span>
              {myId ? (
                <button
                  type="button"
                  onClick={() => void copy(myId, '识别码')}
                  className="no-drag rounded-xs p-0.5 text-label3 transition-colors hover:text-label"
                  aria-label="复制识别码"
                >
                  <Copy size={12} />
                </button>
              ) : null}
            </div>
          </div>
          <div className="flex items-center gap-2">
            {host?.running ? <Badge tone="ok">可被远程控制</Badge> : <Badge>未被控</Badge>}
            {connected ? <Badge tone="accent">会话进行中</Badge> : null}
          </div>
        </div>

        <Divider />

        <div className="grid grid-cols-3 divide-x divide-sep">
          <div className="px-5 py-4">
            <div className="flex items-center gap-1.5 text-footnote text-label3">
              <QrCode size={12} /> 连接验证码
            </div>
            <div className="mt-1 flex items-baseline gap-2">
              <span className="tnum font-mono text-title tracking-[0.18em] text-label">
                {host?.running ? pin : '······'}
              </span>
              <button
                type="button"
                onClick={() => void regenerateCode()}
                className="no-drag rounded-xs p-0.5 text-label3 transition-colors hover:text-label"
                title="刷新验证码"
                aria-label="刷新验证码"
              >
                <RefreshCw size={12} />
              </button>
            </div>
          </div>
          <div className="px-5 py-4">
            <div className="flex items-center gap-1.5 text-footnote text-label3">
              <Power size={12} /> 被控服务
            </div>
            <div className="mt-1 flex items-center justify-between gap-2">
              <span className={cls('text-body font-medium', host?.running ? 'text-ok' : 'text-label3')}>
                {host?.running ? '运行中' : '已停止'}
              </span>
              <Switch
                checked={!!host?.running}
                onChange={() => void toggleHostService()}
                testId="dash-host-switch"
                label="被控服务开关"
              />
            </div>
          </div>
          <div className="px-5 py-4">
            <div className="flex items-center gap-1.5 text-footnote text-label3">
              <Activity size={12} /> 实时会话
            </div>
            <Stat
              className="mt-1"
              label=""
              value={connected ? fps || '—' : '空闲'}
              unit={connected ? 'fps' : undefined}
              tone={connected ? 'ok' : 'default'}
            />
          </div>
        </div>
      </Card>

      {/* ---------- 两列：在线设备 / 账号与快捷 ---------- */}
      <div className="grid grid-cols-12 items-start gap-6">
        <div className="col-span-8 space-y-6">
          <Card padded={false}>
            <div className="flex items-start justify-between gap-3 px-5 pb-3 pt-5">
              <SectionTitle title="在线设备" hint="点击直接建立会话；同一局域网走直连，否则走中继。" />
              <Button size="sm" variant="ghost" onClick={() => switchPage('devices')}>
                全部设备 <ArrowRight size={13} />
              </Button>
            </div>
            {onlineDevices.length === 0 ? (
              <Empty
                icon={<Smartphone size={22} />}
                title="暂无在线设备"
                hint="让目标设备打开 VANTA 并登录同一账号，或直接把识别码与验证码发给你。"
              />
            ) : (
              <div className="divide-y divide-sep border-t border-sep">
                {onlineDevices.slice(0, 5).map((d) => (
                  <ListRow
                    key={d.id}
                    icon={/mac|win/i.test(d.os) ? <Monitor size={15} /> : <Smartphone size={15} />}
                    title={d.name}
                    subtitle={pings[d.id] != null ? `延时 ${pings[d.id]} ms` : d.lanIps || d.os || '在线'}
                    trailing={<ArrowUpRight size={14} />}
                    onClick={() => {
                      switchPage('workspace');
                      void useStore.getState().connectToDevice(d.name, d.id, d.verify, d.id);
                    }}
                  />
                ))}
              </div>
            )}
          </Card>

          <Card padded={false}>
            <div className="px-5 pb-3 pt-5">
              <SectionTitle
                title="活动日志"
                hint="最近 60 条 · 连接、传输、被控事件"
                right={
                  <span className="flex items-center gap-1.5 text-footnote text-label3">
                    <Clock3 size={12} /> 实时
                  </span>
                }
              />
            </div>
            {logs.length === 0 ? (
              <p className="border-t border-sep px-5 py-6 text-center text-callout text-label3">
                还没有活动记录
              </p>
            ) : (
              <div className="border-t border-sep">
                {logs.slice(0, 6).map((l) => (
                  <div
                    key={l.id}
                    className="flex min-h-[32px] items-center gap-3 px-5 py-1.5 transition-colors hover:bg-fill1"
                  >
                    <span className="tnum shrink-0 font-mono text-footnote text-label3">{l.at}</span>
                    <span className="h-[5px] w-[5px] shrink-0 rounded-full bg-accent/70" aria-hidden="true" />
                    <span className="truncate text-callout text-label2">{l.text}</span>
                  </div>
                ))}
              </div>
            )}
          </Card>
        </div>

        <div className="col-span-4 space-y-6">
          <Card>
            <SectionTitle
              title="账号与配额"
              hint={acct?.loggedIn ? '跨设备同步正常' : '登录后可跨设备管理'}
              right={
                <span className={cls('flex items-center gap-1.5 text-footnote', acct?.loggedIn ? 'text-ok' : 'text-label3')}>
                  <Dot tone={acct?.loggedIn ? 'ok' : 'idle'} pulse={!!acct?.loggedIn} />
                  {acct?.loggedIn ? '在线' : '离线'}
                </span>
              }
            />
            <div className="mt-4 flex items-center gap-3">
              <span className="grid h-10 w-10 place-items-center rounded-lg bg-fill2 text-headline font-semibold text-label2">
                {(acct?.username || '?').slice(0, 1).toUpperCase()}
              </span>
              <div className="min-w-0">
                <div className="truncate text-body font-semibold text-label">
                  {acct?.loggedIn ? acct.username : '未登录'}
                </div>
                <div className="truncate font-mono text-footnote text-label3">{acct?.uid || 'UID ——'}</div>
              </div>
            </div>
            <Divider className="my-4" />
            <div className="grid grid-cols-2 gap-4">
              <Stat label="在线设备" value={`${onlineDevices.length}`} unit={`/ ${devices.length}`} />
              <Stat label="剩余时长" value={hhmmss(acct?.remainSecs)} />
            </div>
            <div className="mt-4">
              {acct?.loggedIn ? (
                <div className="flex gap-2">
                  <Button variant="glass" className="flex-1" onClick={() => switchPage('devices')}>
                    设备管理
                  </Button>
                  <Button variant="ghost" className="flex-1" onClick={() => void refreshDevices()}>
                    <RefreshCw size={13} /> 同步
                  </Button>
                </div>
              ) : (
                <Button
                  variant="primary"
                  className="w-full"
                  onClick={() => useStore.getState().setAcctModal(true)}
                >
                  登录账号
                </Button>
              )}
            </div>
          </Card>

          <ListGroup title="快捷操作" footer="按 ⌘K 可随时打开命令面板。">
            <ListRow icon={<Monitor size={15} />} title="发起远程连接" subtitle="局域网优先" onClick={() => setConnectModal(true)} />
            <ListRow icon={<Share2 size={15} />} title="远程协助好友" subtitle="分享识别码与验证码" onClick={() => switchPage('assist')} />
            <ListRow icon={<Download size={15} />} title="传输文件" subtitle="点对点直传" onClick={() => switchPage('files')} />
            <ListRow icon={<Gauge size={15} />} title="画质与热键" subtitle="调整体验设置" onClick={() => switchPage('settings')} />
            <ListRow
              icon={<Sparkles size={15} />}
              title="命令面板"
              trailing={<Kbd>⌘K</Kbd>}
              onClick={() => setPalette(true)}
            />
          </ListGroup>

          {!connected && !acct?.loggedIn ? (
            <p className="flex items-start gap-2 rounded-lg bg-fill1 px-3 py-2.5 text-footnote leading-relaxed text-label3">
              <Wifi size={13} className="mt-0.5 shrink-0" />
              本地模式下仍可作为控制端直连——只要对方告诉过你识别码与验证码。
            </p>
          ) : null}
        </div>
      </div>
    </div>
  );
}
