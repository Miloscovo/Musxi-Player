import { native } from './client';
import type { LibraryState } from './library';
import type { CefTransport } from './transport';
import { request } from './transport';
import type { PlayerEvent } from './events';
import { createElement, type ComponentProps } from 'react';
import { useShortcuts } from '../composables/useShortcuts';
import { useFullscreenAppOverlay } from '../composables/useFullscreenAppOverlay';
import { useDynamicWallpaper } from '../composables/useDynamicWallpaper';
import { createRoot } from 'react-dom/client';
import LibraryView from '../views/LibraryView';
import MessageAlerts from '../components/MessageAlerts';
import QueuePanel from '../components/QueuePanel';
import PlayerActions from '../components/PlayerActions';
import { AccountDialog } from '../components/AccountDialog';
import type { useLibrary } from '../composables/useLibrary';
import { verifyDesktopWindow } from './desktopSmoke';
import { observeLyricDragRegions } from '../composables/lyrics';
import { LYRICS_CENTERED_FALLBACK_BREAKPOINT } from '../composables/lyricsLayout';
import { ambientBackgroundKey } from '../composables/ambientBackground';
import { playerLayoutKey } from '../composables/playerLayout';
import { verifyUpdatesUI } from './updatesSmoke';
import { verifyWallpaperUI } from './wallpaperSmoke';
import { verifyDynamicWallpaperUI } from './dynamicWallpaperSmoke';
import { shortcutActions } from './shortcuts';
import { rememberTrackLoadingCount } from '../lib/playlistLoadingCounts';
import { PlaylistPages } from '../composables/playlistPages';

function SmokeLibraryView(props: Omit<ComponentProps<typeof LibraryView>, 'shortcuts' | 'overlay' | 'dynamicWallpaper'>) {
  const overlay = useFullscreenAppOverlay();
  const shortcuts = useShortcuts(overlay.state.enabled);
  const dynamicWallpaper = useDynamicWallpaper();
  return createElement(LibraryView, { ...props, shortcuts, overlay, dynamicWallpaper });
}

async function waitFor(check: () => boolean, message = 'Event/UI update timed out') {
  const end = Date.now() + 3000;
  while (!check()) {
    if (Date.now() > end) throw new Error(message);
    await new Promise(resolve => setTimeout(resolve, 20));
  }
}

function canHitCenter(control: HTMLElement) {
  if (control.closest('[inert]') || !control.getClientRects().length) return false;
  const bounds = control.getBoundingClientRect();
  return control.contains(document.elementFromPoint(bounds.left + bounds.width / 2, bounds.top + bounds.height / 2));
}

async function verifyTopbar(shell: HTMLElement) {
  const original = shell.dataset.playerLayout;
  const enableAmbient = !shell.matches('.has-ambient-aurora,.has-wallpaper,.has-dynamic-wallpaper');
  const player = shell.querySelector<HTMLElement>('.player')!;
  const menu = document.createElement('div');
  menu.dataset.slot = 'popover-content';
  try {
    window.dispatchEvent(new CustomEvent(playerLayoutKey, { detail: 'topbar' }));
    if (enableAmbient) {
      window.dispatchEvent(new CustomEvent(ambientBackgroundKey, { detail: true }));
      await waitFor(() => shell.classList.contains('has-ambient-aurora'));
    }
    await waitFor(() => shell.dataset.playerLayout === 'topbar');
    const buttons = Array.from(shell.querySelectorAll<HTMLButtonElement>('.window-buttons button'));
    if (buttons.length !== 3 || !buttons.every(canHitCenter)) throw new Error('Topbar blocks window controls');
    if (!player.querySelector('.liquid-glass-surface') && getComputedStyle(player).backdropFilter === 'none')
      throw new Error('Topbar background lost its blur in the production build');
    if (getComputedStyle(player.querySelector('.player-surface')!).backdropFilter !== 'none')
      throw new Error('Topbar player surface added a second blur');
    document.body.append(menu);
    if (getComputedStyle(player).getPropertyValue('-webkit-app-region').trim() !== 'no-drag')
      throw new Error('Topbar dragging blocks menu dismissal');
    menu.remove();
    if (getComputedStyle(player).getPropertyValue('-webkit-app-region').trim() !== 'drag')
      throw new Error('Topbar dragging did not recover');
  } finally {
    menu.remove();
    if (enableAmbient) window.dispatchEvent(new CustomEvent(ambientBackgroundKey, { detail: false }));
    window.dispatchEvent(new CustomEvent(playerLayoutKey, { detail: original }));
    await waitFor(() => shell.dataset.playerLayout === original);
  }
}

function checkMenuDragRegions(open: boolean) {
  for (const region of Array.from(document.querySelectorAll('.window-bar,.library-content>header,.sidebar'))) {
    if (getComputedStyle(region).getPropertyValue('-webkit-app-region').trim() !== (open ? 'no-drag' : 'drag'))
      throw new Error(`Menu ${open ? 'blocks outside clicks' : 'did not restore window dragging'}`);
  }
}

export async function verifyOtherSongLoading(library: ReturnType<typeof useLibrary>) {
  const fixture=document.createElement('div');
  fixture.style.cssText='position:fixed;inset:40px;display:flex;z-index:60';document.body.append(fixture);
  const root=createRoot(fixture), original=library.state!;
  let state:typeof library.state=null;
  let searchState:typeof library.state=null;
  let searchId=0;
  let discoveryReady = false;
  const discoveryRows = Array.from({length:23}, (_, i) => ({
    id:String(i), name:'Fixture song', artist:'Fixture', cover:'', duration:1000, count:0, editable:false
  }));
  const render=()=>root.render(createElement(SmokeLibraryView,{library:{...library,state,pending:false,
    discover:async (_, kind) => ({status: discoveryReady ? 'completed' : 'pending',
      rows: discoveryReady && kind === 'songs' ? discoveryRows : []}), search:async()=>{
    searchState={...original,busy:false,playlistId:'musxi:local',search:[],keywords:'',operation:{...original.operation,id:`search-${++searchId}`,kind:'search',status:'pending'}};
    state={...state!,busy:false};render();
    return searchState.operation.id;
  }},theme:'light'}));
  const navigate=(label:string)=>Array.from(fixture.querySelectorAll<HTMLButtonElement>('.sidebar>button')).find(button=>button.textContent?.trim()===label)!.click();
  try {
    render();await waitFor(()=>!!fixture.querySelector('.sidebar'));
    navigate('最近播放');
    await waitFor(()=>!!fixture.querySelector('.recent-title'));
    if(fixture.querySelector('.track-skeleton'))throw new Error('Recent songs unexpectedly showed loading skeletons');
    state={...original,busy:true,recent:[]};render();
    await waitFor(()=>!fixture.querySelector('.track-skeleton') && !!fixture.querySelector('.empty-tracks'));
    if(fixture.querySelector('.empty-tracks')!.textContent?.includes('正在加载'))throw new Error('Cleared recent songs were reported as loading');
    state={...original,busy:false,keywords:'',search:[],accounts:(['kugou','netease','qq'] as const)
      .map(platform => ({platform,name:platform,connected:true,user:'fixture',error:''}))};render();
    navigate('发现');
    await waitFor(() => ['songs','playlists'].every(kind => {
      const cover = fixture.querySelector('.discovery-' + kind + ' .playlist-skeleton .cover');
      if (!cover || !cover.getBoundingClientRect().width) return false;
      const style = getComputedStyle(cover);
      return style.backgroundImage.includes('gradient') &&
        style.animationName === (matchMedia('(prefers-reduced-motion: reduce)').matches ? 'none' : 'track-loading');
    }), 'Discovery loading cards or their animation styles are missing');
    const songGrid = () => fixture.querySelector<HTMLElement>('.discovery-songs[role=status]')!;
    const checkRows = async (width: number, columns: number, count: number) => {
      const grid = songGrid();
      grid.style.width = width + 'px';
      await waitFor(() => grid.children.length === count &&
        new Set(Array.from(grid.children, card => card.getBoundingClientRect().top)).size === Math.ceil(count / columns),
        'Discovery song skeleton count or wrapping is incorrect').catch(error => { throw new Error(error.message + ' at width ' + width + ', columns ' + getComputedStyle(grid).gridTemplateColumns + ', count ' + grid.children.length); });
    };
    await checkRows(500, 3, 18);
    await checkRows(850, 5, 30);
    discoveryReady = true;
    await waitFor(() => fixture.querySelectorAll('button.discovery-song').length === 23);
    navigate('最近播放');
    await waitFor(() => !!fixture.querySelector('.recent-title'));
    discoveryReady = false;
    navigate('发现');
    await waitFor(() => !!songGrid());
    await checkRows(500, 3, 23);
    await checkRows(850, 5, 23);
    discoveryRows.length = 0;
    discoveryReady = true;
    await waitFor(() => !fixture.querySelector('.discovery-home .playlist-skeleton'));
    const input=fixture.querySelector<HTMLInputElement>('.collection-search input')!;
    input.focus();
    if(getComputedStyle(input.closest('form')!).boxShadow==='none')throw new Error('Focused search field has no focus outline');
    if(getComputedStyle(input.closest('form')!).boxShadow.includes('4px'))throw new Error('Search field still has an outer halo');
    input.dispatchEvent(new PointerEvent('pointerdown',{bubbles:true}));
    if(document.activeElement!==input)throw new Error('Clicking inside the search field removed focus');
    fixture.querySelector('.discovery-home')!.dispatchEvent(new PointerEvent('pointerdown',{bubbles:true}));
    if(document.activeElement===input)throw new Error('Clicking outside the search field did not remove focus');
    if(getComputedStyle(input.closest('form')!).boxShadow!=='none')throw new Error('Search focus outline remained after blur');
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value')!.set!.call(input,'fixture search');
    input.dispatchEvent(new Event('input',{bubbles:true}));
    await waitFor(()=>!fixture.querySelector<HTMLButtonElement>('[aria-label="搜索"]')!.disabled);
    fixture.querySelector<HTMLFormElement>('.collection-search')!.requestSubmit();
    await waitFor(()=>!!fixture.querySelector('.track-skeleton'));
    if(fixture.querySelector('.discovery-home'))throw new Error('Search loading showed the discovery home');
    state=searchState;render();
    await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
    if(!fixture.querySelector('.track-skeleton') || fixture.querySelector('.empty-tracks'))
      throw new Error('Search pending without global busy lost its skeleton');
    const searchCapacity=()=>Math.max(1,Math.floor(fixture.querySelector('.song-scroll')!.clientHeight/(innerWidth<=1100?70:61)));
    await waitFor(()=>fixture.querySelectorAll('.track-skeleton').length===searchCapacity(),'Search skeleton did not fill its viewport');
    if(fixture.querySelector('.song-scroll')!.scrollHeight>fixture.querySelector('.song-scroll')!.clientHeight+1)
      throw new Error('Search skeleton exceeded one page');
    state={...state!,busy:false,keywords:'fixture search',search:[],searchMore:false,operation:{...state!.operation,status:'completed'}};render();
    await waitFor(()=>!fixture.querySelector('.track-skeleton') && !!fixture.querySelector('.empty-tracks'));
    // Complete a fast search before the navigation animation has committed.
    fixture.querySelector<HTMLFormElement>('.collection-search')!.requestSubmit();
    state={...searchState!,keywords:'fixture search',searchPage:1,search:[original.tracks[0]],searchMore:false,
      operation:{...searchState!.operation,status:'completed'}};render();
    await waitFor(()=>!!fixture.querySelector('.song.track-row'),'Fast search lost its first page');
    await new Promise(resolve=>setTimeout(resolve,220));
    if(!fixture.querySelector('.song.track-row'))throw new Error('Navigation erased the completed search');
    for(const status of ['failed','cancelled'] as const) {
      fixture.querySelector<HTMLFormElement>('.collection-search')!.requestSubmit();
      await waitFor(()=>!!fixture.querySelector('.track-skeleton'));
      state={...searchState!,keywords:'fixture search',searchPage:1,search:[original.tracks[0]],
        operation:{...searchState!.operation,status}};render();
      await waitFor(()=>!fixture.querySelector('.track-skeleton') && !!fixture.querySelector('.empty-tracks'));
    }
    root.render(createElement(QueuePanel,{library:{...library,state:null}}));
    await waitFor(()=>!!fixture.querySelector('[aria-label="播放列表"]'));
    fixture.querySelector<HTMLButtonElement>('[aria-label="播放列表"]')!.click();
    await waitFor(()=>!!document.querySelector('.queue-empty'));
    if(document.querySelector('.queue-skeleton'))throw new Error('Queue unexpectedly showed loading skeletons');
    root.render(createElement(QueuePanel,{library:{...library,state:{...original,queue:[]},pending:true}}));
    await waitFor(()=>!document.querySelector('.queue-skeleton') && !!document.querySelector('.queue-empty'));
  } finally { root.unmount();fixture.remove(); }
}

export async function verifyTrackLoading(library: ReturnType<typeof useLibrary>) {
  const fixture=document.createElement('div');
  fixture.style.cssText='position:fixed;inset:40px;display:flex;z-index:60';
  document.body.append(fixture);
  const root=createRoot(fixture), original=library.state!;
  const short={...original.playlists[0],id:'track-count-short',editable:true};
  const long={...short,id:'track-count-long',count:10000};
  const state={...original,user:'track-count-ui',accounts:[],connected:true,busy:false,playlistId:short.id,
    tracks:[original.tracks[0]],trackCount:3,playlists:[short,long],operation:{...original.operation,kind:'tracks',status:'completed' as const}};
  const keys=[short,long].map(list=>`musxi-track-loading-count:${JSON.stringify([state.user,list.id])}`);
  const previous=keys.map(key=>localStorage.getItem(key));
  let current=state;
  let fastSwitch=false;
  let rejectOpen=false;
  const render=()=>root.render(createElement(SmokeLibraryView,{library:{...library,state:current,open:async (id,onFailure)=>{
    if(rejectOpen) {onFailure?.();return;}
    if(fastSwitch) {
      current={...state,playlistId:id,trackCount:long.count};render();return;
    }
    current={...current,busy:true,tracks:id===current.playlistId?[]:current.tracks};render();
  }},theme:'light'}));
  const capacity=()=>Math.max(1,Math.floor(fixture.querySelector('.song-scroll')!.clientHeight/(innerWidth<=1100?70:61)));
  try {
    rememberTrackLoadingCount(localStorage,state,false,'');
    rememberTrackLoadingCount(localStorage,{...state,playlistId:long.id,trackCount:long.count},false,'');
    render();
    await waitFor(()=>fixture.querySelectorAll('button.playlist').length===3);
    fixture.querySelectorAll<HTMLButtonElement>('button.playlist')[1].click();
    await waitFor(()=>!!fixture.querySelector('.song-scroll') && fixture.querySelectorAll('.track-skeleton').length===Math.min(3,capacity()),'Short playlist skeleton count mismatch');
    if(fixture.querySelector('.song[role=row]'))throw new Error('Loading a playlist showed stale songs');
    current={...state};render();
    await waitFor(()=>!fixture.querySelector('.track-skeleton') && !!fixture.querySelector('.song[role=row]'),'Loaded song row missing');
    // An immediate store response must not invalidate the fading playlist.
    const toggle=fixture.querySelector<HTMLButtonElement>('.sidebar-sublist-toggle')!;
    const wasCollapsed=toggle.getAttribute('aria-expanded')==='false';
    if(wasCollapsed) toggle.click();
    await waitFor(()=>!!fixture.querySelector('.sidebar-subitem[data-child-kind="playlist"]'));
    const shortcuts=fixture.querySelectorAll<HTMLButtonElement>('.sidebar-subitem[data-child-kind="playlist"]');
    const target=shortcuts[shortcuts.length-1];
    let falseFailure=false;
    const observer=new MutationObserver(()=>{
      if(fixture.querySelector('.empty-tracks')?.textContent==='歌单加载失败') falseFailure=true;
    });
    observer.observe(fixture,{subtree:true,childList:true,characterData:true});
    try {
      fastSwitch=true;
      target.click();
      await waitFor(()=>current.playlistId===long.id && target.getAttribute('aria-current')==='page' &&
        !!fixture.querySelector('.song[role=row]'),'Quick playlist switch did not finish');
      if(falseFailure) throw new Error('Quick playlist switch flashed a loading error');
    } finally {
      observer.disconnect();
      fastSwitch=false;
      if(wasCollapsed) toggle.click();
    }
    fixture.querySelector<HTMLButtonElement>('[aria-label="返回歌单"]')!.click();
    await waitFor(()=>fixture.querySelectorAll('button.playlist').length===3,'Return to playlist list failed');
    current={...state};render();
    fixture.querySelectorAll<HTMLButtonElement>('button.playlist')[2].click();
    await waitFor(()=>!!fixture.querySelector('.song-scroll') && fixture.querySelectorAll('.track-skeleton').length===capacity(),'Long playlist skeleton did not fill one page');
    const scroll=fixture.querySelector('.song-scroll')!;
    if(scroll.scrollHeight>scroll.clientHeight+1 || fixture.querySelector('.song[role=row]'))
      throw new Error('Song skeleton exceeded one page or used the previous playlist');
    fixture.style.bottom='180px';
    await waitFor(()=>fixture.querySelectorAll('.track-skeleton').length===capacity(),'Resized skeleton count mismatch');
    current={...state,playlistId:long.id,playlistName:long.name,playlistIncomplete:true,trackCount:0,tracks:[]};render();
    await waitFor(()=>fixture.querySelector('.empty-tracks')?.textContent==='歌单加载失败','Failed playlist looked empty');
    if(fixture.textContent?.includes('歌单未完整加载') || fixture.textContent?.includes('重试'))
      throw new Error('Obsolete playlist warning or retry button is still visible');
    current={...current,trackCount:1,tracks:[original.tracks[0]]};render();
    await waitFor(()=>!fixture.querySelector('.empty-tracks') && !!fixture.querySelector('.song[role=row]'),'Partial playlist lost the loaded song');
    current={...current,playlistIncomplete:false,trackCount:0,tracks:[]};render();
    await waitFor(()=>fixture.querySelector('.empty-tracks')?.textContent==='暂无歌曲','A confirmed empty playlist showed an error');
    fixture.querySelector<HTMLButtonElement>('[aria-label="返回歌单"]')!.click();
    await waitFor(()=>fixture.querySelectorAll('button.playlist').length===3);
    rejectOpen=true;
    fixture.querySelectorAll<HTMLButtonElement>('button.playlist')[2].click();
    await waitFor(()=>fixture.querySelector('.empty-tracks')?.textContent==='歌单加载失败','A rejected reopen reused the old empty result');
  } finally {
    root.unmount();fixture.remove();
    keys.forEach((key,index)=>previous[index]===null?localStorage.removeItem(key):localStorage.setItem(key,previous[index]!));
  }
}

export async function verifyPlaylistLoading(library: ReturnType<typeof useLibrary>) {
  const cacheKey='musxi-playlist-loading-counts', cached=localStorage.getItem(cacheKey);
  localStorage.removeItem(cacheKey);
  const fixture=document.createElement('div');
  fixture.style.cssText='position:fixed;inset:40px;display:flex;z-index:60';
  document.body.append(fixture);
  const root=createRoot(fixture), original=library.state!;
  const render=(state:typeof library.state,pending=false,error='')=>root.render(createElement(SmokeLibraryView,{library:{...library,state,pending,error},theme:'light'}));
  try {
    const syncOperation={...original.operation,kind:'sync',status:'pending' as const};
    render(null);
    await waitFor(()=>fixture.querySelectorAll('.playlist-skeleton').length===6);
    render({...original,connected:false,busy:false,playlistsRefreshing:true,status:'登录后，把收藏带到这里。',accounts:[],playlists:[],operation:{...original.operation,kind:'',status:'idle'}});
    await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
    if(fixture.querySelectorAll('.playlist-skeleton').length!==6)throw new Error('Startup stopped loading before connection began');
    render({...original,connected:false,busy:false,playlistsRefreshing:true,status:'正在连接本机接口…',playlists:[],operation:{...original.operation,kind:'',status:'idle'}});
    await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
    if(fixture.querySelectorAll('.playlist-skeleton').length!==6)throw new Error('Startup stopped loading before account verification finished');
    for(const state of [null,{...original,connected:true,busy:false,playlistsRefreshing:true,playlists:[],operation:syncOperation}]) {
      render(state);
      await waitFor(()=>fixture.querySelectorAll('.playlist-skeleton').length===6);
      const cover=fixture.querySelector<HTMLElement>('.playlist-skeleton .cover')!;
      const style=getComputedStyle(cover);
      if(fixture.querySelector('.library-section-empty') || fixture.querySelector('.playlist-skeleton button')
        || !fixture.querySelector('[role=status][aria-label="正在加载歌单列表"]')
        || !style.backgroundImage.includes('linear-gradient') || cover.getBoundingClientRect().width!==96
        || (style.animationName==='none')!==matchMedia('(prefers-reduced-motion: reduce)').matches)
        throw new Error('Playlist skeleton layout, loading state or shimmer is incorrect');
    }
    const waitingAccounts=(['kugou','netease','qq'] as const).map(platform=>({platform,name:platform,connected:false,user:'',error:'',verifying:true,playlistsReady:false}));
    render({...original,connected:false,busy:false,playlistsRefreshing:true,accounts:waitingAccounts});
    await waitFor(()=>!fixture.querySelector('.playlist-skeleton') && !!fixture.querySelector('button.playlist'));
    if(fixture.querySelector('button.playlist:not(:disabled)'))throw new Error('Unverified cached playlist was interactive');
    const partialAccounts=waitingAccounts.map(account=>account.platform==='kugou'?{...account,connected:true,verifying:false,playlistsReady:true}:account);
    const partialLists=[...original.playlists,{...original.playlists[0],id:'qq:cached',name:'慢平台缓存',platform:'qq' as const}];
    for(const status of ['正在检查概念版 VIP 权益…','正在同步收藏歌单…']) {
      render({...original,connected:true,busy:false,playlistsRefreshing:true,favoritesCountKnown:false,accounts:partialAccounts,playlists:partialLists,status});
      await waitFor(()=>!!Array.from(fixture.querySelectorAll('button.playlist strong')).find(label=>label.textContent==='慢平台缓存'));
      const ready=Array.from(fixture.querySelectorAll('button.playlist strong')).find(label=>label.textContent===original.playlists[0].name)!.closest('button')!;
      const cached=Array.from(fixture.querySelectorAll('button.playlist strong')).find(label=>label.textContent==='慢平台缓存')!.closest('button')!;
      if(fixture.querySelector('.playlist-skeleton') || ready.disabled || !cached.disabled)throw new Error('Slow platform or background work blocked a ready playlist');
      const favorites=Array.from(fixture.querySelectorAll('button.playlist strong')).find(label=>label.textContent==='云端收藏整合')!.closest('button')!;
      if(!favorites.disabled || !favorites.textContent?.includes('—'))throw new Error('Incomplete startup advertised an exact favorite count');
    }
    render({...original,connected:true,busy:false,playlistsRefreshing:false});
    await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
    if(fixture.querySelector('.playlist-skeleton') || !fixture.querySelector('.playlist strong'))throw new Error('Ready playlists retained the startup delay');
    if(fixture.querySelector('button.playlist:disabled'))throw new Error('Loaded playlists are disabled');
    render({...original,connected:true,busy:false,playlists:original.playlists.map((list,index)=>index===0?{...list,cover:'https://example.com/pending-cover.jpg'}:list)});
    await waitFor(()=>!!fixture.querySelector('button.playlist .cover-loading'));
    if(fixture.querySelector('.playlist-skeleton') || fixture.querySelector('button.playlist:disabled'))throw new Error('A loading cover blocked an available playlist');
    render({...original,connected:true,busy:false});
    await waitFor(()=>!fixture.querySelector('button.playlist .cover-loading'));
    for(const kind of ['song_menu','qualities','audio','song_update']) {
      for(const [busy,pending] of [[true,false],[false,true]] as const) {
        render({...original,connected:true,busy,operation:{...original.operation,kind,status:'pending'}},pending);
        await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
        if(fixture.querySelector('.playlist-skeleton') || !fixture.querySelector('.playlist strong'))
          throw new Error(`Playback ${kind} replaced loaded playlists with skeletons`);
      }
    }
    const saved=fixture.querySelectorAll<HTMLButtonElement>('.library-sections button')[1];
    saved.click();
    await waitFor(()=>saved.getAttribute('aria-pressed')==='true');
    render({...original,connected:true,busy:true,playlistsRefreshing:true,playlists:[],operation:syncOperation});
    await waitFor(()=>fixture.querySelectorAll('.playlist-skeleton').length===6);
    render({...original,connected:true,busy:false,playlists:[]});
    await waitFor(()=>fixture.querySelector('.library-section-empty')?.textContent==='暂无收藏歌单。');
    if(fixture.querySelector('.playlist-skeleton'))throw new Error('Empty saved playlists kept loading');
    const offlineAccounts=(['kugou','netease','qq'] as const).map(platform=>({platform,name:platform,connected:false,user:'',error:''}));
    for(const accounts of [undefined,[],offlineAccounts.slice(0,2),offlineAccounts.map((account,index)=>index===0?{...account,error:'验证失败'}:account),
      offlineAccounts.map((account,index)=>index===0?{...account,connected:true}:account)]) {
      render({...original,connected:false,busy:false,playlists:[],accounts});
      await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
      if(fixture.querySelector('.library-section-empty')?.textContent?.includes('登录后'))throw new Error('Unconfirmed accounts showed the sign-in prompt');
    }
    for(const [busy,pending,error] of [[true,false,''],[false,true,''],[false,false,'读取失败']] as const) {
      render({...original,connected:false,busy,playlists:[],accounts:offlineAccounts},pending,error);
      await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
      if(fixture.querySelector('.library-section-empty')?.textContent?.includes('登录后'))throw new Error('Pending or failed account check showed the sign-in prompt');
    }
    render({...original,connected:false,busy:false,playlists:[],accounts:offlineAccounts});
    await waitFor(()=>!!fixture.querySelector('.library-section-empty')?.textContent?.includes('登录后'));
    if(fixture.querySelector('.playlist-skeleton'))throw new Error('Signed-out library kept loading');
    render(null);
    await waitFor(()=>!!fixture.querySelector('.playlist-skeleton'));
    render(null,false,'加载失败');
    await waitFor(()=>!fixture.querySelector('.playlist-skeleton'));
    if(fixture.querySelector('.playlist-skeleton'))throw new Error('Failed library kept loading');
    const created=fixture.querySelectorAll<HTMLButtonElement>('.library-sections button')[0];
    created.click();
    await waitFor(()=>created.getAttribute('aria-pressed')==='true');
    const counted={...original,connected:true,busy:false,user:'skeleton-count-fixture',accounts:[],
      operation:{...original.operation,kind:'sync',status:'completed' as const},
      playlists:[{...original.playlists[0],editable:true},{...original.playlists[0],id:'second',editable:true}]};
    render(counted);
    await waitFor(()=>JSON.parse(localStorage.getItem(cacheKey) || 'null')?.created===3);
    render({...counted,busy:true,playlistsRefreshing:true,playlists:[],operation:syncOperation});
    await waitFor(()=>fixture.querySelectorAll('.playlist-skeleton').length===3);
    render(null);
    await waitFor(()=>fixture.querySelectorAll('.playlist-skeleton').length===3);
    render({...counted,connected:false,busy:false,playlistsRefreshing:true,user:'',accounts:[],status:'登录后，把收藏带到这里。',playlists:[]});
    await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
    if(fixture.querySelectorAll('.playlist-skeleton').length!==3)throw new Error('Startup did not use the previous playlist count before account verification');
    render({...counted,connected:false,busy:true,playlistsRefreshing:true,user:'',accounts:[],status:'正在连接本机接口…',playlists:[]});
    await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
    if(fixture.querySelectorAll('.playlist-skeleton').length!==3)throw new Error('Connection discarded the previous playlist count');
    render({...counted,user:'different-account',busy:true,playlistsRefreshing:true,playlists:[],operation:syncOperation});
    await waitFor(()=>fixture.querySelectorAll('.playlist-skeleton').length===6);
  } finally {
    root.unmount();fixture.remove();
    if(cached===null)localStorage.removeItem(cacheKey);else localStorage.setItem(cacheKey,cached);
  }
}

export async function verifyLyricsPlayerCollapse() {
  const page = document.querySelector<HTMLElement>('.lyrics-page')!;
  const player = document.querySelector<HTMLElement>('.player')!;
  const shell = document.querySelector<HTMLElement>('.app-shell');
  const surface = player.querySelector<HTMLElement>('.player-surface') ?? player;
  if (shell) await Promise.allSettled(shell.getAnimations().map(animation=>animation.finished));
  await Promise.allSettled(player.getAnimations().map(animation=>animation.finished));
  await Promise.allSettled(surface.getAnimations().map(animation=>animation.finished));
  const height = window.innerHeight, pageHeight = page.getBoundingClientRect().height;
  const context=document.createElement('canvas').getContext('2d')!;
  const rgba=(color:string)=>{context.clearRect(0,0,1,1);context.fillStyle=color;context.fillRect(0,0,1,1);return context.getImageData(0,0,1,1).data;};
  // Canvas conversion can round translucent color channels by one byte.
  const sameColor=(actual:Uint8ClampedArray,expected:Uint8ClampedArray)=>actual.every((value,index)=>Math.abs(value-expected[index])<=1);
  const originalBackground=rgba(getComputedStyle(surface).backgroundColor);
  const originalBorder=rgba(getComputedStyle(surface).borderTopColor);
  const coveredHeight=pageHeight+player.getBoundingClientRect().height;
  const reduced=matchMedia('(prefers-reduced-motion: reduce)').matches;
  const coveredPixels=()=>parseFloat(getComputedStyle(player).clipPath.replace(/^inset\(/,'')) || 0;
  const checkCover=()=>{
    const covered=page.getBoundingClientRect().height-pageHeight;
    if(Math.abs(coveredPixels()-covered)>1)throw new Error('Player clipping did not follow the lyrics cover edge');
  };
  const collapse = async () => {
    const samples:number[]=[];
    document.querySelector<HTMLButtonElement>('[aria-label="收起播放栏"]')!.click();
    await waitFor(() => {
      samples.push(page.getBoundingClientRect().height);
      checkCover();
      return Math.abs(page.getBoundingClientRect().height-coveredHeight)<1 &&
        getComputedStyle(player.querySelector('.play-controls')!).visibility==='hidden' &&
        getComputedStyle(surface).backgroundColor==='rgba(0, 0, 0, 0)' &&
        getComputedStyle(surface).borderTopColor==='rgba(0, 0, 0, 0)' && getComputedStyle(surface).boxShadow==='none';
    }, 'Lyrics did not animate over the player');
    if(!reduced && !samples.some(value=>value>pageHeight+1 && value<coveredHeight-1))
      throw new Error('Lyrics player collapse skipped intermediate frames');
  };
  await collapse();
  const rail = document.querySelector<HTMLButtonElement>('[aria-label="展开播放栏"]')!;
  const bounds = rail.getBoundingClientRect();
  if (window.innerHeight !== height || (await native.window.getState()).compact
    || !page.isConnected || page.getBoundingClientRect().height <= pageHeight
    || !player.querySelector('.player-content')?.hasAttribute('inert')
    || getComputedStyle(player.querySelector('.player-progress')!).visibility !== 'hidden'
    || Math.abs(page.getBoundingClientRect().bottom-height)>1
    || Math.abs(bounds.left+bounds.width/2-window.innerWidth/2)>1 || bounds.width<24 || bounds.width>48
    || !rail.querySelector('svg') || rail.textContent?.trim() || document.activeElement!==rail
    || getComputedStyle(rail).getPropertyValue('-webkit-app-region').trim()!=='no-drag'
    || player.querySelector('.player-rail')!.getClientRects().length
    || rail.closest('[inert]')
    || !rail.contains(document.elementFromPoint(bounds.left + bounds.width / 2, bounds.top + bounds.height / 2)))
    throw new Error('Collapsing the player resized the window, hid lyrics or blocked expansion');
  const blank=document.elementFromPoint(12,height-8)!;
  if(blank.closest('button'))throw new Error('Bottom blank space still hits an expand control');
  blank.dispatchEvent(new MouseEvent('click',{bubbles:true}));
  await new Promise(resolve=>requestAnimationFrame(resolve));
  if(!player.hasAttribute('data-lyrics-collapsed'))throw new Error('Bottom blank space expanded the player');
  await request(window as unknown as CefTransport,'test.pressSpace',{});
  const samples:number[]=[];
  await waitFor(() => {
    samples.push(page.getBoundingClientRect().height);
    checkCover();
    return !player.hasAttribute('data-lyrics-collapsed') && Math.abs(page.getBoundingClientRect().height-pageHeight)<1 &&
      sameColor(rgba(getComputedStyle(surface).backgroundColor),originalBackground) && sameColor(rgba(getComputedStyle(surface).borderTopColor),originalBorder);
  }, 'Lyrics player did not animate open').catch(error=>{throw new Error(`${error}: height=${page.getBoundingClientRect().height}/${pageHeight}, background=${rgba(getComputedStyle(surface).backgroundColor)}/${originalBackground}, border=${rgba(getComputedStyle(surface).borderTopColor)}/${originalBorder}`);});
  if(!reduced && !samples.some(value=>value>pageHeight+1 && value<coveredHeight-1))
    throw new Error('Lyrics player expansion skipped intermediate frames');
  if (Math.abs(page.getBoundingClientRect().height - pageHeight) > 1
    || getComputedStyle(player.querySelector('.play-controls')!).visibility !== 'visible'
    || document.activeElement!==player.querySelector('.player-rail'))
    throw new Error('Expanding the lyrics player did not restore its layout');
  await collapse();
  const expand=document.querySelector<HTMLButtonElement>('.lyrics-player-expand')!;
  const target=expand.getBoundingClientRect();
  document.elementFromPoint(target.left+target.width/2,target.top+target.height/2)!
    .dispatchEvent(new MouseEvent('click',{bubbles:true,button:0}));
  await waitFor(()=>!player.hasAttribute('data-lyrics-collapsed') && Math.abs(page.getBoundingClientRect().height-pageHeight)<1, 'Expand icon did not respond to a click');
  await Promise.allSettled([
    ...(shell?.getAnimations() ?? []),
    ...player.getAnimations(),
    ...surface.getAnimations(),
  ].map(animation => animation.finished));
  await collapse();
}

export async function verifyCompactWindowAnimation() {
  const height=window.innerHeight;
  const compactHeight=Math.ceil(document.querySelector('.player')!.getBoundingClientRect().height)+16;
  for(const compact of [true,false]) {
    const samples:number[]=[];
    const layouts:number[]=[];
    const resized=()=>layouts.push(window.innerHeight);
    window.addEventListener('resize',resized);
    try {
      let finished=false;
      const command=native.window.setCompact(compact,compactHeight).finally(()=>{finished=true;});
      while(!finished) {
        // Include the bridge round trip in the sampling interval.
        const [size] = await Promise.all([
          request(window as CefTransport, 'test.windowSize', {}),
          new Promise(resolve => setTimeout(resolve, 16)),
        ]);
        samples.push((size as { height: number }).height);
      }
      const state=await command;
      await waitFor(()=>compact ? window.innerHeight===compactHeight : window.innerHeight===height, 'Animated window did not reach its final height');
      if(state.compact!==compact)throw new Error('Animated compact reply has the wrong state');
      if(!matchMedia('(prefers-reduced-motion: reduce)').matches &&
        new Set(samples.filter(value=>value>compactHeight && value<height)).size<2)
        throw new Error(`Window transition did not render intermediate heights (compact=${compact}, samples=${samples.join(',')})`);
      if(layouts.some(value=>value>compactHeight && value<height))
        throw new Error('Window animation repeatedly relaid out the CEF viewport');
    } finally { window.removeEventListener('resize',resized); }
  }
}

async function checkFixedPageHeader(root: ParentNode) {
  const viewport = root.querySelector<HTMLElement>('.page-scroll')!;
  const title = root.querySelector<HTMLElement>('.library-content h1')!;
  const tabs = root.querySelector<HTMLElement>('.library-sections')!;
  const maxHeight = viewport.style.maxHeight;
  try {
    viewport.style.maxHeight = '200px';
    await waitFor(() => viewport.scrollHeight > viewport.clientHeight, 'Page content did not become scrollable');
    const titleBefore = title.getBoundingClientRect(); const tabsBefore = tabs.getBoundingClientRect();
    const bodyBefore = viewport.firstElementChild!.getBoundingClientRect().top;
    viewport.scrollTop = viewport.scrollHeight;
    await new Promise(requestAnimationFrame);
    const titleAfter = title.getBoundingClientRect(); const tabsAfter = tabs.getBoundingClientRect();
    if (!viewport.scrollTop || viewport.firstElementChild!.getBoundingClientRect().top >= bodyBefore
      || Math.abs(titleBefore.top-titleAfter.top)>1 || Math.abs(titleBefore.left-titleAfter.left)>1
      || Math.abs(tabsBefore.top-tabsAfter.top)>1 || Math.abs(tabsBefore.left-tabsAfter.left)>1
      || root.querySelector('.library-content')!.scrollTop !== 0) throw new Error('Page scrolling moved the fixed title or navigation');
  } finally { viewport.scrollTop = 0; viewport.style.maxHeight = maxHeight; }
}

// Invoked only by the real CEF --cef-smoke run (cloud startup is disabled).
export async function verifyWebPage() {
  if (new URLSearchParams(location.search).has('resourceSmoke')) {
    await waitFor(() => !!document.querySelector('.library-shell'));
    const sample = async (stage: string, playing: boolean) => {
      const deadline = Date.now() + 5000;
      let start = await native.player.getState();
      while ((!start.opened || start.playing !== playing || start.pending) && Date.now() < deadline) {
        await new Promise(resolve => setTimeout(resolve, 100));
        start = await native.player.getState();
      }
      if (!start.opened || start.playing !== playing || start.pending)
        throw new Error(`Playback did not settle during ${stage} (${start.phase})`);
      const time = Date.now();
      await new Promise(resolve => setTimeout(resolve, 10000));
      const finish = await native.player.getState();
      const advance = finish.positionMs - start.positionMs;
      if (!finish.opened || finish.playing !== playing || finish.trackId !== start.trackId ||
          (playing ? advance < 9000 : Math.abs(advance) > 100))
        throw new Error(`Unexpected playback during ${stage} (${finish.phase}, ${advance} ms)`);
      return time;
    };
    const idle = await sample('idle', false);
    await native.player.resume();
    const playing = await sample('playing', true);
    await native.window.minimizeToTray();
    const trayPlaying = await sample('trayPlaying', true);
    await native.player.pause();
    const trayIdle = await sample('trayIdle', false);
    const params = { idle, playing, trayPlaying, trayIdle, end: Date.now() };
    await new Promise<void>((resolve, reject) => (window as unknown as CefTransport).cefQuery?.({
      request: JSON.stringify({ version: 1, command: 'test.complete', params }), persistent: false,
      onSuccess: () => resolve(), onFailure: (_code, message) => reject(new Error(message))
    }));
    return;
  }
  if(new URLSearchParams(location.search).has('dynamicWallpaperSmoke')) {
    await waitFor(() => !!document.querySelector('.library-shell'));
    await verifyDynamicWallpaperUI();
    await new Promise<void>((resolve,reject) => (window as unknown as CefTransport).cefQuery?.({request:JSON.stringify({version:1,command:'test.complete',params:{}}),persistent:false,onSuccess:()=>resolve(),onFailure:(_code,message)=>reject(new Error(message))}));
    return;
  }
  if (new URLSearchParams(location.search).has('catalogSmoke')) {
    const selector = 'button[aria-label="播放列表"]';
    await waitFor(() => !!document.querySelector(selector));
    document.querySelector<HTMLButtonElement>(selector)!.click();
    await waitFor(() => !!document.querySelector('.queue-panel-header'));
    await new Promise(requestAnimationFrame);
    const interactive = Date.now();
    let count = 0;
    for (let i = 0; i < 300 && !count; ++i) {
      const state = await native.library.getState();
      count = state.localPlaylists?.[0]?.count ?? 0;
      if (!count) await new Promise(resolve => setTimeout(resolve, 20));
    }
    if (!count) throw new Error('Catalog unavailable');
    const params = { interactive, observed: Date.now(), count, restored: !!(await native.library.getState()).queueCurrentId };
    await new Promise<void>((resolve,reject) => (window as unknown as CefTransport).cefQuery?.({
      request:JSON.stringify({version:1,command:'test.complete',params}),persistent:false,
      onSuccess:()=>resolve(),onFailure:(_code,message)=>reject(new Error(message))
    }));
    return;
  }
  const updateScenario = new URLSearchParams(location.search).get('updatesSmoke');
  if (updateScenario) { await verifyUpdatesUI(updateScenario); return; }
  if (new URLSearchParams(location.search).has('desktopSmoke')) { await verifyDesktopWindow(); return; }
  const library = await native.library.getState();
  if (library.trackSnapshot) {
    const domains = ['library', 'lyrics', 'extensions'] as const;
    const counts = { library: 0, lyrics: 0, extensions: 0 };
    let failed = false;
    const stops = domains.map(domain => native.watchChanges(domain, online => {
      if (!online) failed = true; else ++counts[domain];
    }));
    try {
      await waitFor(() => failed || domains.every(domain => counts[domain] > 0), 'Missing change watermark');
      if (failed) throw new Error('Domain subscriptions unavailable');
      const initial = counts.library;
      await native.library.setPlaybackOrder(library.playbackOrder ?? 'sequential');
      await waitFor(() => counts.library > initial, 'Missing library invalidation');
    } finally { stops.forEach(stop => stop()); }
    const first = await native.library.getTrackPage(library, 1);
    if (!first || JSON.stringify(first.tracks) !== JSON.stringify(library.tracks)) throw new Error('Inconsistent native page');
  }
  if (!Array.isArray(library.playlists) || library.connected) throw new Error('Unexpected offline library state');
  await waitFor(() => !!document.querySelector('.library-shell'));
  if(Array.from(document.querySelectorAll('button')).some(button=>button.dataset.slot !== 'button' && button.dataset.slot !== 'sidebar-rail'))
    throw new Error('An application button did not use shadcn Button');
  if(document.querySelector('.page-heading button[data-sidebar],.navigation-toggle'))throw new Error('Header sidebar toggle was not removed');
  const desktopToggle=document.querySelector<HTMLButtonElement>('[aria-label="收起侧栏"]')!;
  const sidebarBounds=document.querySelector('.sidebar')!.getBoundingClientRect();
  const railBounds=desktopToggle.getBoundingClientRect();
  if(railBounds.left>sidebarBounds.right || railBounds.right<sidebarBounds.right || railBounds.height<sidebarBounds.height-1
    || Math.abs(railBounds.top-sidebarBounds.top)>1)
    throw new Error('Sidebar rail is not along the sidebar edge');
  if(document.elementFromPoint(railBounds.left+railBounds.width/2,railBounds.top+8)!==desktopToggle)
    throw new Error('Title bar blocks the top of the sidebar rail');
  const originalContentLeft=document.querySelector('.library-content')!.getBoundingClientRect().left;
  desktopToggle.click();
  await waitFor(() => getComputedStyle(document.querySelector('.sidebar')!).visibility === 'hidden' && document.querySelector('.sidebar-frame')!.getBoundingClientRect().width < 1 && !!document.querySelector('[aria-label="展开侧栏"]'), 'Desktop sidebar did not fully collapse');
  if(document.querySelector('.library-content')!.getBoundingClientRect().left >= originalContentLeft)
    throw new Error('Collapsed sidebar still occupies page space');
  if(Math.abs(desktopToggle.getBoundingClientRect().left-document.querySelector('.library-shell')!.getBoundingClientRect().left)>1)
    throw new Error('Collapsed rail is not at the window left edge');
  const collapsedRailBounds=desktopToggle.getBoundingClientRect();
  if(collapsedRailBounds.width<24 || document.elementFromPoint(collapsedRailBounds.left+20,collapsedRailBounds.top+80)!==desktopToggle)
    throw new Error('Collapsed sidebar expansion hit area is too narrow or blocked');
  document.querySelector<HTMLButtonElement>('[aria-label="展开侧栏"]')!.click();
  await waitFor(() => document.querySelector('.sidebar')?.getAttribute('data-state') === 'expanded' && document.querySelector('.sidebar-frame')!.getBoundingClientRect().width >= sidebarBounds.width - 1, 'Desktop sidebar did not expand');
  for (const target of Array.from(document.querySelectorAll('.sidebar button,.library-sections button svg,.play-controls button'))) {
    const event = new MouseEvent('contextmenu', { bubbles: true, cancelable: true, button: 2 });
    target.dispatchEvent(event);
    if (!event.defaultPrevented) throw new Error('A button still opens the browser context menu');
  }
  const sections = document.querySelectorAll<HTMLButtonElement>('.library-sections button');
  if (sections.length !== 3 || document.querySelector('.welcome')
    || Array.from(sections).some(button => button.dataset.slot !== 'button' && button.dataset.slot !== 'sidebar-rail')
    || sections[0].textContent !== '自建歌单' || sections[1].textContent !== '收藏歌单' || sections[2].textContent !== '本地音乐'
    || sections[0].getAttribute('aria-pressed') !== 'true')
    throw new Error('Music library navigation was not rendered with shadcn buttons');
  const sectionTop=sections[0].getBoundingClientRect().top;
  sections[2].click();
  await waitFor(() => sections[2].getAttribute('aria-pressed') === 'true'
    && !!document.querySelector('.local-import[data-slot=button]'), 'Local import button did not render');
  if(Math.abs(sections[0].getBoundingClientRect().top-sectionTop)>1 || document.querySelector('.track-table') || document.querySelector('.collection-search'))
    throw new Error('Local music home moved navigation or showed a song table/search');
  sections[1].click();
  await waitFor(() => sections[1].getAttribute('aria-pressed') === 'true');
  sections[0].click();
  await waitFor(() => sections[0].getAttribute('aria-pressed') === 'true');
  const prefix = 'musxi-reload:';
  // The synthetic library uses a separate React root with no state across reloads.
  // Exercise it once, and verify the live shell and paint on both sides of the reload.
  if (!window.name.startsWith(prefix)) await verifyLibraryFixtures(library);
  await verifyShellAndReload(prefix);
}

async function verifyLibraryFixtures(library: LibraryState) {
  const fixture = document.createElement('div');
  fixture.style.cssText = 'position:fixed;inset:40px;display:flex;z-index:60;background:var(--surface)';
  document.body.append(fixture);
  const root = createRoot(fixture); const actions: string[] = [];
  const song = { id: 'smoke-song', name: 'Menu check', artist: 'Fixture', cover: '', duration: 60000, count: 0, editable: false };
  const playlist = { ...song, id: 'smoke-playlist', name: '我喜欢', editable: true, count: 1, favorite:true };
  function checkPlaylistText(card: Element) {
    const cover=card.querySelector('.cover')!.getBoundingClientRect();
    const info=card.querySelector('.playlist-info')!.getBoundingClientRect();
    const name=card.querySelector('strong')!.getBoundingClientRect();
    const count=card.querySelector('.playlist-info span')!.getBoundingClientRect();
    if(Math.abs(info.left-cover.right-32)>1 || Math.abs(name.left-count.left)>1 || count.top<name.bottom
      || Math.abs((info.top+info.bottom)/2-(cover.top+cover.bottom)/2)>1)
      throw new Error('Playlist name/count are not left-aligned and centered beside the cover');
  }
  const fixtureLibrary: ReturnType<typeof useLibrary> = {
    getQueuePage: async (_snapshot, page) => Array.from({length:50}, (_,i) =>
      page === 2000 && i === 49 ? song : {...song,id:'queue-fixture-'+page+'-'+i}),
    discover: native.library.discover,
    state: { ...library, connected: true, playlists: [{...playlist,id:'smoke-other',name:'其他歌单',favorite:false},playlist], tracks: [song], trackCount: 1,
      playlistId: playlist.id, playlistName: playlist.name,
      menu: { id: song.id, liked: false, canFavorite: true, playlists: [playlist] } },
    error: '', pending: false, page: 1, open: async () => {},
    menu: async (id: string) => { actions.push(`menu:${id}`); },
    favorite: async (id: string, enabled: boolean) => { actions.push(`favorite:${id}:${enabled}`); },
    add: async (id: string, list: string) => { actions.push(`add:${id}:${list}`); },
    importLocal: async () => { actions.push('importLocal'); },
    rescanLocal: async id => { actions.push(`rescanLocal:${id}`); },
    removeLocalFolder: async id => { actions.push(`removeLocalFolder:${id}`); },
    removeLocalTrack: async (id,playlistId) => { actions.push(`removeLocalTrack:${id}:${playlistId}`); },
    playDiscovery: async (platform, id) => { actions.push("discovery:" + platform + ":" + id); },
    playPlaylist: async id => { actions.push(`playlistPlay:${id}`); },
    setPlaybackOrder: async order => { actions.push(`order:${order}`); },
    qualities: async id => { actions.push(`qualities:${id}`); },
    setQuality: async (id,quality) => { actions.push(`quality:${id}:${quality}`); },
    setPlatform: async (id,platform) => { actions.push(`platform:${id}:${platform}`); },
    queueNext: async (source, id) => { actions.push(`next:${source}:${id}`); },
    queueRemove: async id => { actions.push(`remove:${id}`); },
    queueMove: async (fromIndex, toIndex) => { actions.push(`move:${fromIndex}:${toIndex}`); return true; },
    queueClear: async () => { actions.push('clearQueue'); },
    recentRemove: async id=>{actions.push(`recentRemove:${id}`);},
    recentClear: async ()=>{actions.push('recentClear');},
    loadNextPage: async () => false, refresh: async () => true,
    search: async () => null, sourceCollections: async () => {}, skip: async () => {}, login: async () => {}, logout: async () => {}, pairStart: async () => {}, pairStop: async () => {}, sync: async () => {}, cancel: async () => {},
    play: async (source, id) => { actions.push(`play:${id}`, `play:${source}:${id}`); },
  };
  try {
    await verifyPlaylistLoading(fixtureLibrary);
    await verifyTrackLoading(fixtureLibrary);
    await verifyOtherSongLoading(fixtureLibrary);
    root.render(createElement(SmokeLibraryView, { library: fixtureLibrary, theme: 'light' }));
    await waitFor(() => !!fixture.querySelector('.playlist:not(.playlist-skeleton)'));
    const favoritesCard=fixture.querySelector<HTMLButtonElement>('.playlist')!;
    if(favoritesCard.querySelector('strong')?.textContent!=='云端收藏整合' || !favoritesCard.querySelector('svg path'))throw new Error('Cloud favorites entry is missing or not first');
    checkPlaylistText(favoritesCard);
    const cardNames=Array.from(fixture.querySelectorAll('.playlist strong')).map(e=>e.textContent);
    if(JSON.stringify(cardNames)!==JSON.stringify(['云端收藏整合','我喜欢','其他歌单']))throw new Error('Created playlist favorites ordering failed');
    if(favoritesCard.querySelector('svg')!.getBoundingClientRect().width!==44)throw new Error('Cloud favorites heart size is incorrect');
    const shortLibrary = fixtureLibrary.state!;
    fixtureLibrary.state = { ...shortLibrary, playlists: Array.from({ length:40 }, (_, index) => ({ ...playlist, id:`scroll-${index}`, favorite:false })) };
    root.render(createElement(SmokeLibraryView, { library:fixtureLibrary, theme:'light' }));
    await waitFor(() => fixture.querySelectorAll('.playlist').length === 41);
    await checkFixedPageHeader(fixture);
    fixtureLibrary.state = shortLibrary;
    fixtureLibrary.state={...fixtureLibrary.state!,connected:false,accounts:(['kugou','netease','qq'] as const).map(platform=>({platform,name:platform,connected:false,user:'',error:''}))};
    root.render(createElement(SmokeLibraryView,{library:fixtureLibrary,theme:'light'}));
    await waitFor(()=>!Array.from(fixture.querySelectorAll('.playlist strong')).some(e=>e.textContent==='云端收藏整合'));
    if(!fixture.querySelector('.library-section-empty')?.textContent?.includes('登录后'))throw new Error('Signed-out library prompt missing');
    fixtureLibrary.state={...fixtureLibrary.state!,connected:true,accounts:fixtureLibrary.state!.accounts!.map(account=>
      account.platform==='kugou'?{...account,connected:true,playlistsReady:true}:account)};
    root.render(createElement(SmokeLibraryView,{library:fixtureLibrary,theme:'light'}));
    await waitFor(()=>fixture.querySelector('.playlist strong')?.textContent==='云端收藏整合');
    const playlistCard=Array.from(fixture.querySelectorAll<HTMLButtonElement>('.playlist')).find(card=>card.querySelector('strong')?.textContent===playlist.name)!;
    checkPlaylistText(playlistCard);
    playlistCard.click();
    await waitFor(() => !!fixture.querySelector('.song.track-row'));
    // Resizing a long playlist must retain row height and the current scroll anchor.
    const fixtureState = fixtureLibrary.state!;
    fixtureLibrary.state = { ...fixtureState, tracks: [{ ...song, id: 'remaining', name: 'Remaining favorite' }], trackCount: 1 };
    root.render(createElement(SmokeLibraryView, { library: fixtureLibrary, theme: 'light' }));
    await waitFor(() => fixture.querySelectorAll('.song.track-row').length === 1
      && fixture.querySelector('.track-title')?.textContent === 'Remaining favorite', 'Favorite removal retained a stale song row');
    const filteredPages = new PlaylistPages();
    const filterPage = async (page: number) => ({ ...fixtureState, trackCount: 101,
      trackSnapshot: { session: 'filter', revision: 1, unchangedPrefix: 0 },
      tracks: Array.from({ length: page === 3 ? 1 : 50 }, (_, i) => ({ ...song, id: 'filter-'+page+'-'+i,
        name: page === 3 ? 'OnlyLast' : 'Other' })) });
    const previousLoader = fixtureLibrary.loadNextPage;
    fixtureLibrary.loadNextPage = async (filtering = false) => {
      const page = fixtureLibrary.page + 1;
      const next = await filteredPages.update(await filterPage(page), page, filterPage, filtering ? Infinity : 0);
      if (!next) return false;
      fixtureLibrary.page = next.page;
      fixtureLibrary.state = next.state;
      root.render(createElement(SmokeLibraryView, { library: fixtureLibrary, theme: 'light' }));
      return true;
    };
    fixtureLibrary.page = 0;
    await fixtureLibrary.loadNextPage();
    await waitFor(() => fixture.querySelector('.track-title')?.textContent === 'Other');
    const filterInput = fixture.querySelector<HTMLInputElement>('.collection-search input')!;
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value')!.set!.call(filterInput,'  onlyLAST ');
    filterInput.dispatchEvent(new Event('input',{bubbles:true}));
    await waitFor(() => fixture.querySelector('.track-title')?.textContent === 'OnlyLast', 'Playlist filter missed the last page');
    fixture.querySelector<HTMLButtonElement>('.collection-search .search-clear')!.click();
    await waitFor(() => fixture.querySelector('.track-title')?.textContent === 'Other', 'Filter clear lost original rows');
    fixtureLibrary.loadNextPage = previousLoader;
    fixtureLibrary.page = 1;
    const longRows = Array.from({ length: 1200 }, (_, index) => ({ ...song, id: index ? `resize-${index}` : song.id }));
    const pages = new PlaylistPages();
    let reads = 0;
    const read = async (page: number) => {
      reads++;
      return { ...fixtureState, tracks: longRows.slice((page - 1) * 50, page * 50), trackCount: longRows.length,
        trackSnapshot: { session: 'smoke', revision: 1, unchangedPrefix: 0 } };
    };
    const loaded = await pages.update({ ...await read(24), playlistLoading: true }, 24, read);
    if (!loaded || loaded.state.tracks.length !== 1200) throw new Error('Incomplete long playlist');
    fixtureLibrary.state = loaded.state;
    root.render(createElement(SmokeLibraryView, { library: fixtureLibrary, theme: 'light' }));
    await waitFor(() => fixture.querySelector('.song-list')!.getBoundingClientRect().height > 50000, 'Long resize fixture did not load');
    const songViewport = fixture.querySelector<HTMLElement>('.song-scroll')!;
    songViewport.scrollTop = 10000;
    await new Promise(resolve => setTimeout(resolve, 80));
    const anchor = fixture.querySelector('.song.track-row')!.getAttribute('data-index');
    const rowHeight = fixture.querySelector('.song.track-row')!.getBoundingClientRect().height;
    reads = 0;
    const finished = await pages.update({ ...await read(24), playlistLoading: false }, 24, read);
    if (!finished || reads !== 1 || finished.state.tracks !== loaded.state.tracks) throw new Error('Unexpected playlist reread');
    fixtureLibrary.state = finished.state;
    root.render(createElement(SmokeLibraryView, { library: fixtureLibrary, theme: 'light' }));
    await new Promise(resolve => setTimeout(resolve, 80));
    if (songViewport.scrollTop !== 10000 || fixture.querySelector('.song.track-row')!.getAttribute('data-index') !== anchor
      || fixture.querySelector('.song.track-row')!.getBoundingClientRect().height !== rowHeight)
      throw new Error('Playlist completion moved the scroll anchor');
    fixtureLibrary.state = { ...finished.state, keywords:'late background search',
      tracks:finished.state.tracks.map((row, index) => index === 0 ? { ...row, name:'Edited before viewport' } : row) };
    root.render(createElement(SmokeLibraryView, { library: fixtureLibrary, theme: 'light' }));
    await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
    if (songViewport.scrollTop !== 10000 || fixture.querySelector('.song.track-row')!.getAttribute('data-index') !== anchor)
      throw new Error('A background search or playlist edit moved the visible playlist');
    const fixtureWidth = fixture.getBoundingClientRect().width;
    for (let step = 1; step <= 8; step++) {
      fixture.style.right = 'auto'; fixture.style.width = `${fixtureWidth - step * 3}px`;
      await new Promise(resolve => setTimeout(resolve, 32));
      if (fixture.querySelector('.song.track-row')!.getAttribute('data-index') !== anchor
        || fixture.querySelector('.song.track-row')!.getBoundingClientRect().height !== rowHeight
        || songViewport.scrollTop !== 10000)
        throw new Error('Width-only resize moved the playlist scroll anchor or changed row height');
    }
    fixture.style.width = ''; fixture.style.right = '40px';
    fixtureLibrary.state = fixtureState;
    root.render(null);
    await waitFor(() => !fixture.querySelector('.library-shell'));
    root.render(createElement(SmokeLibraryView, { library: fixtureLibrary, theme: 'light' }));
    await waitFor(() => !!fixture.querySelector('.playlist:not(.playlist-skeleton)'));
    Array.from(fixture.querySelectorAll<HTMLButtonElement>('.playlist')).find(card => card.querySelector('strong')?.textContent === playlist.name)!.click();
    await waitFor(() => fixture.querySelectorAll('.song.track-row').length === 1, 'Single-song fixture did not restore');
    const playlistPlay = fixture.querySelector<HTMLButtonElement>('[aria-label="播放歌单"]')!;
    const previousTheme = document.documentElement.getAttribute('data-theme');
    const buttonBackground=document.createElement('span');buttonBackground.style.background='var(--accent-fill)';fixture.append(buttonBackground);
    buttonBackground.style.color='var(--tw-primary-contrast)';
    try {
      for (const theme of ['dark', 'glass']) {
        document.documentElement.setAttribute('data-theme', theme);
        await new Promise(resolve=>setTimeout(resolve,250));
        const style = getComputedStyle(playlistPlay);
        if (style.backgroundColor !== getComputedStyle(buttonBackground).backgroundColor || style.color !== getComputedStyle(buttonBackground).color || style.color === style.backgroundColor)
          throw new Error(`Playlist play button colors changed in ${theme}`);
      }
    } finally {
      buttonBackground.remove();
      if (previousTheme === null) document.documentElement.removeAttribute('data-theme');
      else document.documentElement.setAttribute('data-theme', previousTheme);
    }
    fixture.querySelector<HTMLButtonElement>('[aria-label="播放歌单"]')!.click();
    await waitFor(() => actions.includes(`playlistPlay:${playlist.id}`));
    const row = fixture.querySelector<HTMLElement>('.song.track-row')!;
    row.dispatchEvent(new MouseEvent('click', { bubbles: true, button: 0, detail: 1 }));
    if (!actions.includes(`play:${song.id}`)) throw new Error('Song click stopped playing');
    const rightClick = () => row.dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true, button: 2, clientX: 300, clientY: 250 }));
    rightClick();
    await waitFor(() => !!document.querySelector('[data-slot=context-menu-content]'));
    if (document.querySelector('[role=dialog][aria-label="歌曲操作"]') || !actions.includes(`menu:${song.id}`))
      throw new Error('Song context menu opened a dialog or skipped the existing action');
    document.querySelector<HTMLElement>('[data-slot=context-menu-item]')!.click();
    await waitFor(() => actions.includes(`next:library:${song.id}`) && !document.querySelector('[data-slot=context-menu-content]'));
    rightClick();
    await waitFor(() => !!document.querySelector('[data-slot=context-menu-content]'));
    Array.from(document.querySelectorAll<HTMLElement>('[data-slot=context-menu-item]')).find(item => item.textContent === '收藏到我喜欢')!.click();
    await waitFor(() => actions.includes(`favorite:${song.id}:true`) && !document.querySelector('[data-slot=context-menu-content]'));
    rightClick();
    await waitFor(() => !!document.querySelector('[data-slot=context-menu-sub-trigger]'));
    const submenu = document.querySelector<HTMLElement>('[data-slot=context-menu-sub-trigger]')!;
    submenu.focus(); submenu.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', bubbles: true }));
    await waitFor(() => !!document.querySelector('[data-slot=context-menu-sub-content]'));
    document.querySelector<HTMLElement>('[data-slot=context-menu-sub-content] [data-slot=context-menu-item]')!.click();
    await waitFor(() => actions.includes(`add:${song.id}:${playlist.id}`) && !document.querySelector('[data-slot=context-menu-content]'));
    rightClick();
    await waitFor(() => !!document.querySelector('[data-slot=context-menu-content]'));
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    await waitFor(() => !document.querySelector('[data-slot=context-menu-content]'));
    rightClick();
    await waitFor(() => !!document.querySelector('[data-slot=context-menu-content]'));
    await new Promise(resolve => setTimeout(resolve, 25));
    checkMenuDragRegions(true);
    fixture.querySelector('.sidebar')!.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, pointerType: 'mouse', button: 0 }));
    await waitFor(() => !document.querySelector('[data-slot=context-menu-content]'));
    checkMenuDragRegions(false);
    Array.from(fixture.querySelectorAll<HTMLButtonElement>('.sidebar > button')).find(button => button.textContent?.trim() === '音乐库')!.click();
    await waitFor(() => !!fixture.querySelector('[aria-label="音乐库分类"]'));
    fixture.querySelector<HTMLButtonElement>('[aria-label="音乐库分类"] button:last-child')!.click();
    await waitFor(() => !!fixture.querySelector('.local-import'), 'Fixture local import button did not render');
    const importButton=fixture.querySelector<HTMLButtonElement>('.local-import')!;
    await new Promise(resolve => setTimeout(resolve, 25));
    importButton.dispatchEvent(new PointerEvent('pointermove', { bubbles: true, pointerType: 'mouse' }));
    await waitFor(() => !!document.querySelector('[role=tooltip]'), 'Local format tooltip did not open');
    if(!document.querySelector('[role=tooltip]')?.textContent?.includes('MP3、WAV、FLAC、AAC'))throw new Error('Missing local music format tooltip');
    importButton.click();
    await waitFor(() => actions.includes('importLocal'), 'Import button did not dispatch');
    const localPlaylist={...playlist,id:'local-folder:1',name:'本地文件夹',editable:false};
    fixtureLibrary.state = { ...fixtureLibrary.state!, playlistId: 'musxi:local', playlistName: '本地音乐', localPlaylists:[localPlaylist], connected: false };
    root.render(createElement(SmokeLibraryView, { library: fixtureLibrary, theme: 'light' }));
    await waitFor(() => Array.from(fixture.querySelectorAll('.playlist')).some(button=>button.textContent?.includes(localPlaylist.name)), 'Local folder card did not render');
    checkPlaylistText(Array.from(fixture.querySelectorAll('.playlist')).find(button=>button.textContent?.includes(localPlaylist.name))!);
    if(fixture.querySelector('.track-table'))throw new Error('Local home still shows the song table');
    const localCards=fixture.querySelectorAll<HTMLButtonElement>('.local-import-grid .playlist');
    if(!localCards[0].classList.contains('local-all') || !localCards[localCards.length-2].classList.contains('local-import')
      || !localCards[localCards.length-1].classList.contains('local-remove'))
      throw new Error('Local all/import/remove card order is incorrect');
    const removeButton=fixture.querySelector<HTMLButtonElement>('.local-remove')!;
    if(Math.abs(removeButton.getBoundingClientRect().height-importButton.getBoundingClientRect().height)>1
      || Math.abs(removeButton.getBoundingClientRect().width-importButton.getBoundingClientRect().width)>1)throw new Error('Local remove card differs from import card size');
    removeButton.click();
    await waitFor(()=>!!document.querySelector('.local-folder-options button'));
    const removeOption=document.querySelector<HTMLButtonElement>('.local-folder-options button')!;
    if(!removeOption.textContent?.includes(localPlaylist.name) || removeOption.querySelector('svg'))throw new Error('Folder removal option should contain its name without an icon');
    if(removeButton.textContent!=='移除音乐文件夹' || document.querySelector('.local-folder-dialog h2')?.textContent!=='移除音乐文件夹')throw new Error('Folder removal title is incorrect');
    removeOption.click();await waitFor(()=>actions.includes(`removeLocalFolder:${localPlaylist.id}`));
    if(!document.querySelector('.local-folder-dialog'))throw new Error('Folder removal unexpectedly closed the dialog');
    fixtureLibrary.state={...fixtureLibrary.state!,localPlaylists:[]};
    root.render(createElement(SmokeLibraryView,{library:fixtureLibrary,theme:'light'}));
    await waitFor(()=>!!document.querySelector('.local-folder-options p'));
    document.querySelector('.local-folder-dialog')!.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}));
    await waitFor(()=>!document.querySelector('.local-folder-dialog'));
    fixtureLibrary.state={...fixtureLibrary.state!,localPlaylists:[localPlaylist]};
    root.render(createElement(SmokeLibraryView,{library:fixtureLibrary,theme:'light'}));
    await waitFor(()=>fixture.querySelectorAll('.local-import-grid .playlist').length===localCards.length);
    localCards[0].click();
    await waitFor(() => !!fixture.querySelector('.song.track-row'), 'All-local playlist did not show songs');
    if(fixture.querySelector('h1')?.textContent !== '本地歌曲整合')throw new Error('All-local playlist title is incorrect');
    const allRescan=Array.from(fixture.querySelectorAll<HTMLButtonElement>('.header-actions button')).find(button=>button.textContent==='重新扫描');
    if(!allRescan || allRescan.disabled)throw new Error('All-local rescan button missing');
    allRescan.click();await waitFor(()=>actions.includes('rescanLocal:musxi:local'));
    fixture.querySelector<HTMLElement>('.song.track-row')!.dispatchEvent(new MouseEvent('click', { bubbles: true, button: 0, detail: 1 }));
    if(!actions.includes(`play:local:${song.id}`))throw new Error('All-local song playback failed');
    fixture.querySelector<HTMLButtonElement>('.back-button')!.click();
    await waitFor(() => !!fixture.querySelector('.local-all'));
    Array.from(fixture.querySelectorAll<HTMLButtonElement>('.playlist')).find(button=>button.textContent?.includes(localPlaylist.name))!.click();
    fixtureLibrary.state={...fixtureLibrary.state!,playlistId:localPlaylist.id,playlistName:localPlaylist.name};
    root.render(createElement(SmokeLibraryView, { library: fixtureLibrary, theme: 'light' }));
    await waitFor(() => !!fixture.querySelector('.song.track-row'), 'Local song did not render');
    const folderRescan=Array.from(fixture.querySelectorAll<HTMLButtonElement>('.header-actions button')).find(button=>button.textContent==='重新扫描');
    if(!folderRescan || folderRescan.disabled)throw new Error('Folder rescan button missing');
    folderRescan.click();await waitFor(()=>actions.includes(`rescanLocal:${localPlaylist.id}`));
    fixture.querySelector<HTMLElement>('.song.track-row')!.dispatchEvent(new MouseEvent('click', { bubbles: true, button: 0, detail: 1 }));
    if (!actions.includes(`play:local:${song.id}`)) throw new Error('Local click did not play offline');
    fixture.querySelector<HTMLElement>('.song.track-row')!.dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,cancelable:true,button:2,clientX:500,clientY:300}));
    await waitFor(()=>!!document.querySelector('[data-slot=context-menu-content]'));
    const localMenuItems=Array.from(document.querySelectorAll<HTMLElement>('[data-slot=context-menu-content] [role=menuitem]'));
    const removeTrackItem=localMenuItems.find(item=>item.textContent==='移除');
    if(!removeTrackItem || localMenuItems.some(item=>item.textContent==='播放'))throw new Error('Local song menu did not replace Play with Remove');
    removeTrackItem.click();await waitFor(()=>actions.includes(`removeLocalTrack:${song.id}:${localPlaylist.id}`));
    await waitFor(()=>!document.querySelector('[data-slot=context-menu-content]'));
    const localSongState=fixtureLibrary.state!;
    fixtureLibrary.state={...localSongState,tracks:[],trackCount:0,localPlaylists:[{...localPlaylist,count:0}]};
    root.render(createElement(SmokeLibraryView,{library:fixtureLibrary,theme:'light'}));
    await waitFor(()=>!fixture.querySelector('.song.track-row'));
    fixtureLibrary.state=localSongState;root.render(createElement(SmokeLibraryView,{library:fixtureLibrary,theme:'light'}));
    await waitFor(()=>!!fixture.querySelector('.song.track-row'));
    const sidebarToggle=fixture.querySelector<HTMLButtonElement>('[data-slot=sidebar-rail]')!;
    sidebarToggle.click();
    await waitFor(() => getComputedStyle(fixture.querySelector('[data-slot=sidebar]')!).visibility === 'hidden' && fixture.querySelector('.sidebar-frame')!.getBoundingClientRect().width < 1, 'Sidebar did not completely collapse');
    if(document.querySelector('[data-slot=sheet-content],[data-slot=sheet-overlay]'))throw new Error('Sidebar still uses Sheet');
    sidebarToggle.click();
    await waitFor(() => fixture.querySelector('[data-slot=sidebar]')?.getAttribute('data-state') === 'expanded' && getComputedStyle(fixture.querySelector('[data-slot=sidebar]')!).visibility === 'visible', 'Sidebar did not expand');
    fixture.querySelector<HTMLButtonElement>('.settings-nav')!.click();
    await waitFor(() => !!fixture.querySelector('.settings-content'), 'Sidebar settings navigation failed');
    fixtureLibrary.state={...fixtureLibrary.state!,connected:true,queue:[],queueSnapshot:{version:"test",count:100000,currentIndex:99999},queueCurrentId:song.id};
    root.render(createElement('section', { className:'player', style:{position:'absolute',bottom:0,right:0,left:0} },
      createElement(QueuePanel,{library:fixtureLibrary})));
    await waitFor(() => !!fixture.querySelector('[aria-label="播放列表"]'));
    fixture.querySelector<HTMLButtonElement>('[aria-label="播放列表"]')!.click();
    await waitFor(() => !!document.querySelector('[data-slot=popover-content]'));
    const queuePanel=document.querySelector<HTMLElement>('[data-slot=popover-content]')!;
    await waitFor(() => !!queuePanel.querySelector('.queue-row.current'));
    if(queuePanel.querySelector<HTMLInputElement>('.queue-pages input')?.value!=='2000' ||
       queuePanel.querySelectorAll('.queue-row').length!==50)throw new Error('Large queue opened on wrong page');
    queuePanel.querySelector<HTMLButtonElement>('.queue-pages button')!.click();
    await waitFor(() => queuePanel.querySelectorAll('.queue-row').length === 50 &&
      !queuePanel.querySelector('.queue-row.current') && queuePanel.querySelector<HTMLInputElement>('.queue-pages input')?.value==='1999');
    queuePanel.querySelector<HTMLButtonElement>('.queue-pages button:last-child')!.click();
    await waitFor(() => !!queuePanel.querySelector('.queue-row.current'));
    if(queuePanel.dataset.side!=='top' || !queuePanel.querySelector('.queue-row.current') || queuePanel.getBoundingClientRect().height<300)
      throw new Error('Queue panel is not above the button or does not mark the current song');
    if(queuePanel.querySelectorAll('.queue-row.current .queue-play rect').length!==2
      || getComputedStyle(queuePanel.querySelector('.queue-play')!).color!==getComputedStyle(queuePanel).color)
      throw new Error('Queue playback icon differs from the player controls or uses a foreign theme color');
    queuePanel.querySelector<HTMLButtonElement>('.queue-row.current .queue-play')!.click();
    await waitFor(() => actions.includes(`play:queue:${song.id}`));
    queuePanel.querySelector<HTMLButtonElement>(`.queue-row.current [aria-label="从播放列表移除 ${song.name}"]`)!.click();
    await waitFor(() => actions.includes(`remove:${song.id}`));
    queuePanel.querySelector<HTMLButtonElement>('[aria-label="清空播放列表"]')!.click();
    await waitFor(() => actions.includes('clearQueue'));
    fixtureLibrary.state={...fixtureLibrary.state!,queue:[],queueSnapshot:undefined};
    root.render(createElement('section', { className:'player', style:{position:'absolute',bottom:0,right:0,left:0} },
      createElement(QueuePanel,{library:fixtureLibrary})));
    await waitFor(() => !!document.querySelector('.queue-empty'));
    const clearQueue=document.querySelector<HTMLButtonElement>('[aria-label="清空播放列表"]')!;
    if(!clearQueue.disabled || getComputedStyle(clearQueue).cursor!=='default')
      throw new Error('Empty queue clear action displays a busy cursor');
    document.dispatchEvent(new KeyboardEvent('keydown', { key:'Escape',bubbles:true }));
    await waitFor(() => !document.querySelector('[data-slot=popover-content]'));
    const actionNotices: string[] = [];
    fixtureLibrary.state={...fixtureLibrary.state!,busy:false,accounts:[{platform:'kugou',name:'酷狗概念版',connected:true,user:'',error:''},{platform:'qq',name:'QQ 音乐',connected:false,user:'',error:''}],now:{...fixtureLibrary.state!.now,platform:'kugou',platforms:['kugou','qq'],liked:true,canFavorite:true},menu:{id:song.id,liked:true,canFavorite:true,playlists:[playlist]}};
    const renderPlayerActions = (id: string) => root.render(createElement('section', { className:'player', style:{position:'absolute',bottom:0,right:0,left:0} },
      createElement(PlayerActions,{library:fixtureLibrary,currentId:id,onNotice:text=>actionNotices.push(text),children:null})));
    renderPlayerActions(song.id);
    await waitFor(() => !!fixture.querySelector('.player-favorite'), 'Player actions did not render');
    const favorite=fixture.querySelector<HTMLButtonElement>('.player-favorite')!;
    if(getComputedStyle(favorite.querySelector('svg')!).fill!=='rgb(243, 75, 80)')throw new Error('Favorite heart is not filled red');
    favorite.click();
    await waitFor(()=>!!document.querySelector('[aria-label="收藏平台"][data-slot=popover-content]'));
    const favoriteMenu=document.querySelector<HTMLElement>('[aria-label="收藏平台"][data-slot=popover-content]')!;
    const favoriteOptions=favoriteMenu.querySelectorAll<HTMLButtonElement>('button');
    if(favoriteMenu.dataset.side!=='top' || favoriteOptions.length!==1 || favoriteOptions[0].getAttribute('aria-pressed')!=='true'
      || favoriteMenu.textContent?.includes('QQ') || favoriteMenu.textContent?.includes('网易云'))throw new Error('Favorite platform filtering, selected state or login gating failed');
    favoriteOptions[0].click();
    await waitFor(() => actions.includes(`favorite:${song.id}:false`));
    await waitFor(()=>!document.querySelector('[aria-label="收藏平台"][data-slot=popover-content]'));
    favorite.click();
    await waitFor(()=>!!document.querySelector('[aria-label="收藏平台"][data-slot=popover-content]'));
    await new Promise(resolve => setTimeout(resolve, 25));
    checkMenuDragRegions(true);
    document.querySelector('.window-bar')!.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, pointerType: 'mouse', button: 0 }));
    document.querySelector<HTMLElement>('.window-bar')!.click();
    await waitFor(()=>!document.querySelector('[aria-label="收藏平台"][data-slot=popover-content]'));
    checkMenuDragRegions(false);
    await new Promise<void>(resolve=>requestAnimationFrame(()=>requestAnimationFrame(()=>resolve())));
    fixture.querySelector<HTMLButtonElement>('[aria-label="添加当前歌曲到歌单"]')!.click();
    await waitFor(() => !!document.querySelector('.player-action-menu'), 'Player add menu did not open');
    const addMenu=document.querySelector<HTMLElement>('.player-action-menu')!;
    if(getComputedStyle(addMenu).getPropertyValue('-webkit-app-region')!=='no-drag')
      throw new Error('Player menu does not exclude overlapping window drag regions');
    if(addMenu.dataset.side!=='top')throw new Error('Player add menu is not above its trigger');
    if(addMenu.getBoundingClientRect().bottom-addMenu.lastElementChild!.getBoundingClientRect().bottom>12)
      throw new Error('Player add menu has excess blank space below its contents');
    addMenu.querySelector<HTMLButtonElement>('button')!.click();
    await waitFor(() => actions.includes(`add:${song.id}:${playlist.id}`));
    await waitFor(() => !document.querySelector('.player-action-menu'), 'Player add menu did not close');
    await new Promise(resolve => setTimeout(resolve, 50));
    fixture.querySelector<HTMLButtonElement>('[aria-label^="播放顺序："]')!.click();
    await waitFor(() => !!document.querySelector('.player-action-menu'), 'Playback order menu did not open');
    const orderButtons=document.querySelectorAll<HTMLButtonElement>('.player-action-menu button');
    if(orderButtons.length!==3)throw new Error('Playback order options missing');
    if(document.querySelector('.player-action-menu')!.getBoundingClientRect().bottom-orderButtons[2].getBoundingClientRect().bottom>12)
      throw new Error('Playback order menu has excess blank space below its contents');
    orderButtons[2].click();
    await waitFor(() => actions.includes('order:repeat-one'), 'Playback order did not dispatch');
    await waitFor(() => !document.querySelector('.player-action-menu'));
    await new Promise(resolve=>setTimeout(resolve,50));
    fixtureLibrary.state={...fixtureLibrary.state!,qualities:{id:song.id,current:'128',options:[{id:'128',name:'标准 · 128 kbps'},{id:'320',name:'高品质 · 320 kbps'},{id:'netease:hires',name:'Hi-Res'}]}};
    renderPlayerActions(song.id);
    await new Promise(resolve=>setTimeout(resolve,25));
    fixture.querySelector<HTMLButtonElement>('[aria-label="音质选择"]')!.click();
    await waitFor(() => !!document.querySelector('.player-action-menu'));
    const qualityMenu=document.querySelector<HTMLElement>('.player-action-menu')!;
    if(qualityMenu.dataset.side!=='top' || qualityMenu.getBoundingClientRect().bottom-qualityMenu.lastElementChild!.getBoundingClientRect().bottom>12)
      throw new Error('Quality menu is not compact and above the trigger');
    qualityMenu.querySelectorAll<HTMLButtonElement>('button')[2].click();
    await waitFor(() => actions.includes(`quality:${song.id}:netease:hires`));
    await waitFor(() => !document.querySelector('.player-action-menu'));
    await new Promise(resolve=>setTimeout(resolve,50));
    renderPlayerActions('local:fixture');
    await waitFor(() => fixture.querySelector('.player-favorite')?.getAttribute('aria-label')==='收藏当前歌曲');
    await new Promise(resolve=>setTimeout(resolve,25));
    fixture.querySelector<HTMLButtonElement>('.player-favorite')!.click();
    fixture.querySelector<HTMLButtonElement>('[aria-label="添加当前歌曲到歌单"]')!.click();
    if(actionNotices.length!==2 || actionNotices.some(text=>text!=='本地歌曲无法收藏和添加到歌单') || document.querySelector('.player-action-menu'))
      throw new Error('Local player actions do not show the unsupported notice');
    fixture.querySelector<HTMLButtonElement>('[aria-label="音质选择"]')!.click();
    await waitFor(() => !!document.querySelector('.player-action-menu'));
    if(!document.querySelector('.player-action-menu')?.textContent?.includes('原始音质'))throw new Error('Local quality menu does not use original quality');
    document.querySelector<HTMLButtonElement>('.player-action-menu button')!.click();
    fixtureLibrary.state={...fixtureLibrary.state!,recent:[{...song,platform:'qq',platforms:['netease','kugou','qq']}]};
    root.render(createElement(SmokeLibraryView,{library:fixtureLibrary,theme:'light'}));
    await waitFor(()=>!!fixture.querySelector('.sidebar'));
    Array.from(fixture.querySelectorAll<HTMLButtonElement>('.sidebar button')).find(button=>button.textContent?.includes('最近播放'))!.click();
    await waitFor(()=>fixture.querySelectorAll('.song-platform-tag').length===3, 'Recent song did not expose all three platform tags');
    if(JSON.stringify(Array.from(fixture.querySelectorAll('.song-platform-tag')).map(tag=>tag.textContent))!==JSON.stringify(['网易云','酷狗','QQ']))throw new Error('Recent history did not display all supported platforms');
    const avatar='data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aT9sAAAAASUVORK5CYII=';
    for(const platform of ['netease','qq','kugou'] as const) {
      fixtureLibrary.state={...fixtureLibrary.state!,avatar:'',accounts:[{platform,name:platform,connected:true,user:'Avatar fixture',error:'',avatar,membership:{name:'VIP fixture',expiresAt:1800000000000}}]};
      root.render(createElement(AccountDialog,{key:platform,open:true,onOpenChange:()=>{},initialPlatform:platform,library:fixtureLibrary}));
      await waitFor(()=>document.querySelector<HTMLImageElement>('.account-user-avatar img')?.src===avatar);
      await Promise.allSettled((document.querySelector('.close-dialog')?.getAnimations() ?? []).map(a=>a.finished));
      const box=document.querySelector<HTMLElement>('.account-user-avatar')!.getBoundingClientRect();
      if(box.width!==80 || box.height!==80)throw new Error('Account avatar is not an 80px square');
      await waitFor(()=>document.querySelector('.account-membership')?.textContent?.includes('到期')===true);
      const membershipBox=document.querySelector('.account-membership')!.getBoundingClientRect();
      if(membershipBox.top<box.bottom || Math.abs((membershipBox.left+membershipBox.right)/2-(box.left+box.right)/2)>1)
        throw new Error('Account membership is not centered below its avatar');
      fixtureLibrary.state={...fixtureLibrary.state!,accounts:[{platform,name:platform,connected:true,user:'Avatar fixture',error:'',avatar:''}]};
      root.render(createElement(AccountDialog,{key:platform,open:true,onOpenChange:()=>{},initialPlatform:platform,library:fixtureLibrary}));
      await waitFor(()=>!!document.querySelector('.account-user-avatar') && !document.querySelector('.account-user-avatar img'));
      if(document.querySelector('.account-membership')?.textContent!=='会员状态暂不可用')throw new Error('Unknown membership became a nonmember');
    }
    const renderMessages = (text: string, token?: string, preview=false) => root.render(
      createElement('section', {className:'app-shell',style:{position:'absolute',inset:0}},
        createElement('div',{className:'player',style:{position:'absolute',bottom:0,left:0,right:0,height:110}},
          preview && createElement('div',{className:'player-floating-actions'})),
        createElement('div',{className:'floating-notice-layer'},
          preview && createElement('div',{className:'update-notice'},'发现新版本'),
          createElement(MessageAlerts,{messages:{notice:{text,token}}}))));
    renderMessages('播放队列为空');
    await waitFor(() => !!fixture.querySelector('[data-slot=alert]'), 'shadcn Alert did not display');
    await Promise.allSettled((fixture.querySelector('[data-slot=alert]')?.getAnimations() ?? []).map(a=>a.finished));
    const alertBounds=fixture.querySelector('[data-slot=alert]')!.getBoundingClientRect();
    const playerBounds=fixture.querySelector('.player')!.getBoundingClientRect();
    if(Math.abs(playerBounds.top-alertBounds.bottom-12)>1 || Math.abs(playerBounds.right-alertBounds.right-24)>1)
      throw new Error('Message is not above the player at the bottom right');
    await new Promise(resolve => setTimeout(resolve, 1500));
    renderMessages('播放队列为空');
    await new Promise(resolve => setTimeout(resolve, 1700));
    if(fixture.querySelector('[data-slot=alert]'))throw new Error('Message did not expire, or polling restarted its timer');
    renderMessages('已是最新版本', '1');
    await waitFor(() => !!fixture.querySelector('[data-slot=alert]'));
    const firstCheck = fixture.querySelector('[data-slot=alert]');
    renderMessages('已是最新版本', '2');
    await waitFor(() => !firstCheck?.isConnected && fixture.querySelector('[data-slot=alert-description]')?.textContent === '已是最新版本',
      'Repeated extension update did not renew its notification');
    renderMessages('导入完成', undefined, true);
    await waitFor(() => Array.from(fixture.querySelectorAll('[data-slot=alert-description]')).some(item => item.textContent === '导入完成'), 'New message did not display');
    await Promise.allSettled(Array.from(fixture.querySelectorAll('.message-alerts [data-slot=alert]')).flatMap(el => el.getAnimations().map(a=>a.finished)));
    const notice=fixture.querySelector('.update-notice')!.getBoundingClientRect();
    const alerts=fixture.querySelector('.message-alerts')!.getBoundingClientRect();
    if(alerts.bottom>=notice.top || notice.bottom>playerBounds.top-76+1)
      throw new Error('Wallpaper preview overlaps update or transient notices');
  } finally { root.unmount(); fixture.remove(); }
}

async function verifyShellAndReload(prefix: string) {
  const settingsTab = (label: string) => Array.from(document.querySelectorAll<HTMLButtonElement>('.settings-sections button'))
    .find(button => button.textContent?.trim() === label);
  document.querySelector<HTMLButtonElement>('button[aria-label="扩展"]')!.click();
  await waitFor(() => !!document.querySelector('.wallpaper-extension-card'), 'Built-in wallpaper extension is missing');
  if (document.querySelector('.extension-card')) throw new Error('Floating widgets still appear as an extension');
  await waitFor(() => !!document.querySelector('.extensions-header .header-actions .local-extension-import:enabled'),
    'Local extension import did not appear in the page header');
  if (document.querySelector('.local-extension-status [role=alert]') || document.querySelector('.local-extension-packages'))
    throw new Error('The local extension overview did not load as individual cards');
  const localPackages = await native.extensions.packages.list();
  if (document.querySelectorAll('.extension-card-grid > .local-extension-card').length !== localPackages.length)
    throw new Error('Local extension packages do not share the wallpaper card grid');
  document.querySelector<HTMLButtonElement>('.settings-nav')!.click();
  await waitFor(() => !!settingsTab('关于与更新'), 'Settings tabs are missing');
  if (document.querySelectorAll('.settings-sections button').length !== 5 || settingsTab('全屏应用内悬浮组件'))
    throw new Error('Independent overlay settings category remains');
  settingsTab('歌词与组件')!.click();
  await waitFor(() => !!document.querySelector('.lyrics-settings + .fullscreen-app-overlay-settings'), 'Lyrics and widgets were not merged');
  if (!(await native.fullscreenAppOverlay.getState()).enabled) throw new Error('Floating widgets are not always available');
  settingsTab('快捷键')!.click();
  await waitFor(() => document.querySelectorAll('.shortcut-binding').length === shortcutActions.length, 'Widget shortcut rows are missing');
  // Smoke disables network access for both tagged releases and development builds.
  settingsTab('关于与更新')!.click();
  await waitFor(() => !!document.querySelector('.update-settings .update-status'), 'Update settings did not load');
  const updates = await native.updates.getState();
  if (updates.result !== (updates.current.releaseBuild ? 'not_checked' : 'development_build') || updates.automaticCheckEnabled
    || document.querySelector('.update-notice') || document.querySelector('.update-primary')
    || (!updates.current.releaseBuild && !document.querySelector('.update-status')?.textContent?.includes('开发版本'))
    || !document.querySelector('.update-current')?.textContent?.includes(updates.current.version))
    throw new Error('Network-disabled update settings are incorrect');
  settingsTab('播放')!.click();
  await waitFor(() => !!document.querySelector('#audio-output-device'), 'Playback settings did not load');
  if (document.querySelector('.settings-content h2'))
    throw new Error('Playback settings structure is incorrect');
  const qualityControl = document.querySelector<HTMLElement>('#default-audio-quality');
  let qualityOptionCount = 0;
  if (qualityControl?.getAttribute('role') === 'combobox') {
    qualityControl.click();
    await waitFor(() => {
      if (qualityControl.getAttribute('aria-expanded') !== 'true') return false;
      const listboxId = qualityControl.getAttribute('aria-controls');
      const listbox = listboxId ? document.getElementById(listboxId) : document.querySelector('[role="listbox"]');
      qualityOptionCount = listbox?.querySelectorAll('[role="option"]').length ?? 0;
      return qualityOptionCount > 0;
    }, 'Audio quality options did not open');
    const listboxId = qualityControl.getAttribute('aria-controls');
    const listbox = listboxId ? document.getElementById(listboxId) : document.querySelector('[role="listbox"]');
    // OSR can have a DOM active element without matching the :focus pseudo-class.
    await waitFor(() => !!listbox?.contains(document.activeElement) &&
      document.activeElement?.getAttribute('role') === 'option', 'Audio quality option did not receive focus');
    const focused = document.activeElement as HTMLElement;
    const other = Array.from(listbox!.querySelectorAll<HTMLElement>('[role="option"]:enabled'))
      .find(option => option !== focused);
    if (!other) throw new Error('No alternative audio quality option');
    other.dispatchEvent(new MouseEvent('mouseover', { bubbles: true }));
    await new Promise(resolve => setTimeout(resolve, 40));
    if (document.activeElement !== focused || focused.tabIndex !== 0 || other.tabIndex !== -1)
      throw new Error('Hover changed the keyboard selection');
    focused.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
    await waitFor(() => {
      const remainingListbox = listboxId ? document.getElementById(listboxId) : document.querySelector('[role="listbox"]');
      return qualityControl.getAttribute('aria-expanded') === 'false' && !remainingListbox;
    }, 'Audio quality options did not close');
  } else {
    qualityOptionCount = document.querySelectorAll('#default-audio-quality option').length;
  }
  if (qualityOptionCount !== 4)
    throw new Error('Playback settings structure is incorrect');
  settingsTab('快捷键')!.click();
  await waitFor(() => document.querySelectorAll('.shortcut-binding').length === shortcutActions.length && !document.querySelector<HTMLButtonElement>('.shortcut-binding')?.disabled, 'Shortcut settings did not load');
  await checkFixedPageHeader(document);
  const originalVolume = (await native.player.getState()).volumePercent;
  const shortcutBinding = (id: string) => document.querySelector<HTMLButtonElement>(`[aria-labelledby="shortcut-${id} shortcut-value-${id}"]`)!;
  const startRecording = async (id: string) => {
    await waitFor(() => shortcutBinding(id)?.disabled === false, 'Shortcut binding still disabled: ' + id);
    const binding = shortcutBinding(id);
    binding.focus();
    binding.click();
    await waitFor(() => binding.getAttribute('aria-pressed') === 'true' && binding.textContent === '请按下要绑定快捷键',
      'Shortcut recorder did not start: ' + id);
  };
  const bind = async (id: string, code: string, key: string) => {
    await startRecording(id);
    window.dispatchEvent(new KeyboardEvent('keydown', { code, key, bubbles: true, cancelable: true }));
    window.dispatchEvent(new KeyboardEvent('keyup', { code, key, bubbles: true, cancelable: true }));
    await waitFor(() => !document.querySelector('.shortcut-binding[aria-pressed=true]'), 'Shortcut recording did not finish');
  };
  try {
    if ((await native.shortcuts.getState()).global || Array.from(document.querySelectorAll('.shortcut-binding')).some(button => button.textContent !== '未绑定')) throw new Error('Shortcuts have unwanted defaults');
    await bind('volumeUp', 'F9', 'F9');
    if ((await native.shortcuts.getState()).bindings.volumeUp?.key !== 120) throw new Error('Shortcut recording was not saved');
    await native.player.setVolume(40);
    document.body.dispatchEvent(new KeyboardEvent('keydown', { key:'F9', code:'F9', bubbles:true, cancelable:true }));
    await waitFor(() => document.querySelector('#volume')?.textContent === '45%', 'Local shortcut did not execute');
    document.body.dispatchEvent(new KeyboardEvent('keydown', { key:'F9', code:'F9', repeat:true, bubbles:true, cancelable:true }));
    await new Promise(resolve => setTimeout(resolve, 50));
    if ((await native.player.getState()).volumePercent !== 45) throw new Error('Shortcut autorepeat was not ignored');
    await bind('volumeDown', 'F9', 'F9');
    if ((await native.shortcuts.getState()).bindings.volumeDown || !document.querySelector('.shortcut-settings [role=alert]')?.textContent?.includes('已用于')) throw new Error('Duplicate shortcut overwrote a binding');
    const setting = await native.shortcuts.getState();
    await native.shortcuts.setSettings({ ...setting, global: true });
    await native.shortcuts.suspend(true, false);
    if (!(await native.shortcuts.getState()).suspended) throw new Error('Global shortcuts did not suspend for recording');
    await native.shortcuts.suspend(false, false);
    await native.shortcuts.setSettings({ ...setting, global: false });
    const nativeSpaces: KeyboardEvent[] = [];
    const observeSpace = (event: KeyboardEvent) => { if (event.keyCode === 32) nativeSpaces.push(event); };
    window.addEventListener('keydown', observeSpace, true); window.addEventListener('keyup', observeSpace, true);
    try {
      const binding = shortcutBinding('playPause');
      await startRecording('playPause');
      await request(window as unknown as CefTransport, 'test.pressSpace', {});
      await waitFor(() => binding.textContent === 'Space', 'Native CEF Space key was not recorded');
      if (nativeSpaces.length !== 2 || nativeSpaces.some(event => !event.isTrusted)
        || (await native.shortcuts.getState()).bindings.playPause?.key !== 32) throw new Error('Space test did not use native CEF keyboard input');
    } finally { window.removeEventListener('keydown', observeSpace, true); window.removeEventListener('keyup', observeSpace, true); }
    await startRecording('volumeDown');
    window.dispatchEvent(new KeyboardEvent('keydown', { key:' ', code:'', keyCode:32, ctrlKey:true, bubbles:true, cancelable:true }));
    window.dispatchEvent(new KeyboardEvent('keyup', { key:'Control', code:'', keyCode:17, bubbles:true, cancelable:true }));
    await new Promise(resolve => setTimeout(resolve, 50));
    if (!document.querySelector('.shortcut-binding[aria-pressed=true]')) throw new Error('Modifier release prematurely finished recording');
    window.dispatchEvent(new KeyboardEvent('keyup', { key:' ', code:'', keyCode:32, bubbles:true, cancelable:true }));
    await waitFor(() => !document.querySelector('.shortcut-binding[aria-pressed=true]'));
    const spaceCombo = (await native.shortcuts.getState()).bindings.volumeDown;
    if (spaceCombo?.key !== 32 || spaceCombo.modifiers !== 2) throw new Error('Space combination lost its original modifiers');
    const reset = Array.from(document.querySelectorAll<HTMLButtonElement>('.shortcut-settings button')).find(button => button.textContent === '恢复默认')!;
    reset.click();await waitFor(() => !!document.querySelector('[role=dialog]'));
    Array.from(document.querySelectorAll<HTMLButtonElement>('[role=dialog] button')).find(button => button.textContent === '确认恢复')!.click();
    await waitFor(() => !document.querySelector('[role=dialog]'));
    const cleared = await native.shortcuts.getState();
    if (cleared.global || Object.values(cleared.bindings).some(Boolean)) throw new Error('Restore defaults did not clear shortcuts');
  } finally { await native.player.setVolume(originalVolume); }
  settingsTab('歌词与组件')!.click();
  await waitFor(() => !!document.querySelector('.lyrics-preview'), 'Lyrics settings did not load');
  const savedLyrics = localStorage.getItem('musxi-lyrics-display');
  try {
    const colors=document.querySelectorAll<HTMLButtonElement>('[aria-labelledby=lyrics-color-label] button');
    if(colors.length!==2)throw new Error('Lyrics color options are missing');
    colors[1].click();
    await waitFor(()=>colors[1].getAttribute('aria-pressed')==='true' && JSON.parse(localStorage.getItem('musxi-lyrics-display') || '{}').colorMode==='cover', 'Cover lyric color was not saved');
    colors[0].click();
    await waitFor(()=>colors[0].getAttribute('aria-pressed')==='true' && JSON.parse(localStorage.getItem('musxi-lyrics-display') || '{}').colorMode==='theme', 'Theme lyric color was not saved');
    const left = document.querySelector<HTMLButtonElement>('[aria-labelledby=lyrics-alignment-label] button')!;
    left.click();
    await waitFor(() => getComputedStyle(document.querySelector('.lyrics-preview')!).textAlign === 'left', 'Lyrics alignment did not update');
    const font = document.querySelector<HTMLInputElement>('#lyrics-font-size')!;
    const previewSize = document.querySelector('.lyrics-preview')!.getBoundingClientRect();
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(font, '32');
    font.dispatchEvent(new Event('input', { bubbles:true }));
    await waitFor(() => { const style=getComputedStyle(document.querySelector('.lyrics-preview')!);return style.fontSize === '32px' && style.textAlign === 'left'; }, 'Lyrics preview did not reflect display settings');
    const resizedPreview = document.querySelector('.lyrics-preview')!.getBoundingClientRect();
    if (resizedPreview.width !== previewSize.width || resizedPreview.height !== previewSize.height) throw new Error('Lyrics preview background resized with the font');
    if (JSON.parse(localStorage.getItem('musxi-lyrics-display') || '{}').fontSize !== 32) throw new Error('Lyrics display settings were not saved');
  } finally {
    if (savedLyrics === null) localStorage.removeItem('musxi-lyrics-display'); else localStorage.setItem('musxi-lyrics-display', savedLyrics);
    window.dispatchEvent(new Event('musxi-lyrics-display'));
  }
  settingsTab('外观')!.click();
  // Tone buttons share .appearance-segment; only the mode group is under test here.
  const modeSegments = '[aria-labelledby=appearance-mode-label] .appearance-segment';
  await waitFor(() => document.querySelectorAll(modeSegments).length === 3);
  const cards = document.querySelectorAll<HTMLButtonElement>(modeSegments);
  const toggle = document.querySelector<HTMLButtonElement>('.appearance-switch')!;
  if (toggle.getAttribute('aria-checked') === 'true') {
    toggle.click();
    await waitFor(() => toggle.getAttribute('aria-checked') === 'false');
  }
  cards[0].click();
  await waitFor(() => document.documentElement.dataset.theme === 'light');
  if (!document.querySelector<HTMLInputElement>('.appearance-slider')?.disabled) throw new Error('Disabled transparency must keep a disabled slider visible');
  toggle.click();
  await waitFor(() => document.documentElement.dataset.theme === 'glass-light' && cards[0].getAttribute('aria-pressed') === 'true');
  cards[1].click();
  await waitFor(() => document.documentElement.dataset.theme === 'glass' && cards[1].getAttribute('aria-pressed') === 'true');
  toggle.click();
  await waitFor(() => document.documentElement.dataset.theme === 'dark');
  cards[2].click();
  await waitFor(() => document.documentElement.dataset.theme === (matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light')
    && localStorage.getItem('musxi-appearance-mode') === 'system');
  cards[0].click();
  await waitFor(() => document.documentElement.dataset.theme === 'light');
  const state = await native.player.getState();

  const windowState = await native.window.getState();
  if (windowState.enabled) {
    const settledWindowSize=async () => {
      const size=await request(window as unknown as CefTransport,'test.windowSize',{}) as { width:number; height:number };
      await waitFor(() => window.innerHeight===size.height && window.innerWidth===size.width, `CEF viewport did not match native ${size.width}x${size.height}`);
      return size;
    };
    const expandedSize=await settledWindowSize();
    const expandedHeight=expandedSize.height;
    const expandedWidth=expandedSize.width;
    const resizeTest=(stage:string,width:number,height:number)=>request(window as unknown as CefTransport,'test.resizeWindow',{stage,width,height});
    const resizeAlpha=async(x:number,y:number)=>Number(await request(window as unknown as CefTransport,'test.pixelAlpha',{x,y}));
    const checkResizeCorners=async()=>{
      const size=await request(window as unknown as CefTransport,'test.windowSize',{}) as {width:number;height:number};
      for(const [x,y] of [[0,0],[size.width-1,0],[0,size.height-1],[size.width-1,size.height-1]])
        if(await resizeAlpha(x,y)!==0)throw new Error('Interactive resize lost a window corner');
    };
    const resizeTheme=document.documentElement.dataset.theme;
    const resizeOpacity=document.documentElement.style.getPropertyValue('--background-opacity');
    const resizeDockOpacity=document.documentElement.style.getPropertyValue('--player-background-opacity');
    const timeAxis=document.querySelector('.player-progress')!.getBoundingClientRect();
    try {
      await resizeTest('begin',Math.max(800,expandedWidth-64),Math.max(560,expandedHeight-40));
      await resizeTest('update',expandedWidth+64,expandedHeight+40);
      await new Promise(resolve=>setTimeout(resolve,80));
      if(window.innerWidth!==expandedWidth || window.innerHeight!==expandedHeight
        || document.querySelector('.player-progress')!.getBoundingClientRect().top!==timeAxis.top)
        throw new Error('Window contents reflowed during interactive resize');
      const background=await request(window as unknown as CefTransport,'test.pixelAlpha',{x:Math.floor(expandedWidth/2),y:20});
      if(await request(window as unknown as CefTransport,'test.pixelAlpha',{x:expandedWidth+16,y:20})!==background)
        throw new Error('Expanded resize area did not preserve the page background alpha');
      await checkResizeCorners();
      for(const [x,y] of [[expandedWidth-1,0],[expandedWidth-1,expandedHeight-1],[0,expandedHeight-1]])
        if(await resizeAlpha(x,y)!==255)throw new Error('Old viewport corners left a gap inside the enlarged window');
      await resizeTest('update',Math.max(800,expandedWidth-32),Math.max(560,expandedHeight-32));
      await checkResizeCorners();
      document.documentElement.dataset.theme='glass-light';
      document.documentElement.style.setProperty('--background-opacity','0.5');
      document.documentElement.style.setProperty('--player-background-opacity','0.5');
      const glassDeadline=Date.now()+2000;
      while(Math.abs(await resizeAlpha(Math.floor(expandedWidth/2),20)-128)>1) {
        if(Date.now()>glassDeadline)throw new Error('Translucent resize frame did not arrive');
        await new Promise(resolve=>setTimeout(resolve,20));
      }
      await resizeTest('update',expandedWidth+64,expandedHeight+40);
      await checkResizeCorners();
      for(const [x,y] of [[expandedWidth-1,0],[expandedWidth-1,expandedHeight-1],[0,expandedHeight-1],[expandedWidth+16,20]])
        if(Math.abs(await resizeAlpha(x,y)-128)>1)throw new Error('Resize seam changed the translucent background opacity');
      await resizeTest('end',Math.max(800,expandedWidth-64),Math.max(560,expandedHeight-40));
      const finalSize=await settledWindowSize();
      if(finalSize.width===expandedWidth && finalSize.height===expandedHeight)throw new Error('Resize release did not apply the final layout');
    } finally {
      if(resizeTheme===undefined)delete document.documentElement.dataset.theme;else document.documentElement.dataset.theme=resizeTheme;
      if(resizeOpacity)document.documentElement.style.setProperty('--background-opacity',resizeOpacity);
      else document.documentElement.style.removeProperty('--background-opacity');
      if(resizeDockOpacity)document.documentElement.style.setProperty('--player-background-opacity',resizeDockOpacity);
      else document.documentElement.style.removeProperty('--player-background-opacity');
      try {await resizeTest('end',expandedWidth,expandedHeight);}
      catch {await resizeTest('begin',expandedWidth,expandedHeight);await resizeTest('end',expandedWidth,expandedHeight);}
      await settledWindowSize();
    }
    const playerDock=document.querySelector<HTMLElement>('.player')!;
    const appShell=document.querySelector<HTMLElement>('.app-shell')!;
    await verifyTopbar(appShell);
    const { width, height, margin } = appShell.style;
    try {
      for(const [width,height] of [[800,560],[900,560],[expandedWidth,expandedHeight]]) {
        appShell.style.width=`${width}px`;appShell.style.height=`${height}px`;appShell.style.margin='0';
        await new Promise(resolve=>requestAnimationFrame(()=>resolve(undefined)));
        if(getComputedStyle(playerDock).getPropertyValue('-webkit-app-region').trim()!=='no-drag')
          throw new Error('Resized player dock can be intercepted by native window dragging');
        for(const control of Array.from(playerDock.querySelectorAll<HTMLElement>('button,input'))) {
          if(!control.getClientRects().length || control.closest('[inert]'))continue;
          const bounds=control.getBoundingClientRect();
          if(bounds.width<=0 || bounds.height<=0)continue;
          const hit=document.elementFromPoint(bounds.left+bounds.width/2,bounds.top+bounds.height/2);
          if(!hit || !control.contains(hit))throw new Error(`Resized player control is blocked: ${control.getAttribute('aria-label')}`);
        }
      }
    } finally {
      Object.assign(appShell.style, { width, height, margin });
    }
    // Finish repainting the restored viewport before measuring native animation frames.
    await new Promise<void>(resolve => requestAnimationFrame(() => requestAnimationFrame(() => resolve())));
    const settingsPage=document.querySelector('.settings-content');
    const rail=document.querySelector<HTMLElement>('.player-rail')!;
    const railBounds=rail.getBoundingClientRect();
    const railSpansViewport=(width:number)=>Math.abs(width-window.innerWidth)<=1;
    if(rail.children.length || getComputedStyle(rail).backgroundColor!=='rgba(0, 0, 0, 0)'
      || getComputedStyle(rail).cursor!=='n-resize' || !railSpansViewport(railBounds.width)
      || document.elementFromPoint(railBounds.width/4,railBounds.top+8)!==rail)
      throw new Error('Player collapse rail is visible, blocked or not across the dock edge');
    await verifyCompactWindowAnimation();
    const collapseWindow=async () => {
      document.querySelector<HTMLButtonElement>('[aria-label="收起主界面"]')!.click();
      await waitFor(() => !!document.querySelector('.compact-player') && window.innerHeight<200, `Window did not collapse (${window.innerHeight}px)`);
      if(document.querySelector('.window-bar') || getComputedStyle(document.querySelector('.app-body')!).display!=='none'
        || !document.querySelector('#playback') || document.querySelector('.settings-content')!==settingsPage)
        throw new Error('Compact mode did not preserve the page or hide window controls');
      const player=document.querySelector('.player')!.getBoundingClientRect();
      const expand=document.querySelector('[aria-label="展开主界面"]')!.getBoundingClientRect();
      if(player.bottom>window.innerHeight+1 || expand.top<0 || Math.abs(player.top-16)>1
        || !railSpansViewport(expand.width) || getComputedStyle(rail).cursor!=='s-resize')
        throw new Error('Compact player or expand control is clipped');
      if(!(await native.window.getState()).compact)throw new Error('Native window did not enter compact mode');
    };
    await collapseWindow();
    document.querySelector<HTMLButtonElement>('[aria-label="播放列表"]')!.click();
    await waitFor(() => !document.querySelector('.compact-player') && !document.querySelector('.player-rail:disabled') && window.innerHeight===expandedHeight
      && !!document.querySelector('[data-slot=popover-content]'), 'Queue did not expand the compact window');
    document.dispatchEvent(new KeyboardEvent('keydown', { key:'Escape', bubbles:true }));
    await waitFor(() => !document.querySelector('[data-slot=popover-content]'));
    if(window.innerWidth!==expandedWidth)throw new Error('Expanded window width changed');
    await collapseWindow();
    document.querySelector<HTMLButtonElement>('[aria-label="展开主界面"]')!.click();
    await waitFor(() => !document.querySelector('.compact-player') && !document.querySelector('.player-rail:disabled') && window.innerHeight===expandedHeight, 'Window did not restore its original height');
    try { await native.window.setCompact(true,0);throw new Error('Invalid compact height accepted'); }
    catch(error) { if(!(error instanceof Error) || !error.message.includes('Invalid compact window parameters'))throw error; }
    document.querySelector<HTMLButtonElement>('.window-close')!.click();
    await waitFor(() => !!document.querySelector('[data-slot=dialog-content]'));
    const dialog = document.querySelector<HTMLElement>('[data-slot=dialog-content]')!;
    const buttons = dialog.querySelectorAll<HTMLButtonElement>('[data-slot=button]');
    if (!dialog.textContent?.includes('是否把 Musxi Player 最小化到托盘？')
      || buttons.length !== 2 || buttons[0].textContent !== '退出' || buttons[1].textContent !== '最小化'
      || document.activeElement !== buttons[1]) throw new Error('Incorrect shadcn close confirmation');
    dialog.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    await waitFor(() => !document.querySelector('[data-slot=dialog-content]'));
    toggle.click();
    await waitFor(() => document.documentElement.dataset.theme === 'glass-light');
    const slider = document.querySelector<HTMLInputElement>('.appearance-slider');
    if (!slider || slider.min !== '0' || slider.max !== '100') throw new Error('Missing transparency range');
    const saved = slider.value;
    const setRange = (value: number) => {
      Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(slider, String(value));
      slider.dispatchEvent(new Event('input', { bubbles: true }));
    };
    const pixel = (x: number, y: number) => request(window as unknown as CefTransport, 'test.pixelAlpha', { x, y });
    // Exercise repeated alpha transitions only in the guarded paint smoke test.
    const levels = new URLSearchParams(location.search).has('verifyPaint')
      ? Array.from({ length: 5 }, () => [0, 25, 50, 75, 100, 75, 50, 25]).flat()
      : [0, 50, 100];
    for (const themeCard of [cards[0], cards[1]]) {
      themeCard.click();
      await waitFor(() => document.documentElement.dataset.theme === (themeCard === cards[0] ? 'glass-light' : 'glass'));
      for (const value of levels) {
        setRange(value);
        await waitFor(() => document.documentElement.style.getPropertyValue('--background-opacity') === String(1 - value / 100));
        const end = Date.now() + 3000;
        const expected = Math.round(255 * (1 - value / 100));
        // Verify the background and header at the same opacity before checking the card.
        const points = [
          [window.innerWidth - 24, Math.round(window.innerHeight * .65)],
          [window.innerWidth - 60, 70], [window.innerWidth - 160, 16], [10, 16],
        ];
        while (true) {
          const alphas = await Promise.all(points.map(([x, y]) => pixel(x, y)));
          const mismatch = alphas.findIndex(alpha => Math.abs(Number(alpha) - expected) > 1);
          if (mismatch < 0) break;
          if (Date.now() > end) {
            throw new Error(`Transparency differs at ${points[mismatch]}: ${alphas[mismatch]}, expected ${expected}`);
          }
          await new Promise(resolve => requestAnimationFrame(resolve));
        }
        const preview = themeCard.getBoundingClientRect();
        // The theme button can still be transitioning after the background has settled.
        while (await pixel(Math.round(preview.left + 10), Math.round(preview.top + 10)) !== 255) {
          if (Date.now() > end) throw new Error('Transparency faded controls');
          await new Promise(resolve => requestAnimationFrame(resolve));
        }
      }
    }
    setRange(Number(saved));
    cards[0].click();
    await waitFor(() => document.documentElement.dataset.theme === 'glass-light');
    toggle.click();
    await waitFor(() => document.documentElement.dataset.theme === 'light' && document.querySelector<HTMLInputElement>('.appearance-slider')?.disabled === true);
    toggle.click();
    await waitFor(() => document.querySelector<HTMLInputElement>('.appearance-slider')?.value === saved);
    toggle.click();
    await waitFor(() => document.documentElement.dataset.theme === 'light');
    const maximized = await native.window.maximize();
    if (!maximized.maximized) throw new Error('Test window did not maximize');
    await waitFor(() => window.innerHeight>expandedHeight, 'Maximized window did not resize');
    const maximizedHeight=(await settledWindowSize()).height;
    await collapseWindow();
    document.querySelector<HTMLButtonElement>('[aria-label="展开主界面"]')!.click();
    await waitFor(() => !document.querySelector('.compact-player') && !document.querySelector('.player-rail:disabled') && window.innerHeight===maximizedHeight, 'Window did not restore maximized height')
      .catch(async error => { throw new Error(`${error.message}: ${window.innerHeight}/${maximizedHeight}, ${JSON.stringify(await native.window.getState())}`); });
    if(!(await native.window.getState()).maximized)throw new Error('Compact mode did not restore maximized state');
    const restored = await native.window.maximize();
    if (restored.maximized) throw new Error('Test window did not restore');
    await waitFor(() => window.innerHeight===expandedHeight, 'Normal viewport did not finish restoring')
      .catch(async error => { throw new Error(`${error.message}: viewport=${window.innerWidth}x${window.innerHeight}, expected=${expandedWidth}x${expandedHeight}, native=${JSON.stringify(await request(window as unknown as CefTransport,'test.windowSize',{}))}`); });
    await native.window.setTheme('glass-light');
    await native.window.setTheme('glass');
    await native.window.setTheme('light');
  }
  if (!document.querySelector('#playback') || !document.querySelector('#volume')?.textContent?.includes(`${state.volumePercent}%`))
    throw new Error('React state was not rendered');
  if (!window.name.startsWith(prefix)) {
    const host = window as unknown as CefTransport;
    for (const [command, params, expected] of [
      ['player.pause', {}, 409], ['player.resume', {}, 409], ['player.seek', { positionMs: 10 }, 409],
      ['player.setVolume', { volumePercent: 101 }, 400], ['player.seek', { positionMs: -1 }, 400],
      ['player.seek', { positionMs: 1.5 }, 400], ['player.pause', { bad: true }, 400]
      ,['window.setTheme', { theme: 'invalid' }, 400], ['window.close', { bad: true }, 400], ['window.unknown', {}, 404]
      ,['library.play', { source: 'library', id: 'missing' }, 409],
      ['library.image', { url: 'https://example.com/private' }, 403],
      ['library.getState', { page: 0 }, 400], ['library.unknown', {}, 404]
    ] as const) {
      let rejected = false;
      try { await request(host, command, params); }
      catch (e) { if ((e as { code: number }).code !== expected) throw e; rejected = true; }
      if (!rejected) throw new Error('Invalid command accepted');
    }
    const events: PlayerEvent[] = [];
    let subscriptionError: Error | undefined;
    const stop = native.player.subscribe(event => events.push(event), e => { subscriptionError = e; });
    try {
      await waitFor(() => events.length > 0 || !!subscriptionError);
      if (subscriptionError) throw subscriptionError;
      const target = state.volumePercent === 37 ? 38 : 37;
      const slider = document.querySelector<HTMLInputElement>('input[aria-label="音量"]');
      if (!slider) throw new Error('Volume control is missing');
      Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(slider, String(target));
      slider.dispatchEvent(new Event('input', { bubbles: true }));
      if ((await native.player.getState()).volumePercent !== state.volumePercent)
        throw new Error('Range input submitted before commit');
      slider.dispatchEvent(new Event('change', { bubbles: true }));
      await waitFor(() => events.some(e => e.event === 'player.volumeChanged' && e.state.volumePercent === target));
      await waitFor(() => document.querySelector('#volume')?.textContent === `${target}%`);
      for(const [deltaY,expected] of [[-120,target+5],[120,target]]) {
        const wheel=new WheelEvent('wheel',{deltaY,bubbles:true,cancelable:true});
        slider.dispatchEvent(wheel);
        if(!wheel.defaultPrevented)throw new Error('Volume wheel did not prevent page scrolling');
        await waitFor(()=>document.querySelector('#volume')?.textContent===`${expected}%`, 'Volume wheel did not change native volume');
        await waitFor(()=>Number(slider.value)===expected, 'Volume wheel preview did not settle');
      }
      const mute=document.querySelector<HTMLButtonElement>('.volume-button');
      if(!mute)throw new Error('Mute button is missing');
      await waitFor(()=>!mute.disabled);
      for(const [deltaY,expected] of [[-120,target+5],[120,target]]) {
        const wheel=new WheelEvent('wheel',{deltaY,bubbles:true,cancelable:true});
        mute.dispatchEvent(wheel);
        if(!wheel.defaultPrevented)throw new Error('Volume button wheel did not prevent page scrolling');
        await waitFor(()=>document.querySelector('#volume')?.textContent===`${expected}%`, 'Volume button wheel did not change native volume');
        await waitFor(()=>Number(slider.value)===expected, 'Volume button wheel preview did not settle');
      }
      await waitFor(()=>!mute.disabled);
      mute.click();
      await waitFor(()=>document.querySelector('#volume')?.textContent==='0%' && mute.getAttribute('aria-pressed')==='true' && !mute.disabled);
      if(!mute.querySelector('path[d="m16 9 6 6m0-6-6 6"]'))throw new Error('Muted speaker cross is missing');
      mute.click();await waitFor(()=>document.querySelector('#volume')?.textContent===`${target}%` && mute.getAttribute('aria-pressed')==='false');
      stop();
      // A following query is processed after the cancellation IPC.
      await native.player.getState();
      const count = events.length;
      await native.player.setVolume(state.volumePercent);
      await waitFor(() => document.querySelector('#volume')?.textContent === `${state.volumePercent}%`);
      if (events.length !== count) throw new Error('Cancelled subscription received an event');
      await native.player.setVolume(target);
      await waitFor(() => document.querySelector('#volume')?.textContent === `${target}%`);
      await verifyWallpaperUI();
      await verifyDynamicWallpaperUI();
      window.name = prefix + JSON.stringify({ trackId: state.trackId, volumePercent: target,
        originalVolume: state.volumePercent, opened: state.opened });
    } catch (e) { await native.player.setVolume(state.volumePercent); throw e; }
    finally { stop(); }
    location.reload(); return;
  }
  const previous = JSON.parse(window.name.slice(prefix.length));
  window.name = '';
  if (previous.trackId !== state.trackId || previous.volumePercent !== state.volumePercent || previous.opened !== state.opened)
    throw new Error('Native state changed across reload');
  await native.player.setVolume(previous.originalVolume);
  await waitFor(() => document.querySelector('#volume')?.textContent === `${previous.originalVolume}%`);
  const lyricsToggle=document.querySelector<HTMLButtonElement>('.lyrics-toggle');
  if(!lyricsToggle)throw new Error('Lyrics toggle is missing');
  const playerTrack=document.querySelector<HTMLElement>('.player-track')!;
  const controls=document.querySelector<HTMLElement>('.play-controls')!;
  const controlsBefore=controls.getBoundingClientRect();
  lyricsToggle.click();
  await waitFor(()=>!!document.querySelector('.lyrics-page'));
  await waitFor(() => getComputedStyle(document.querySelector('.library-layer')!).visibility === 'hidden',
    'Covered library controls still contribute CEF drag exclusion regions');
  const lyricsPage = document.querySelector<HTMLElement>('.lyrics-page')!;
  if (getComputedStyle(lyricsPage).getPropertyValue('-webkit-app-region').trim() !== 'drag')
    throw new Error('Lyrics page background does not allow dragging the window');
  if (getComputedStyle(lyricsPage.querySelector('.lyrics-track')!).getPropertyValue('-webkit-app-region').trim() !== 'drag')
    throw new Error('Lyrics cover and metadata block window dragging');
  const pageBounds = lyricsPage.getBoundingClientRect();
  const trackBounds = lyricsPage.querySelector('.lyrics-track')!.getBoundingClientRect();
  const lyricArea = lyricsPage.querySelector('.lyrics-lines,.lyrics-message')!;
  const lyricBounds = lyricArea.getBoundingClientRect();
  const coverBounds = lyricsPage.querySelector('.lyrics-square-cover,.vinyl-cover')!.getBoundingClientRect();
  const pageCenter = (pageBounds.top + pageBounds.bottom) / 2;
  const narrowLyrics = window.innerWidth <= LYRICS_CENTERED_FALLBACK_BREAKPOINT;
  if (narrowLyrics ? trackBounds.bottom > lyricBounds.top :
    Math.abs((trackBounds.top + trackBounds.bottom) / 2 - pageCenter) > 1
      || Math.abs((lyricBounds.top + lyricBounds.bottom) / 2 - pageCenter) > 1)
    throw new Error('Lyrics layout did not center wide columns or stack narrow content');
  const titleBounds = lyricsPage.querySelector('.lyrics-title')!.getBoundingClientRect();
  const matchButton = lyricsPage.querySelector<HTMLElement>('.lyrics-title>button[data-variant=secondary]');
  const matchStyle = matchButton && getComputedStyle(matchButton);
  const titleHeight = titleBounds.height - (matchButton ? matchButton.getBoundingClientRect().height + parseFloat(matchStyle!.marginTop) + parseFloat(matchStyle!.marginBottom) : 0);
  if ((narrowLyrics ? Math.abs(coverBounds.height-Math.min(titleHeight,480))>1 || Math.abs(coverBounds.top-titleBounds.top)>1
    : coverBounds.width < 1 || coverBounds.width > 480) || Math.abs(coverBounds.height - coverBounds.width) > 1
    || getComputedStyle(lyricsPage.querySelector('h2')!).fontSize !== '22px')
    throw new Error('Lyrics responsive cover size or fixed title size changed');
  if (window.innerWidth >= 1200 && coverBounds.left - pageBounds.left < 100)
    throw new Error('Lyrics cover shifted left instead of centering within its column');
  const lyricsClose=document.querySelector<HTMLButtonElement>('.lyrics-close')!;
  if(document.activeElement!==lyricsClose || !document.querySelector('.library-layer')?.hasAttribute('inert'))
    throw new Error('Lyrics page did not move focus or disable the covered library');
  const player = document.querySelector<HTMLElement>('.player')!;
  if (!player.hasAttribute('data-lyrics-collapsed') || !player.querySelector('.player-content')?.hasAttribute('inert'))
    throw new Error('Lyrics dock did not start collapsed and inert');
  if (!canHitCenter(lyricsClose)) throw new Error('Window bar blocks the lyrics close button');
  const inlinePlay = lyricsPage.querySelector('.lyrics-inline-play');
  if (inlinePlay && inlinePlay.getAttribute('aria-label') !== player.querySelector('.play-button')?.getAttribute('aria-label'))
    throw new Error('Inline and dock playback actions disagree');
  for(const control of Array.from(document.querySelectorAll('.lyrics-close,.lyrics-track button,.lyrics-lines li.lyric-interactive,.lyrics-message button')))
    if(getComputedStyle(control).getPropertyValue('-webkit-app-region').trim()!=='no-drag')
      throw new Error('Lyrics controls overlap native draggable regions');
  const lyricsProbe = document.createElement('ol'); lyricsProbe.className = 'lyrics-lines';
  lyricsProbe.innerHTML = '<li><button>歌词拖动区域检查</button></li>'.repeat(20);
  lyricArea.replaceWith(lyricsProbe);
  const stopObserving = observeLyricDragRegions(lyricsProbe);
  try {
    const first = lyricsProbe.firstElementChild!;
    await waitFor(() => first.classList.contains('lyric-interactive'), 'Visible lyric row did not become interactive');
    if (getComputedStyle(lyricsProbe).getPropertyValue('-webkit-app-region').trim() !== 'drag'
      || getComputedStyle(first).getPropertyValue('-webkit-app-region').trim() !== 'no-drag')
      throw new Error('Lyrics blank space blocks dragging or lyric rows block interaction');
    lyricsProbe.scrollTop = 500;
    await waitFor(() => !first.classList.contains('lyric-interactive'), 'Offscreen lyric row still blocks dragging');
    const bounds = lyricsProbe.getBoundingClientRect();
    for (const row of Array.from(lyricsProbe.querySelectorAll('.lyric-interactive'))) {
      const rect = row.getBoundingClientRect();
      if (rect.top < bounds.top || rect.bottom > bounds.bottom)
        throw new Error('Clipped lyric row still blocks dragging');
    }
    lyricsProbe.scrollTop = 0;
    await waitFor(() => first.classList.contains('lyric-interactive'), 'Returning lyric row lost interaction');
    first.querySelector('button')!.style.height = '150vh';
    await waitFor(() => !first.classList.contains('lyric-interactive') &&
      getComputedStyle(lyricsProbe).getPropertyValue('-webkit-app-region').trim() === 'no-drag',
      'Oversized lyric is not clickable within the viewport');
  } finally { stopObserving(); lyricsProbe.replaceWith(lyricArea); }
  const menuOverlay = document.createElement('div'); menuOverlay.dataset.slot = 'popover-content';
  document.body.append(menuOverlay);
  if (getComputedStyle(lyricsPage).getPropertyValue('-webkit-app-region').trim() !== 'no-drag')
    throw new Error('Lyrics dragging blocks menu dismissal');
  menuOverlay.remove();
  const dialogOverlay = document.createElement('div'); dialogOverlay.setAttribute('role', 'dialog');
  document.body.append(dialogOverlay);
  if (getComputedStyle(lyricsPage).getPropertyValue('-webkit-app-region').trim() !== 'no-drag')
    throw new Error('Lyrics dragging blocks a modal dialog');
  dialogOverlay.remove();
  if ((await native.window.getState()).enabled) {
    if (player.hasAttribute('data-lyrics-collapsed')) {
      document.querySelector<HTMLButtonElement>('.lyrics-player-expand')?.click();
      await waitFor(() => !player.hasAttribute('data-lyrics-collapsed') &&
        Math.abs(lyricsPage.getBoundingClientRect().bottom - (window.innerHeight - player.getBoundingClientRect().height)) <= 1,
        'Lyrics player did not expand before collapse verification');
      await Promise.allSettled([
        ...(document.querySelector('.app-shell')?.getAnimations() ?? []),
        ...player.getAnimations(),
        ...(player.querySelector('.player-surface')?.getAnimations() ?? []),
      ].map(animation => animation.finished));
      const controlsAfter = controls.getBoundingClientRect();
      if (!playerTrack.hasAttribute('inert') || getComputedStyle(playerTrack).visibility !== 'hidden' ||
        Math.abs(controlsBefore.x - controlsAfter.x) > 1 || Math.abs(controlsBefore.y - controlsAfter.y) > 1)
        throw new Error('Lyrics page did not hide track metadata while preserving player controls');
    }
    await verifyLyricsPlayerCollapse();
  }
  const expandPlayer = document.querySelector<HTMLButtonElement>('.lyrics-player-expand')!;
  await waitFor(() => canHitCenter(expandPlayer), 'Cannot reach the collapsed dock');
  expandPlayer.click();
  const queueControl = document.querySelector<HTMLButtonElement>('.queue-control')!;
  await waitFor(() => canHitCenter(queueControl), 'Expanded dock did not expose the queue');
  queueControl.click();
  await waitFor(() => {
    const close = document.querySelector<HTMLButtonElement>('.queue-drawer .queue-close');
    if (!close || !lyricsPage.inert || document.activeElement !== close) return false;
    const rect = close.getBoundingClientRect();
    return close.contains(document.elementFromPoint(rect.left + rect.width / 2, rect.top + rect.height / 2));
  }, 'Lyrics blocked the queue drawer');
  document.dispatchEvent(new KeyboardEvent('keydown', { key:'Escape', bubbles:true }));
  await waitFor(() => !document.querySelector('.queue-drawer') && !lyricsPage.inert && lyricsPage.isConnected && document.activeElement === queueControl,
    'Dismissing the queue did not restore lyrics');
  const handledEscape=new KeyboardEvent('keydown',{key:'Escape',bubbles:true,cancelable:true});
  handledEscape.preventDefault();lyricsClose.dispatchEvent(handledEscape);
  if(!document.querySelector('.lyrics-page'))throw new Error('Handled Escape closed the lyrics page');
  lyricsClose.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}));
  await waitFor(()=>!document.querySelector('.lyrics-page') && !document.querySelector('.library-layer')?.hasAttribute('inert'));
  if (getComputedStyle(document.querySelector('.library-layer')!).visibility !== 'visible')
    throw new Error('Closing lyrics did not restore library visibility');
  if(playerTrack.hasAttribute('inert') || getComputedStyle(playerTrack).visibility!=='visible')
    throw new Error('Closing lyrics did not restore player track metadata');
  if(document.querySelector('.player[data-lyrics-collapsed]') || getComputedStyle(controls).display === 'none')
    throw new Error('Closing lyrics did not restore the player bar');
  const host = window as unknown as CefTransport;
  // test.complete intentionally has a test-only, non-v1 reply in the existing fixture.
  await new Promise<void>((resolve, reject) => host.cefQuery?.({
    request: JSON.stringify({ version: 1, command: 'test.complete', params: {} }), persistent: false,
    onSuccess: () => resolve(), onFailure: (_code, message) => reject(new Error(message))
  }));
}
