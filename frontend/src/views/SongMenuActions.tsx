import { platformNames, type Track } from '../native/library';
import type { useLibrary } from '../composables/useLibrary';
import { ContextMenuItem, ContextMenuSub, ContextMenuSubTrigger, ContextMenuSubContent } from '../components/ui/context-menu';

export default function SongMenuActions({ song, library: lib, selected }: {
  song: Track;
  library: Pick<ReturnType<typeof useLibrary>, 'state' | 'error' | 'pending' | 'favorite' | 'add'>;
  selected: boolean;
}) {
  const { state, error, pending } = lib;
  const busy = pending || !!state?.busy;
  const external = song.id.startsWith('ext:');
  return selected && state?.menu.id === song.id ? <>
    {state.menu.providers && !external ? <>
      {[false,true].map(liked => {
        const providers=state.menu.providers!.filter(provider=>provider.liked===liked);
        return !!providers.length && <ContextMenuSub key={String(liked)}><ContextMenuSubTrigger disabled={busy}>{liked?'取消收藏':'收藏到我喜欢'}</ContextMenuSubTrigger>
          <ContextMenuSubContent aria-label={liked?'选择取消收藏的平台':'选择收藏平台'}>{providers.map(provider=>
            <ContextMenuItem key={provider.platform} disabled={busy || !provider.canFavorite} onSelect={()=>void lib.favorite(song.id,!liked,provider.platform)}>{platformNames[provider.platform]}</ContextMenuItem>
          )}</ContextMenuSubContent>
        </ContextMenuSub>;
      })}
      <ContextMenuSub><ContextMenuSubTrigger disabled={busy || !state.menu.providers.some(provider=>provider.playlists.length)}>添加到歌单</ContextMenuSubTrigger>
        <ContextMenuSubContent aria-label="选择歌单平台">{state.menu.providers.filter(provider=>provider.playlists.length).map(provider=>
          <ContextMenuSub key={provider.platform}><ContextMenuSubTrigger disabled={busy}>{platformNames[provider.platform]}</ContextMenuSubTrigger>
            <ContextMenuSubContent aria-label={`${platformNames[provider.platform]}歌单`}>{provider.playlists.map(list=>
              <ContextMenuItem key={list.id} disabled={busy} onSelect={()=>void lib.add(song.id,list.id,provider.platform)}>{list.name}</ContextMenuItem>
            )}</ContextMenuSubContent>
          </ContextMenuSub>
        )}</ContextMenuSubContent>
      </ContextMenuSub>
    </> : <>{(!external || state.menu.canFavorite) &&
      <ContextMenuItem disabled={busy || !state.menu.canFavorite} onSelect={() => void lib.favorite(song.id, !state.menu.liked)}>
      {state.menu.liked ? '取消收藏' : '收藏到我喜欢'}
    </ContextMenuItem>}
    {(!external || state.menu.playlists.length > 0) &&
      <ContextMenuSub><ContextMenuSubTrigger disabled={busy || !state.menu.playlists.length}>添加到歌单</ContextMenuSubTrigger>
      <ContextMenuSubContent aria-label="选择歌单">{state.menu.playlists.map(list =>
        <ContextMenuItem key={list.id} disabled={busy} onSelect={() => void lib.add(song.id, list.id)}>{list.name}</ContextMenuItem>
      )}</ContextMenuSubContent>
    </ContextMenuSub>}
    </>}
  </> : <ContextMenuItem disabled>{error || '正在读取歌曲信息…'}</ContextMenuItem>;
}
