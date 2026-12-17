import type { Track } from '../native/library';
import { buildTrackActionMenuVm } from '../viewmodels/trackActionMenuVm';
import type { useLibrary } from '../composables/useLibrary';
import { ContextMenuItem, ContextMenuSub, ContextMenuSubTrigger, ContextMenuSubContent } from '../components/ui/context-menu';

export default function SongMenuActions({ song, library: lib, selected }: {
  song: Track;
  library: Pick<ReturnType<typeof useLibrary>, 'state' | 'error' | 'pending' | 'favorite' | 'add'>;
  selected: boolean;
}) {
  const vm = buildTrackActionMenuVm({ trackId: song.id, state: lib.state, pending: lib.pending, error: lib.error });
  const primaryTarget = vm.favoriteTargets[0];
  const primaryGroup = vm.playlistGroups[0];
  return selected && vm.ready ? <>
    {vm.hasProviders ? <>
      {[false,true].map(liked => {
        const targets = vm.favoriteTargets.filter(target => target.liked === liked);
        return !!targets.length && <ContextMenuSub key={String(liked)}><ContextMenuSubTrigger disabled={vm.busy}>{liked ? '取消收藏' : '收藏到我喜欢'}</ContextMenuSubTrigger>
          <ContextMenuSubContent aria-label={liked ? '选择取消收藏的平台' : '选择收藏平台'}>{targets.map(target =>
            <ContextMenuItem key={target.key} disabled={target.disabled} onSelect={() => void lib.favorite(song.id, !liked, target.platform)}>{target.label}</ContextMenuItem>
          )}</ContextMenuSubContent>
        </ContextMenuSub>;
      })}
      <ContextMenuSub><ContextMenuSubTrigger disabled={vm.busy || !vm.playlistGroups.length}>添加到歌单</ContextMenuSubTrigger>
        <ContextMenuSubContent aria-label="选择歌单平台">{vm.playlistGroups.map(group =>
          <ContextMenuSub key={group.key}><ContextMenuSubTrigger disabled={vm.busy}>{group.label}</ContextMenuSubTrigger>
            <ContextMenuSubContent aria-label={`${group.label}歌单`}>{group.playlists.map(list =>
              <ContextMenuItem key={list.id} disabled={vm.busy} onSelect={() => void lib.add(song.id, list.id, group.platform)}>{list.name}</ContextMenuItem>
            )}</ContextMenuSubContent>
          </ContextMenuSub>
        )}</ContextMenuSubContent>
      </ContextMenuSub>
    </> : <>{vm.showFavorite && primaryTarget &&
      <ContextMenuItem disabled={primaryTarget.disabled} onSelect={() => void lib.favorite(song.id, !primaryTarget.liked, primaryTarget.platform)}>
      {primaryTarget.liked ? '取消收藏' : '收藏到我喜欢'}
    </ContextMenuItem>}
    {vm.showAddToPlaylist &&
      <ContextMenuSub><ContextMenuSubTrigger disabled={vm.busy || !primaryGroup?.playlists.length}>添加到歌单</ContextMenuSubTrigger>
      <ContextMenuSubContent aria-label="选择歌单">{(primaryGroup?.playlists ?? []).map(list =>
        <ContextMenuItem key={list.id} disabled={vm.busy} onSelect={() => void lib.add(song.id, list.id, primaryGroup?.platform)}>{list.name}</ContextMenuItem>
      )}</ContextMenuSubContent>
    </ContextMenuSub>}
    </>}
  </> : <ContextMenuItem disabled>{vm.loadingText}</ContextMenuItem>;
}
