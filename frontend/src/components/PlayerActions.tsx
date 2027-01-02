import { useEffect, useRef, useState, type ReactNode } from 'react';
import type { useLibrary } from '../composables/useLibrary';
import type { PlaybackOrder } from '../native/library';
import { buildTrackActionMenuVm } from '../viewmodels/trackActionMenuVm';
import { Button } from './ui/button';
import PlayerControl from './PlayerControl';
import { Popover, PopoverTrigger, PopoverContent } from './ui/popover';

const orders: { id: PlaybackOrder; name: string; path: string }[] = [
  { id: 'sequential', name: '顺序播放', path: 'M4 6h13m-3-3 3 3-3 3M20 18H7m3-3-3 3 3 3' },
  { id: 'random', name: '随机播放', path: 'M3 5h3l12 14h3m-3-3 3 3-3 3M3 19h3l4-5m4-4 4-5h3m-3-3 3 3-3 3' },
  { id: 'repeat-one', name: '单曲循环', path: 'M17 3l3 3-3 3M20 6H7a3 3 0 0 0-3 3v2M7 21l-3-3 3-3M4 18h13a3 3 0 0 0 3-3v-2M11 10l1.5-1v6' },
];

export default function PlayerActions({ library, currentId, onNotice, popoverSide = 'top', children }: {
  library: ReturnType<typeof useLibrary>; currentId: string; onNotice: (text: string) => void; popoverSide?: 'top' | 'bottom'; children: ReactNode;
}) {
  const [addOpen, setAddOpen] = useState(false);
  const [orderOpen, setOrderOpen] = useState(false);
  const [qualityOpen, setQualityOpen] = useState(false);
  const [favoriteOpen, setFavoriteOpen] = useState(false);
  const [heartPop, setHeartPop] = useState(false);
  const prevLikedRef = useRef(false);
  const fetched = useRef({ track: '', update: '' });

const state = library.state;
  const vm = buildTrackActionMenuVm({ trackId: currentId, state, pending: library.pending, error: library.error });
  const update = state?.operation.kind === 'song_update' && state.operation.status === 'completed' ? state.operation.id : '';
  useEffect(() => {
    if (!currentId || vm.isLocal || !state || (!vm.isExternal && !state.connected) || state.busy || library.pending
      || (fetched.current.track === currentId && (!update || fetched.current.update === update))) return;
    fetched.current = { track: currentId, update };
    void library.menu(currentId);
  }, [currentId, vm.isExternal, vm.isLocal, update, state, library.pending, library.menu]);

  useEffect(() => {
    setFavoriteOpen(false);
    prevLikedRef.current = false;
    setHeartPop(false);
  }, [currentId]);

  useEffect(() => {
    if (vm.liked && !prevLikedRef.current && vm.ready) {
      setHeartPop(true);
      const timer = window.setTimeout(() => setHeartPop(false), 360);
      prevLikedRef.current = vm.liked;
      return () => window.clearTimeout(timer);
    }
    prevLikedRef.current = vm.liked;
  }, [vm.liked, vm.ready]);

  const order = orders.find(item => item.id === state?.playbackOrder) || orders[0];

  function localNotice() { onNotice('本地歌曲无法收藏和添加到歌单'); }
  return <div className="play-controls">
    {vm.showFavorite && <Popover open={favoriteOpen} onOpenChange={setFavoriteOpen}>
    <PopoverTrigger asChild><PlayerControl variant="unstyled" aria-label={vm.liked ? '取消收藏当前歌曲' : '收藏当前歌曲'}
      aria-pressed={vm.liked} disabled={vm.unavailable} className="player-favorite" data-pop={heartPop ? 'true' : undefined}
      onClick={event => { if (vm.isLocal) { event.preventDefault(); localNotice(); } else void library.menu(currentId); }}>
      <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 20S3 14.5 3 8.5a4.5 4.5 0 0 1 9-1 4.5 4.5 0 0 1 9 1C21 14.5 12 20 12 20Z"/></svg>
    </PlayerControl></PopoverTrigger>
    <PopoverContent side={popoverSide} sideOffset={16} className="player-action-menu" aria-label="收藏平台">
      {vm.ready ? vm.favoriteTargets.map(target => <Button key={target.key} variant="unstyled" aria-pressed={target.liked} disabled={target.disabled}
        onClick={() => { void library.favorite(currentId, !target.liked, target.platform); setFavoriteOpen(false); }}>
        {target.label}
      </Button>) : <span>正在获取收藏状态…</span>}

</PopoverContent>
    </Popover>}
    {vm.showAddToPlaylist && <Popover open={addOpen} onOpenChange={setAddOpen}>
      <PopoverTrigger asChild><PlayerControl variant="unstyled" aria-label="添加当前歌曲到歌单" disabled={vm.unavailable}
        onClick={event => { if (vm.isLocal) { event.preventDefault(); localNotice(); } else void library.menu(currentId); }}>
        <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M3 5h12M3 10h12M3 15h7M17 12v9m-4-4.5h8"/></svg>
      </PlayerControl></PopoverTrigger>
      <PopoverContent side={popoverSide} sideOffset={16} className="player-action-menu" aria-label="添加到歌单">
        <strong>添加到歌单</strong>
        {vm.ready && vm.playlistGroups.flatMap(group => group.playlists.map(list => <Button key={`${group.key}:${list.id}`} variant="unstyled" disabled={library.pending}
          onClick={() => { void library.add(currentId, list.id, group.platform); setAddOpen(false); }}>{list.name}</Button>))}
        {(!vm.ready || !vm.playlistGroups.length) && <span>{vm.ready ? '暂无可添加的歌单' : '正在获取歌单…'}</span>}
      </PopoverContent>
    </Popover>}
    <span className="transport-group">{children}</span>
    <Popover open={orderOpen} onOpenChange={setOrderOpen}>
      <PopoverTrigger asChild><PlayerControl variant="unstyled" aria-label={`播放顺序：${order.name}`} title={order.name}>
        <svg viewBox="-4 -4 32 32" aria-hidden="true"><path d={order.path}/></svg>
      </PlayerControl></PopoverTrigger>
      <PopoverContent side={popoverSide} sideOffset={16} className="player-action-menu" aria-label="播放顺序">
        {orders.map(item => <Button key={item.id} variant="unstyled" aria-pressed={order.id === item.id} disabled={library.pending}
          onClick={() => { void library.setPlaybackOrder(item.id); setOrderOpen(false); }}>
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d={item.path}/></svg>{item.name}
        </Button>)}
      </PopoverContent>
    </Popover>
    <Popover open={qualityOpen} onOpenChange={setQualityOpen}>
      <PopoverTrigger asChild><PlayerControl variant="unstyled" aria-label="音质选择" title="音质选择" disabled={vm.unavailable}
        onClick={() => { if (!vm.isLocal) void library.qualities(currentId); }}>
        <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 14v-3a7 7 0 0 1 14 0v3M5 12H4v7h3v-7H5Zm14 0h1v7h-3v-7h2Z"/></svg>
      </PlayerControl></PopoverTrigger>
      <PopoverContent side={popoverSide} sideOffset={16} className="player-action-menu" aria-label="音质选择">
        <strong>音质选择</strong>
        {vm.qualities.options.length ? vm.qualities.options.map(option =>

            <Button key={option.id} variant="unstyled" aria-pressed={option.selected} disabled={option.disabled}
              onClick={() => { if (option.id !== 'original') void library.setQuality(currentId, option.id); setQualityOpen(false); }}>{option.name}</Button>) :
            <span>{vm.qualities.emptyText}</span>}
      </PopoverContent>
    </Popover>
  </div>;
}
