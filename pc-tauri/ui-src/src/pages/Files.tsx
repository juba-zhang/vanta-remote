/* 文件传输：本机 ⇄ 远程 双栏浏览，点对点直传 + 传输队列
 *
 * v0.14 重构要点：
 * 1. 两栏各是一块内容面（Card padded={false}），栏头 40px：标题 + 路径 + 图标按钮；
 *    两栏之间只有 16px 间隙，没有外层边框，也没有卡片套卡片。
 * 2. 行交给 ListRow（内置 52 行高、发丝分隔），目录用 warn 色调图标，文件用中性色。
 * 3. 传输队列保留原文案，数值走 Stat / Badge，进度条 4px。
 * 4. 逻辑与文案（含 disabled 条件、pullFile(r.name) 这类细节）逐字保留。
 */
import {
  ArrowDownToLine,
  ArrowUp,
  ArrowUpFromLine,
  ChevronRight,
  Folder,
  FolderOpen,
  HardDrive,
  RefreshCw,
  Send,
} from 'lucide-react';
import { useStore, fmtBytes } from '../lib/store';
import type { FileRow } from '../lib/types';
import { Badge, Button, Card, Divider, Empty, ListRow, PageHeader, Stat } from '../components/ui';

export function Files() {
  const connected = useStore((s) => s.connected);
  const localPath = useStore((s) => s.localPath);
  const locals = useStore((s) => s.locals);
  const remotePath = useStore((s) => s.remotePath);
  const remotes = useStore((s) => s.remotes);
  const transfer = useStore((s) => s.transfer);
  const refreshLocalList = useStore((s) => s.refreshLocalList);
  const goLocalParent = useStore((s) => s.goLocalParent);
  const refreshRemoteList = useStore((s) => s.refreshRemoteList);
  const goRemoteParent = useStore((s) => s.goRemoteParent);
  const pushFile = useStore((s) => s.pushFile);
  const pullFile = useStore((s) => s.pullFile);

  const rowAction = (r: FileRow, side: 'local' | 'remote') => {
    if (r.dir) {
      return (
        <Button
          size="sm"
          variant="ghost"
          onClick={() => void (side === 'local' ? refreshLocalList(r.path) : refreshRemoteList(r.path))}
        >
          <ChevronRight size={12} /> 打开
        </Button>
      );
    }
    if (side === 'local') {
      return (
        <Button size="sm" variant="glass" disabled={!connected} onClick={() => void pushFile(r.path)}>
          <Send size={12} /> 发送
        </Button>
      );
    }
    return (
      <Button size="sm" variant="glass" onClick={() => pullFile(r.name)}>
        <ArrowDownToLine size={12} /> 下载
      </Button>
    );
  };

  const rows = (list: FileRow[], side: 'local' | 'remote') => (
    <div>
      {list.map((r) => (
        <ListRow
          key={r.path || r.name}
          className="border-b border-sep last:border-0"
          icon={r.dir ? <Folder size={15} /> : <HardDrive size={15} />}
          iconTone={r.dir ? 'warn' : 'neutral'}
          title={r.name}
          subtitle={r.dir ? '文件夹' : fmtBytes(r.size)}
          trailing={rowAction(r, side)}
        />
      ))}
    </div>
  );

  return (
    <div className="flex min-h-0 flex-col">
      <PageHeader
        title="文件传输"
        subtitle="两栏各自浏览：左栏本机、右栏远端。点「发送」或「下载」即在两台设备之间点对点直传。"
        actions={
          <Button
            size="sm"
            variant="glass"
            onClick={() => {
              void refreshLocalList();
              void refreshRemoteList();
            }}
          >
            <RefreshCw size={13} /> 全部刷新
          </Button>
        }
      />

      {/* ---------- 双栏：16px 间隙，两栏各自是内容面 ---------- */}
      <div className="grid min-h-96 grid-cols-2 items-stretch gap-4">
        {/* 本机 */}
        <Card padded={false} className="flex min-h-0 flex-col overflow-hidden">
          <PaneHeader
            title="本机文件"
            path={localPath || '（正在读取…）'}
            upDisabled={!localPath}
            onUp={goLocalParent}
            onRefresh={() => void refreshLocalList()}
          />
          <div className="min-h-0 flex-1 overflow-y-auto">
            {locals.length === 0 ? (
              <Empty icon={<FolderOpen size={22} />} title="这里没有文件" hint="换个目录看看，或点击刷新" />
            ) : (
              rows(locals, 'local')
            )}
          </div>
        </Card>

        {/* 远程 */}
        <Card padded={false} className="flex min-h-0 flex-col overflow-hidden">
          <PaneHeader
            title="远程设备"
            path={remotePath || '/'}
            upDisabled={!connected}
            onUp={goRemoteParent}
            onRefresh={() => void refreshRemoteList()}
          />
          {!connected ? (
            <p className="shrink-0 border-b border-sep px-4 py-2 text-footnote text-label3">
              连接远程设备后才能浏览对方文件
            </p>
          ) : null}
          <div className="min-h-0 flex-1 overflow-y-auto">
            {!connected ? (
              <Empty
                icon={<HardDrive size={22} />}
                title="未连接远程设备"
                hint="先在「设备」页或「远程协助」页建立连接"
              />
            ) : remotes.length === 0 ? (
              <Empty icon={<FolderOpen size={22} />} title="目录为空或尚未返回" hint="点击刷新重新拉取列表" />
            ) : (
              rows(remotes, 'remote')
            )}
          </div>
        </Card>
      </div>

      {/* ---------- 传输队列 ---------- */}
      <Card padded={false} className="mt-6 shrink-0">
        <div className="flex items-center gap-4 px-5 py-4">
          <span className="grid h-10 w-10 shrink-0 place-items-center rounded-lg bg-accentSoft text-accentText">
            <ArrowUpFromLine size={16} />
          </span>
          <div className="min-w-0 flex-1">
            <div className="flex items-center gap-2">
              <span className="truncate text-body font-medium text-label">{transfer.status}</span>
              {transfer.pct > 0 ? <Badge tone="accent">{transfer.pct}%</Badge> : null}
            </div>
            <div className="mt-2 h-1 overflow-hidden rounded-full bg-fill1">
              <div
                className="h-full rounded-full bg-accent transition-[width] duration-base ease-standard"
                style={{ width: `${Math.max(transfer.pct, 0)}%` }}
              />
            </div>
          </div>
          <Stat className="shrink-0 text-right" label="速度" value={transfer.speed} />
        </div>
        <Divider />
        <p className="px-5 py-3 text-footnote leading-relaxed text-label3">
          文件在两台设备之间直接传输，不经过任何中转服务器；下载的文件保存在「下载 / VANTA」目录。
        </p>
      </Card>
    </div>
  );
}

/* 栏头：40px，标题 + 路径条 + 上一级 / 刷新 */
function PaneHeader({
  title,
  path,
  onUp,
  onRefresh,
  upDisabled,
}: {
  title: string;
  path: string;
  onUp: () => void;
  onRefresh: () => void;
  upDisabled?: boolean;
}) {
  return (
    <div className="flex h-10 shrink-0 items-center gap-2 border-b border-sep px-4">
      <span className="shrink-0 text-body font-medium text-label">{title}</span>
      <span className="flex h-7 min-w-0 flex-1 items-center rounded-md bg-fill1 px-2 font-mono text-callout text-label3">
        <span className="truncate">{path}</span>
      </span>
      <div className="flex shrink-0 items-center gap-1">
        <IconButton label="上一级" onClick={onUp} disabled={upDisabled}>
          <ArrowUp size={14} />
        </IconButton>
        <IconButton label="刷新" onClick={onRefresh}>
          <RefreshCw size={14} />
        </IconButton>
      </div>
    </div>
  );
}

function IconButton({
  label,
  onClick,
  disabled,
  children,
}: {
  label: string;
  onClick: () => void;
  disabled?: boolean;
  children: React.ReactNode;
}) {
  return (
    <button
      type="button"
      title={label}
      aria-label={label}
      onClick={onClick}
      disabled={disabled}
      className="grid h-7 w-7 shrink-0 place-items-center rounded-md text-label3 transition-colors duration-fast hover:bg-fill2 hover:text-label disabled:pointer-events-none disabled:opacity-30 no-drag"
    >
      {children}
    </button>
  );
}
