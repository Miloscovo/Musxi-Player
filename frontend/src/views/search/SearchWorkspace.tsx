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
          className="library-sections discovery-platforms tw:grid tw:h-auto tw:w-full tw:rounded-none tw:border-0 tw:bg-transparent tw:p-0"
          aria-label="推荐平台"
        >
          {discoveryPlatforms.map(platform => (
            <TabsTrigger
              key={platform}
              value={platform}
              className="library-section tw:justify-center tw:rounded-[14px] tw:border tw:border-solid tw:border-[var(--line)] tw:bg-[var(--surface)] tw:px-5 tw:py-0 tw:text-[17px] tw:font-medium tw:text-[var(--ink)] tw:shadow-none tw:hover:bg-[var(--hover-surface)] tw:data-[state=active]:border-[var(--accent)] tw:data-[state=active]:bg-[var(--accent-soft)] tw:data-[state=active]:font-semibold tw:data-[state=active]:text-[var(--accent-text)] tw:data-[state=active]:shadow-none"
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
