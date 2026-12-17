import type { ReactNode } from 'react';
import { Button } from '../../components/ui/button';
import type { useLibrary } from '../../composables/useLibrary';
import { platformNames, type BuiltinMusicPlatform as MusicPlatform, type Track } from '../../native/library';
import DiscoveryView, { discoveryPlatforms } from '../DiscoveryView';
import TrackListContainer, { type TrackListContainerProps } from '../library/TrackListContainer';

export interface SearchWorkspaceProps {
  discoveryHome: boolean;
  discoveryPlatform: MusicPlatform;
  onSelectDiscoveryPlatform: (platform: MusicPlatform) => void;
  library: ReturnType<typeof useLibrary>;
  onOpenDiscovery: (list: Track) => void;
  onSignIn: (platform: MusicPlatform) => void;
  menuId: string;
  onMenu: (id: string) => Promise<void>;
  onCloseMenu: (id: string) => void;
  renderPageBody: (children: ReactNode) => ReactNode;
  trackListProps: Omit<TrackListContainerProps, 'view' | 'ariaLabel' | 'isLocal' | 'discoveryDetail' | 'onRetryDiscovery' | 'signIn'>;
}

export default function SearchWorkspace({
  discoveryHome,
  discoveryPlatform,
  onSelectDiscoveryPlatform,
  library,
  onOpenDiscovery,
  onSignIn,
  menuId,
  onMenu,
  onCloseMenu,
  renderPageBody,
  trackListProps,
}: SearchWorkspaceProps) {
  if (discoveryHome) {
    return <>
      <nav className="library-sections discovery-platforms" aria-label="推荐平台">
        {discoveryPlatforms.map(platform => (
          <Button
            key={platform}
            variant="unstyled"
            className="library-section"
            aria-pressed={platform === discoveryPlatform}
            onClick={() => onSelectDiscoveryPlatform(platform)}
          >
            {platformNames[platform]}
          </Button>
        ))}
      </nav>
      {renderPageBody(
        <DiscoveryView
          platform={discoveryPlatform}
          library={library}
          open={onOpenDiscovery}
          signIn={onSignIn}
          menuId={menuId}
          menu={onMenu}
          closeMenu={onCloseMenu}
        />
      )}
    </>;
  }

  return (
    <TrackListContainer
      {...trackListProps}
      view="search"
      ariaLabel="搜索结果"
      isLocal={false}
      discoveryDetail={null}
      signIn={undefined}
    />
  );
}
