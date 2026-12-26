import type { ReactNode } from 'react';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '../../components/ui/tabs';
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
    return (
      <Tabs
        value={discoveryPlatform}
        onValueChange={next => onSelectDiscoveryPlatform(next as MusicPlatform)}
        className="discovery-platform-tabs tw:flex tw:min-h-0 tw:flex-1 tw:flex-col tw:gap-0"
      >
        <TabsList
          className="library-sections discovery-platforms tw:h-auto tw:w-fit tw:max-w-full tw:border-0 tw:shadow-none"
          aria-label="推荐平台"
        >
          {discoveryPlatforms.map(platform => (
            <TabsTrigger
              key={platform}
              value={platform}
              className="library-section tw:justify-center tw:shadow-none"
            >
              {platformNames[platform]}
            </TabsTrigger>
          ))}
        </TabsList>
        <TabsContent
          value={discoveryPlatform}
          className="tw:flex tw:min-h-0 tw:flex-1 tw:flex-col"
        >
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
        </TabsContent>
      </Tabs>
    );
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
