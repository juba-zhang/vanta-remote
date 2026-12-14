/* 账号弹窗：登录 / 注册，展示服务器与账号态
 *
 * v0.14：统一走 <Modal>（材质面），内部只有 FieldLabel + TextInput + Button，
 * 分段切换用 Button 拼装（保持与 ConnectModal 一致的观感），按钮区右对齐。 */
import { useEffect, useState } from 'react';
import { Globe } from 'lucide-react';
import { useStore } from '../lib/store';
import { Button, FieldLabel, Modal, TextInput } from './ui';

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
        <div className="space-y-4">
          <div className="flex items-start justify-between gap-4 rounded-xl bg-fill1 px-4 py-3">
            <div className="min-w-0">
              <div className="text-callout text-label3">设备识别码</div>
              <div className="mt-1 truncate font-mono text-body text-label">{acct.uid || '——'}</div>
            </div>
            <div className="min-w-0 text-right">
              <div className="text-callout text-label3">节点</div>
              <div className="mt-1 w-48 truncate font-mono text-footnote text-label2">
                {acct.apiBase || '本地'}
              </div>
            </div>
          </div>
          <div className="flex justify-end">
            <Button variant="primary" onClick={() => setOpen(false)}>
              好的
            </Button>
          </div>
        </div>
      ) : (
        <div className="space-y-4">
          <div className="grid grid-cols-2 gap-1 rounded-lg bg-fill2 p-1">
            {(
              [
                ['login', '登录'],
                ['register', '注册新账号'],
              ] as const
            ).map(([k, label]) => (
              <Button
                key={k}
                size="sm"
                variant={tab === k ? 'plain' : 'ghost'}
                className={tab === k ? 'bg-fill1 text-label shadow-card' : undefined}
                onClick={() => setTab(k)}
              >
                {label}
              </Button>
            ))}
          </div>

          <div>
            <FieldLabel>用户名</FieldLabel>
            <TextInput
              value={u}
              onChange={(e) => setU(e.target.value)}
              placeholder="输入用户名"
              autoFocus
              aria-label="用户名"
            />
          </div>
          <div>
            <FieldLabel>密码</FieldLabel>
            <TextInput
              type="password"
              value={p}
              onChange={(e) => setP(e.target.value)}
              onKeyDown={(e) => e.key === 'Enter' && void submit()}
              placeholder={tab === 'register' ? '至少 6 位' : '输入密码'}
              aria-label="密码"
            />
          </div>

          <div className="flex items-center gap-1.5 text-footnote text-label3">
            <Globe size={12} />
            服务端：{acct?.apiBase || '未登录时不可用'}
          </div>

          <div className="flex justify-end gap-2">
            <Button
              variant="primary"
              disabled={busy}
              onClick={() => void submit()}
              data-testid="acct-submit"
            >
              {busy ? '请稍候…' : tab === 'login' ? '登录' : '注册并登录'}
            </Button>
          </div>
        </div>
      )}
    </Modal>
  );
}
