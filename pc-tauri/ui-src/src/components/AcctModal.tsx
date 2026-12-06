/* 账号弹窗：登录 / 注册，展示服务器与账号态 */
import { useEffect, useState } from 'react';
import { Globe, KeyRound, UserRound } from 'lucide-react';
import { useStore } from '../lib/store';
import { Button, FieldLabel, Modal } from './ui';

export function AcctModal() {
  const open = useStore((s) => s.acctModalOpen);
  const setOpen = useStore((s) => s.setAcctModal);
  const acct = useStore((s) => s.acct);
  const doLogin = useStore((s) => s.doLogin);
  const toast = useStore((s) => s.toast);

  const [tab, setTab] = useState<'login' | 'register'>('login');
  const [u, setU] = useState('');
  const [p, setP] = useState('');
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    if (open) {
      setTab('login');
      setP('');
      setU(acct?.username || '');
    }
  }, [open, acct?.username]);

  const submit = async () => {
    const username = u.trim();
    if (!username || !p) {
      toast('请填写用户名与密码', 'warn');
      return;
    }
    if (username.length < 2) {
      toast('用户名至少 2 个字符', 'warn');
      return;
    }
    setBusy(true);
    try {
      await doLogin(username, p, tab);
    } catch (e) {
      toast((tab === 'login' ? '登录失败: ' : '注册失败: ') + e, 'error');
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal
      open={open}
      onClose={() => setOpen(false)}
      title={acct?.loggedIn ? `已登录：${acct.username}` : '登录 VANTA 账号'}
      subtitle={
        acct?.loggedIn
          ? '账号用于设备列表同步与远程协助。要切换账号请先在右上角退出。'
          : '登录后即可跨设备管理、响应远程协助邀请。'
      }
      testId="acct-modal"
      width={420}
    >
      {acct?.loggedIn ? (
        <div className="space-y-3">
          <div className="flex items-center justify-between rounded-xl border border-line bg-raised px-3.5 py-3">
            <div>
              <div className="text-[12px] text-ink3">设备识别码</div>
              <div className="mt-0.5 font-mono text-[14px] text-ink">{acct.uid || '——'}</div>
            </div>
            <div className="text-right">
              <div className="text-[12px] text-ink3">节点</div>
              <div className="mt-0.5 max-w-[180px] truncate font-mono text-[11px] text-ink2">
                {acct.apiBase || '本地'}
              </div>
            </div>
          </div>
          <Button variant="primary" size="lg" className="w-full justify-center" onClick={() => setOpen(false)}>
            好的
          </Button>
        </div>
      ) : (
        <div className="space-y-4">
          <div className="grid grid-cols-2 gap-1 rounded-xl bg-raised p-1">
            {(['login', 'register'] as const).map((k) => (
              <button
                key={k}
                onClick={() => setTab(k)}
                className={
                  'h-[32px] rounded-lg text-[12.5px] transition-colors ' +
                  (tab === k ? 'bg-surface font-medium text-ink shadow' : 'text-ink3 hover:text-ink2')
                }
              >
                {k === 'login' ? '登录' : '注册新账号'}
              </button>
            ))}
          </div>

          <div>
            <FieldLabel>用户名</FieldLabel>
            <div className="relative">
              <UserRound size={15} className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-ink3" />
              <input
                value={u}
                onChange={(e) => setU(e.target.value)}
                placeholder="输入用户名"
                autoFocus
                className="h-[38px] w-full rounded-xl border border-line bg-raised pl-9 pr-3 text-[13px] text-ink placeholder:text-ink3 focus:border-brand/60 focus:outline-none"
              />
            </div>
          </div>
          <div>
            <FieldLabel>密码</FieldLabel>
            <div className="relative">
              <KeyRound size={15} className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-ink3" />
              <input
                type="password"
                value={p}
                onChange={(e) => setP(e.target.value)}
                onKeyDown={(e) => e.key === 'Enter' && void submit()}
                placeholder={tab === 'register' ? '至少 6 位' : '输入密码'}
                className="h-[38px] w-full rounded-xl border border-line bg-raised pl-9 pr-3 text-[13px] text-ink placeholder:text-ink3 focus:border-brand/60 focus:outline-none"
              />
            </div>
          </div>
          <div className="flex items-center gap-1.5 text-[11px] text-ink3">
            <Globe size={12} />
            服务端：{acct?.apiBase || '未登录时不可用'}
          </div>
          <Button
            variant="primary"
            size="lg"
            className="w-full justify-center"
            disabled={busy}
            onClick={() => void submit()}
            data-testid="acct-submit"
          >
            {busy ? '请稍候…' : tab === 'login' ? '登录' : '注册并登录'}
          </Button>
        </div>
      )}
    </Modal>
  );
}
