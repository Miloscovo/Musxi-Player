import { PlatformIcon } from '../../components/AccountDialog';
import { ExtensionIcon } from '../../components/ExtensionIcon';
import LiquidGlassSurface from '../../components/LiquidGlassSurface';
import { Button } from '../../components/ui/button';
import { Sidebar, SidebarRail } from '../../components/ui/sidebar';
import { platformNames, safeImage, type BuiltinMusicPlatform as MusicPlatform, type LibraryState } from '../../native/library';
import type { LibraryShellView } from '../../viewmodels/searchVm';

export interface LibrarySidebarProps {
  state: LibraryState | null;
  view: LibraryShellView;
  hasDiscoveryDetail: boolean;
  liquidGlass?: boolean;
  onAccountClick: (platform: MusicPlatform, connected: boolean) => void;
  onSelectDiscovery: () => void;
  onSelectLibrary: () => void;
  onSelectRecent: () => void;
  onSelectExtensions: () => void;
  onSelectSettings: () => void;
}

const SIDEBAR_PLATFORMS: MusicPlatform[] = ['netease', 'qq', 'kugou'];

export default function LibrarySidebar({
  state,
  view,
  hasDiscoveryDetail,
  liquidGlass,
  onAccountClick,
  onSelectDiscovery,
  onSelectLibrary,
  onSelectRecent,
  onSelectExtensions,
  onSelectSettings,
}: LibrarySidebarProps) {
  return <>
    <Sidebar asChild>
      <aside className="sidebar" aria-label="主导航">
        {liquidGlass && <LiquidGlassSurface/>}
        <div className="sidebar-accounts">
          {SIDEBAR_PLATFORMS.map(platform => {
            const entry = state?.accounts?.find(a => a.platform === platform);
            const connected = entry?.connected ?? (platform === 'kugou' && !!state?.connected);
            const avatar = connected ? safeImage(entry?.avatar || (platform === 'kugou' ? state?.avatar || '' : '')) : '';
            const label = platform === 'qq' ? 'QQ音乐' : platformNames[platform];
            return (
              <div className="sidebar-account" key={platform}>
                <PlatformIcon platform={platform}/>
                <strong>{label}</strong>
                <Button
                  variant="unstyled"
                  className="platform-avatar"
                  aria-label={`${label}账号管理`}
                  title={connected ? entry?.user || '已登录' : '未登录'}
                  onClick={() => onAccountClick(platform, connected)}
                >
                  {avatar ? <img src={avatar} alt={`${label}用户头像`}/> : <span aria-hidden="true"/>}
                </Button>
              </div>
            );
          })}
        </div>
        <Button variant="unstyled" className={view === 'search' || hasDiscoveryDetail ? 'selected' : ''} onClick={onSelectDiscovery}>
          <svg className="icon" viewBox="0 0 24 24" aria-hidden="true"><circle cx="10" cy="10" r="6.5" fill="none" stroke="currentColor" strokeWidth="1.8"/><path d="m15 15 6 6" stroke="currentColor" strokeWidth="1.8"/></svg> 发现
        </Button>
        <Button variant="unstyled" className={view === 'library' && !hasDiscoveryDetail ? 'selected' : ''} onClick={onSelectLibrary}>
          <svg className="icon" viewBox="0 0 24 24" aria-hidden="true"><path d="M10 18V5l10-2v13" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinejoin="round"/><circle cx="7" cy="18" r="3" fill="currentColor"/><circle cx="17" cy="16" r="3" fill="currentColor"/></svg> 音乐库
        </Button>
        <Button variant="unstyled" className={view === 'recent' ? 'selected' : ''} aria-pressed={view === 'recent'} onClick={onSelectRecent}>
          <svg className="icon" viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round"><circle cx="12" cy="12" r="9"/><path d="M12 7v5l4 2"/></svg> 最近播放
        </Button>
        <Button variant="unstyled" className={`extensions-nav${view === 'extensions' ? ' selected' : ''}`} aria-label="扩展" aria-pressed={view === 'extensions'} onClick={onSelectExtensions}>
          <ExtensionIcon className="icon"/> 扩展
        </Button>
        <Button variant="unstyled" className={`settings-nav${view === 'settings' ? ' selected' : ''}`} aria-label="设置" onClick={onSelectSettings}>
          <svg className="icon" viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="1.65" strokeLinecap="round" strokeLinejoin="round"><path d="M12.22 2h-.44a2 2 0 0 0-2 2v.18a2 2 0 0 1-1 1.73l-.43.25a2 2 0 0 1-2 0l-.15-.08a2 2 0 0 0-2.73.73l-.22.38a2 2 0 0 0 .73 2.73l.15.09a2 2 0 0 1 1 1.73v.5a2 2 0 0 1-1 1.73l-.15.09a2 2 0 0 0-.73 2.73l.22.38a2 2 0 0 0 2.73.73l.15-.08a2 2 0 0 1 2 0l.43.25a2 2 0 0 1 1 1.73V20a2 2 0 0 0 2 2h.44a2 2 0 0 0 2-2v-.18a2 2 0 0 1 1-1.73l.43-.25a2 2 0 0 1 2 0l.15.08a2 2 0 0 0 2.73-.73l.22-.38a2 2 0 0 0-.73-2.73l-.15-.09a2 2 0 0 1-1-1.73v-.5a2 2 0 0 1 1-1.73l.15-.09a2 2 0 0 0 .73-2.73l-.22-.38a2 2 0 0 0-2.73-.73l-.15.08a2 2 0 0 1-2 0l-.43-.25a2 2 0 0 1-1-1.73V4a2 2 0 0 0-2-2z"/><circle cx="12" cy="12" r="3"/></svg> 设置
        </Button>
      </aside>
    </Sidebar>
    <SidebarRail/>
  </>;
}
