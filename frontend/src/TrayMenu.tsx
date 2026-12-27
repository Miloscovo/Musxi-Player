import { useEffect, useRef, useState } from 'react';
import { native } from './native/client';
import { ContextMenu, ContextMenuTrigger, ContextMenuContent, ContextMenuItem } from './components/ui/context-menu';
import { useDesktopLyrics } from './composables/useDesktopLyrics';
import { useKeyboardNavigationMode } from './composables/useKeyboardNavigationMode';
import { formatUserError } from './lib/formatUserError';
import { subscribeCrossWindowAppearance } from './stores/appearanceStore';

export default function TrayMenu() {
  const trigger = useRef<HTMLDivElement>(null);
  const [error, setError] = useState('');
  const desktop = useDesktopLyrics();
  useKeyboardNavigationMode();
  useEffect(() => {
    const stopAppearance = subscribeCrossWindowAppearance(document, 'tray');
    document.body.classList.add('tray-menu-page');
    trigger.current?.dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true, button: 2, clientX: 0, clientY: 0 }));
    return () => {
      stopAppearance();
      document.body.classList.remove('tray-menu-page');
    };
  }, []);
  async function act(event: Event, action: () => Promise<unknown>) {
    event.preventDefault();
    try { await action(); await native.window.dismissTrayMenu(); }
    catch (e) { setError(formatUserError(e, '托盘操作失败')); }
  }
  return <ContextMenu onOpenChange={open => { if (!open) void native.window.dismissTrayMenu().catch(() => {}); }}>
    <ContextMenuTrigger asChild><div ref={trigger} className="tray-menu-trigger" /></ContextMenuTrigger>
    <ContextMenuContent className="tray-context-menu" collisionPadding={0} onCloseAutoFocus={event => event.preventDefault()}>
      <ContextMenuItem onSelect={event => void act(event, native.window.toggleVisibility)}>显示/隐藏</ContextMenuItem>
      {desktop.state.enabled && <><ContextMenuItem onSelect={event => void act(event, () => native.desktopLyrics.setVisible(!desktop.state.visible))}>
        {desktop.state.visible ? '关闭歌词悬浮组件' : '打开歌词悬浮组件'}</ContextMenuItem>
        <ContextMenuItem disabled={!desktop.state.visible} onSelect={event => void act(event, () => native.desktopLyrics.setLocked(!desktop.state.locked))}>
          {desktop.state.locked ? '解锁歌词悬浮组件' : '锁定歌词悬浮组件'}</ContextMenuItem></>}
      <ContextMenuItem onSelect={event => void act(event, native.window.close)}>退出</ContextMenuItem>
      {error && <div role="alert" className="tray-menu-error">{error}</div>}
    </ContextMenuContent>
  </ContextMenu>;
}
