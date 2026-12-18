/* 关闭窗口确认：默认不直接退出，先询问是否隐藏到系统托盘。
   由后端 WindowEvent::CloseRequested 拦截后 emit("vanta:close-requested") 打开。 */
import { invoke } from '../lib/tauri';
import { Button, Modal } from './ui';

export function ClosePrompt({ open, onClose }: { open: boolean; onClose: () => void }) {
  const hideToTray = () => {
    void invoke('hide_to_tray')
      .then(() => onClose())
      .catch(() => onClose());
  };
  const quit = () => {
    void invoke('quit_app').catch(() => {});
  };
  return (
    <Modal
      open={open}
      onClose={onClose}
      title="隐藏到系统托盘？"
      subtitle="关闭窗口后 VANTA 会继续在系统托盘中运行，远程会话与被控服务不会中断。需要时点击托盘图标即可重新打开，或从托盘菜单退出。"
      width={400}
      testId="close-prompt"
    >
      <div className="flex flex-col gap-2">
        <Button variant="primary" onClick={hideToTray}>
          隐藏到系统托盘
        </Button>
        <Button variant="danger" onClick={quit}>
          退出程序
        </Button>
        <Button variant="ghost" onClick={onClose}>
          取消
        </Button>
      </div>
    </Modal>
  );
}
