/* 文件传输：本地 ⇄ 远程 双栏浏览，点对点直传 + 传输队列 */
import { ArrowDownToLine, ArrowUpFromLine, ArrowUp, ChevronRight, Folder, FolderOpen, HardDrive, RefreshCw, Send } from 'lucide-react';
import { useStore, fmtBytes } from '../lib/store';
import { cls } from '../lib/utils';
import type { FileRow } from '../lib/types';
import { Button, Card, Empty, SectionTitle } from '../components/ui';

function Row({
  row,
  action,
}: {
  row: FileRow;
  action: React.ReactNode;
}) {
  return (
    <div className="group flex items-center gap-3 border-b border-line/50 px-3 py-2 last:border-0 hover:bg-raised/50">
      <span className={cls('grid h-7 w-7 shrink-0 place-items-center rounded-md', row.dir ? 'text-[#f5b93f]' : 'text-ink3')}>
        {row.dir ? <Folder size={15} /> : <HardDrive size={15} />}
      </span>
      <div className="min-w-0 flex-1">
        <div className="truncate text-[12.5px] text-ink">{row.name}</div>
        <div className="text-[10.5px] text-ink3">{row.dir ? '文件夹' : fmtBytes(row.size)}</div>
      </div>
      <div className="shrink-0 opacity-60 transition-opacity group-hover:opacity-100">{action}</div>
    </div>
  );
}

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

  return (
    <div className="flex h-full flex-col gap-4">
      <div className="grid min-h-0 flex-1 grid-cols-2 gap-4">
        {/* 本地 */}
        <Card padded={false} className="flex min-h-0 flex-col overflow-hidden">
          <div className="border-b border-line px-4 py-3">
            <SectionTitle
              title="本机文件"
              right={
                <Button size="sm" variant="ghost" onClick={() => void refreshLocalList()}>
                  <RefreshCw size={12} /> 刷新
                </Button>
              }
            />
            <div className="mt-2 flex items-center gap-1.5">
              <button
                onClick={goLocalParent}
                disabled={!localPath}
                className="grid h-7 w-7 place-items-center rounded-md text-ink3 hover:bg-raised hover:text-ink disabled:opacity-30"
                title="上一级"
              >
                <ArrowUp size={14} />
              </button>
              <div className="flex h-7 min-w-0 flex-1 items-center rounded-md border border-line bg-raised px-2 font-mono text-[11px] text-ink3">
                <span className="truncate">{localPath || '（正在读取…）'}</span>
              </div>
            </div>
          </div>
          <div className="min-h-0 flex-1 overflow-y-auto">
            {locals.length === 0 ? (
              <Empty icon={<FolderOpen size={22} />} title="这里没有文件" hint="换个目录看看，或点击刷新" />
            ) : (
              locals.map((r) => (
                <Row
                  key={r.path || r.name}
                  row={r}
                  action={
                    r.dir ? (
                      <Button size="sm" variant="ghost" onClick={() => void refreshLocalList(r.path)}>
                        打开
                      </Button>
                    ) : (
                      <Button size="sm" variant="glass" disabled={!connected} onClick={() => void pushFile(r.path)}>
                        <Send size={12} /> 发送
                      </Button>
                    )
                  }
                />
              ))
            )}
          </div>
        </Card>

        {/* 远程 */}
        <Card padded={false} className="flex min-h-0 flex-col overflow-hidden">
          <div className="border-b border-line px-4 py-3">
            <SectionTitle
              title="远程设备"
              hint={connected ? undefined : '连接远程设备后才能浏览对方文件'}
              right={
                <Button size="sm" variant="ghost" disabled={!connected} onClick={() => void refreshRemoteList()}>
                  <RefreshCw size={12} /> 刷新
                </Button>
              }
            />
            <div className="mt-2 flex items-center gap-1.5">
              <button
                onClick={goRemoteParent}
                disabled={!connected}
                className="grid h-7 w-7 place-items-center rounded-md text-ink3 hover:bg-raised hover:text-ink disabled:opacity-30"
                title="上一级"
              >
                <ArrowUp size={14} />
              </button>
              <div className="flex h-7 min-w-0 flex-1 items-center rounded-md border border-line bg-raised px-2 font-mono text-[11px] text-ink3">
                <span className="truncate">{remotePath || '/'}</span>
              </div>
            </div>
          </div>
          <div className="min-h-0 flex-1 overflow-y-auto">
            {!connected ? (
              <Empty icon={<HardDrive size={22} />} title="未连接远程设备" hint="先在「设备」页或「远程协助」页建立连接" />
            ) : remotes.length === 0 ? (
              <Empty icon={<FolderOpen size={22} />} title="目录为空或尚未返回" hint="点击刷新重新拉取列表" />
            ) : (
              remotes.map((r) => (
                <Row
                  key={r.path || r.name}
                  row={r}
                  action={
                    r.dir ? (
                      <Button size="sm" variant="ghost" onClick={() => void refreshRemoteList(r.path)}>
                        <ChevronRight size={12} /> 打开
                      </Button>
                    ) : (
                      <Button size="sm" variant="glass" onClick={() => pullFile(r.name)}>
                        <ArrowDownToLine size={12} /> 下载
                      </Button>
                    )
                  }
                />
              ))
            )}
          </div>
        </Card>
      </div>

      {/* 传输队列 */}
      <Card className="shrink-0 p-4">
        <div className="flex items-center gap-3">
          <span className="grid h-9 w-9 place-items-center rounded-lg bg-brand/15 text-brand">
            <ArrowUpFromLine size={16} />
          </span>
          <div className="min-w-0 flex-1">
            <div className="flex items-center gap-2">
              <span className="truncate text-[12.5px] font-medium text-ink">{transfer.status}</span>
              {transfer.pct > 0 ? (
                <span className="tnum rounded-full bg-raised px-1.5 text-[10.5px] text-ink2">{transfer.pct}%</span>
              ) : null}
            </div>
            <div className="mt-1.5 h-[4px] overflow-hidden rounded-full bg-raised">
              <div
                className="h-full rounded-full bg-brand transition-[width] duration-300"
                style={{ width: `${Math.max(transfer.pct, 0)}%` }}
              />
            </div>
          </div>
          <div className="shrink-0 text-right">
            <div className="text-[10.5px] text-ink3">速度</div>
            <div className="tnum text-[12px] text-ink2">{transfer.speed}</div>
          </div>
        </div>
        <p className="mt-2 text-[10.5px] text-ink3">
          文件在两台设备之间直接传输，不经过任何中转服务器；下载的文件保存在「下载 / VANTA」目录。
        </p>
      </Card>
    </div>
  );
}
