import { useRef, useState } from 'react';
import { Button } from '../ui/button';
import { Dialog, DialogTrigger, DialogContent, DialogTitle, DialogDescription } from '../ui/dialog';
import type { useWindow } from '../../composables/useWindow';

export interface WindowTitleBarProps {
  shell: ReturnType<typeof useWindow>;
  compact: boolean;
}

export default function WindowTitleBar({ shell, compact }: WindowTitleBarProps) {
  const [closeOpen, setCloseOpen] = useState(false);
  const trayButton = useRef<HTMLButtonElement>(null);

  if (!shell.state.enabled || compact) return null;

  return <div className="window-bar">
    <div className="window-buttons">
      <Button variant="unstyled" aria-label="最小化" onClick={shell.minimize}>─</Button>
      <Button variant="unstyled" className="window-maximize" aria-label={shell.state.maximized ? '还原' : '最大化'} onClick={shell.maximize}>
        <svg width="12" height="12" viewBox="0 0 16 16" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="1.4" strokeLinejoin="round">
          {shell.state.maximized ? <><path d="M5 5V2h9v9h-3"/><rect x="2" y="5" width="9" height="9"/></> : <rect x="2.5" y="2.5" width="11" height="11"/>}
        </svg>
      </Button>
      <Dialog open={closeOpen} onOpenChange={setCloseOpen}>
        <DialogTrigger asChild><Button variant="unstyled" className="window-close" aria-label="关闭">×</Button></DialogTrigger>
        <DialogContent onOpenAutoFocus={event => { event.preventDefault(); trayButton.current?.focus(); }}>
          <DialogTitle>是否把 Musxi Player 最小化到托盘？</DialogTitle>
          <DialogDescription>最小化后，歌曲会继续在后台播放。</DialogDescription>
          <div className="close-dialog-actions">
            <Button variant="secondary" onClick={shell.close}>退出</Button>
            <Button variant="ghost" className="close-minimize" ref={trayButton} onClick={async () => { if (await shell.minimizeToTray()) setCloseOpen(false); }}>最小化</Button>
          </div>
        </DialogContent>
      </Dialog>
    </div>
  </div>;
}
