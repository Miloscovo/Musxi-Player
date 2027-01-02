import type { CefTransport } from '../native/transport.ts';
import { isBuiltinMusicPlatform, platformNames, type Track, type PlaybackOrder, type AudioQuality, type BuiltinMusicPlatform as MusicPlatform } from '../native/library.ts';
import { NativeError } from '../native/types.ts';
import { createDemoLibrary, createDemoPlayer, demoPlaylistSongs, demoSongs } from './data.ts';
import { createDemoLyricsMatch } from './lyricsMatch.ts';
import { createDemoTranslation } from './translation.ts';
import { createDemoUpdates, type DemoUpdateScenario } from './updates.ts';
import { emptyShortcuts, parseShortcuts } from '../native/shortcuts.ts';
import type { WallpaperImage } from '../native/wallpaper.ts';
import { wallpaperExtensionId } from '../native/extensions.ts';

export function isDemoMode(host: CefTransport = globalThis as CefTransport, search = globalThis.location?.search || '') {
  const query = new URLSearchParams(search);
  return !host.cefQuery && query.has('demo') && !query.has('smoke') && !query.has('tray');
}

// Exercise the real client/parsers/subscriptions with an in-memory bridge. No audio, files or network.
export function createDemoTransport(): CefTransport {
  const library = createDemoLibrary();
  library.recent=[];
  const accounts = Object.entries(platformNames).map(([source,name]) => {
    const platform = source as MusicPlatform;
    return {platform,name,connected:platform === 'kugou',user:'虚拟演示账号',error:''};
  });
  library.accounts = accounts;
  let player = { ...createDemoPlayer() };
  let shortcutSettings = emptyShortcuts(), lastVolume = 50;
  let savedWallpaper:WallpaperImage|null=null, candidateWallpaper:WallpaperImage|null=null, wallpaperNumber=0;
  let dynamicWallpaper = { enabled:false, selected:'', directories:[] as string[], fps:60, quality:'standard' };
  let extensionRevision = 0;
  const setWallpaperEnabled = (enabled: boolean) => {
    if (enabled !== dynamicWallpaper.enabled) extensionRevision++;
    return dynamicWallpaper = { ...dynamicWallpaper, enabled };
  };
  const extensionSnapshot = () => ({
    revision: extensionRevision,
    extensions: [{ id: wallpaperExtensionId, name: 'Wallpaper 动态壁纸', version: '0.7.1', point: 'Wallpaper',
      source: 'builtin', permissions: ['读取壁纸资源目录'], canDisable: true, enabled: dynamicWallpaper.enabled,
      state: dynamicWallpaper.enabled ? 'idle' : 'disabled' }],
  });
  const desktopListeners = new Map<number, (text: string) => void>();
  const desktop = { enabled: false, visible: false, locked: false, dual: true, panel: false, hover: false, fontSize: 30, color: 'theme' };
  const songs = demoSongs();
  const lists = new Map(library.playlists.map(list => [list.id, demoPlaylistSongs(list.id)]));
  const recommendationSongs = (platform: MusicPlatform) => songs.filter(song => !song.id.startsWith('local:')).slice(
    Object.keys(platformNames).indexOf(platform), 8).map(song => ({...song, platform}));
  const recommendationLists = Object.entries(platformNames).map(([source, label]) => {
    const platform = source as MusicPlatform;
    const rows = recommendationSongs(platform);
    const id = platform + ':recommend:demo';
    lists.set(id, rows);
    return { id, platform, name: label + '推荐', artist: '', cover: rows[0]?.cover || '', duration: 0, count: rows.length, editable: false };
  });
  const platformLikes = new Map<MusicPlatform,Set<string>>();
  const listeners = new Map<number, (reply: string) => void>();
  const libraryChangeListeners = new Map<number, (reply: string) => void>();
  let libraryChangeRevision = 0;
  let playbackSettings = { defaultQuality: '128', outputDevice: '', devices: [{ id: 'demo-output', name: '演示音频设备' }], replayGain: false, exclusiveMode: false, equalizer: [0, 0, 0] as [number, number, number] };
  let queueRevision = 1;
  const bumpQueueRevision = () => { queueRevision++; };
  let sleepTimer: { mode: 'off' | 'minutes' | 'end_of_track'; deadlineMs: number; targetEpochMs: number } = { mode: 'off', deadlineMs: 0, targetEpochMs: 0 };
  let sleepDeadlineTimer: ReturnType<typeof setTimeout> | undefined;
  const clearSleepDeadlineTimer = () => {
    if (sleepDeadlineTimer !== undefined) {
      clearTimeout(sleepDeadlineTimer);
      sleepDeadlineTimer = undefined;
    }
  };
  const emitLibraryChanged = () => {
    const reply = JSON.stringify({ version: 1, event: 'library.changed', revision: ++libraryChangeRevision });
    for (const listener of libraryChangeListeners.values()) listener(reply);
  };
  const expireCountdownSleepTimer = () => {
    if (sleepTimer.mode !== 'minutes') return;
    clearSleepDeadlineTimer();
    sleepTimer = { mode: 'off', deadlineMs: 0, targetEpochMs: 0 };
    if (player.opened) {
      player.playing = false;
      player.requestedPlaying = false;
      player.phase = 'paused';
      library.notice = '定时关闭时间已到，已暂停播放';
    } else {
      library.notice = '定时关闭时间已到';
    }
    emit('player.stateChanged');
    emitLibraryChanged();
  };
  const sleepTimerView = () => {
    if (sleepTimer.mode === 'minutes' && Date.now() >= sleepTimer.deadlineMs) {
      expireCountdownSleepTimer();
    }
    return sleepTimer.mode === 'minutes'
      ? { mode: 'minutes', remainingMs: Math.max(0, sleepTimer.deadlineMs - Date.now()), targetEpochMs: sleepTimer.targetEpochMs }
      : { mode: sleepTimer.mode, remainingMs: 0, targetEpochMs: 0 };
  };
  const queueVersionStr = () => `demo-${queueRevision}`;
  let requestId = 0, operationId = 0;
  let localId = 0;
  let timer: ReturnType<typeof setInterval> | undefined;
  let lastTick = Date.now();
  const queue = () => library.queue!;
  const fail = (message: string, code = 409): never => { throw new NativeError(code, message); };
  const track = (id: string) => songs.find(song => song.id === id) || fail('演示歌曲不存在', 404);
  const lyricsMatch=createDemoLyricsMatch(track);
  const demoTranslation=createDemoTranslation();
  const updates=createDemoUpdates();
  const scenario=new URLSearchParams(globalThis.location?.search || '').get('updates');
  if(scenario)try{updates.setScenario(scenario as DemoUpdateScenario);}catch{/* Unknown ?updates= keeps the default. */}
  function favoriteRows(): Track[] {
    return songs.flatMap(song => {
      const platforms = (['netease','kugou','qq'] as MusicPlatform[]).filter(platform =>
        (library.accounts?.find(a=>a.platform===platform)?.connected ?? (platform==='kugou' && library.connected)) &&
        (platform==='kugou' ? lists.get('demo-favorites')!.some(row=>row.id===song.id) : platformLikes.get(platform)?.has(song.id)));
      return platforms.length ? [{...song, platform:platforms[0], platforms}] : [];
    });
  }
  const currentRows = () => library.playlistId === 'musxi:cloud-favorites' ? favoriteRows() : library.playlistId === 'musxi:local'
    ? songs.filter(song => song.id.startsWith('local:')) : lists.get(library.playlistId) || [];
  function emit(event = 'player.stateChanged') {
    const reply = JSON.stringify({ version: 1, event, state: player });
    for (const listener of listeners.values()) listener(reply);
    if (player.playing && listeners.size && !timer) {
      lastTick = Date.now();
      timer = setInterval(() => {
        const now = Date.now(); player.positionMs = Math.min(player.durationMs, player.positionMs + now - lastTick); lastTick = now;
        if (player.positionMs >= player.durationMs) {
          if (sleepTimer.mode === 'end_of_track') {
            clearSleepDeadlineTimer();
            sleepTimer = { mode: 'off', deadlineMs: 0, targetEpochMs: 0 };
            player.playing = false; player.requestedPlaying = false; player.phase = 'paused';
            library.notice = '本曲播放结束，已暂停播放';
            emitLibraryChanged();
          } else if (library.playbackOrder === 'repeat-one') player.positionMs = 0;
          else if (queue().length) skip(1);
          else { player.playing = false; player.requestedPlaying = false; player.phase = 'ended'; }
        }
        if (sleepTimer.mode === 'minutes' && Date.now() >= sleepTimer.deadlineMs) {
          expireCountdownSleepTimer();
          return;
        }
        emit('player.positionChanged');
      }, 250);
    } else if ((!player.playing || !listeners.size) && timer) { clearInterval(timer); timer = undefined; }
  }
  function enqueue(song: Track) {
    if (!queue().some(row => row.id === song.id)) {
      queue().push({ ...song });
      bumpQueueRevision();
    }
  }
  function play(song: Track) {
    const recent:Track={...song,platform:song.id.startsWith('local:')?'':song.platform || 'kugou'};
    const key=(row:Track)=>JSON.stringify([row.name,row.artist,row.album || ''].map(value=>value.trim().toLowerCase()));
    const matches=(row:Track)=>row.id===song.id || (!row.id.startsWith('local:') && !song.id.startsWith('local:') && key(row)===key(song));
    if(!song.id.startsWith('local:'))recent.platforms=(['netease','kugou','qq'] as MusicPlatform[]).filter(platform=>
      [recent,...(library.recent || []).filter(matches)].some(row=>(row.platforms || [row.platform || 'kugou']).includes(platform)));
    library.recent=[recent,...(library.recent || []).filter(row=>!matches(row))].slice(0,500);
    enqueue(song); library.queueCurrentId = song.id;
    player = { ...player, trackId: song.id, opened: true, playing: true, requestedPlaying: true, phase: 'playing', positionMs: 0, durationMs: song.duration };
    library.now = { name: song.name, artist: song.artist, cover: song.cover, platform: song.id.startsWith('local:') ? 'local' : song.platform || 'kugou', platforms:song.platforms, liked: isBuiltinMusicPlatform(song.platform) && song.platform!=='kugou' ? !!platformLikes.get(song.platform)?.has(song.id) : lists.get('demo-favorites')!.some(row => row.id === song.id), canFavorite: !song.id.startsWith('local:') };
    library.qualities = { id: song.id, current: '128', options: [] };
    lastTick = Date.now(); emit('player.trackChanged');
  }
  function skip(delta: number) {
    if (!queue().length) return;
    const index = queue().findIndex(row => row.id === player.trackId);
    const next = library.playbackOrder === 'random' && queue().length > 1
      ? (Math.max(0, index) + 1 + Math.floor(Math.random() * (queue().length - 1))) % queue().length
      : (index + delta + queue().length) % queue().length;
    play(queue()[next]);
  }
  function online(id: string) {
    if (!library.connected) fail('请先登录演示账号');
    const song = track(id);
    if (id.startsWith('local:')) fail('本地歌曲无法收藏和添加到歌单');
    return song;
  }
  function run(command: string, p: Record<string, any>): unknown {
    if(command==='dynamicWallpaper.getState')return dynamicWallpaper;
    if(command==='dynamicWallpaper.setEnabled')return setWallpaperEnabled(p.enabled);
    if(command==='extensions.list')return extensionSnapshot();
    if(command==='extensions.webwallgl.import')return null;
    if(command==='extensions.packages.list')return [];
    if(command==='extensions.packages.prepare')return null;
    if(command==='extensions.retry')fail('找不到可重试的外置音源',404);
    if(command==='extensions.musicSource.configure')return null;
    if(command==='extensions.setEnabled') {
      if(p.id!==wallpaperExtensionId || typeof p.enabled!=='boolean')fail('无效扩展操作或参数',400);
      setWallpaperEnabled(p.enabled);
      return extensionSnapshot();
    }
    if(command==='dynamicWallpaper.setPlayback')return dynamicWallpaper={...dynamicWallpaper,fps:p.fps,quality:p.quality};
    if(command==='dynamicWallpaper.scan')return {items:[],directories:dynamicWallpaper.directories};
    if(command==='dynamicWallpaper.addDirectory')fail('请在 Windows 播放器中添加本地壁纸目录');
    if(command==='dynamicWallpaper.removeDirectory')return dynamicWallpaper;
    if(command==='dynamicWallpaper.release')return true;
    if(command === 'wallpaper.getState')return savedWallpaper;
    if(command === 'wallpaper.choose')return candidateWallpaper={ id:`candidate-${++wallpaperNumber}`,width:1,height:1,
      url:'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAAAXNSR0IArs4c6QAAAARnQU1BAACxjwv8YQUAAAAJcEhZcwAADsMAAA7DAcdvqGQAAAANSURBVBhXYwievPY/AAVjApNpAv3rAAAAAElFTkSuQmCC' };
    if(command === 'wallpaper.accept') { if(candidateWallpaper?.id!==p.id)fail('候选图片已变化');return true; }
    if(command === 'wallpaper.discard')return true;
    if(command === 'wallpaper.apply') { if(p.id==='saved')return savedWallpaper;if(candidateWallpaper?.id!==p.id)fail('候选图片已变化');return savedWallpaper={ ...candidateWallpaper!,id:'saved' }; }
    if(command === 'wallpaper.reset'){savedWallpaper=null;candidateWallpaper=null;return true;}
    if (command === 'shortcuts.getState') return shortcutSettings;
    if (command === 'shortcuts.setSettings') {
      shortcutSettings = parseShortcuts({ ...p, failed: [], suspended: shortcutSettings.suspended });return shortcutSettings;
    }
    if (command === 'shortcuts.suspend') { shortcutSettings = { ...shortcutSettings, suspended: !!p.recording || !!p.editing };return shortcutSettings; }
    if (command === 'shortcuts.execute') {
      if (player.volumePercent > 0) lastVolume = player.volumePercent;
      if (p.action === 'visibility') return true;
      if (p.action === 'mute') return run('player.setVolume', { volumePercent: player.volumePercent ? 0 : lastVolume });
      if (p.action === 'volumeUp' || p.action === 'volumeDown') return run('player.setVolume', { volumePercent: Math.max(0, Math.min(100, player.volumePercent + (p.action === 'volumeUp' ? 5 : -5))) });
      if (!player.opened) return true;
      if (p.action === 'playPause') return run(player.requestedPlaying ? 'player.pause' : 'player.resume', {});
      if (p.action === 'next' || p.action === 'previous') return run('library.skip', { delta: p.action === 'next' ? 1 : -1 });
      if (p.action === 'forward' || p.action === 'backward') return run('player.seek', { positionMs: Math.max(0, Math.min(player.durationMs, player.positionMs + (p.action === 'forward' ? 5000 : -5000))) });
      if (p.action === 'playbackOrder') return run('library.setPlaybackOrder', { order: library.playbackOrder === 'sequential' ? 'random' : library.playbackOrder === 'random' ? 'repeat-one' : 'sequential' });
      fail('无效快捷键功能', 400);
    }
    // The browser demo cannot open a native floating window; it keeps and pushes preferences.
    if (command.startsWith('desktopLyrics.')) {
      if (command === 'desktopLyrics.setVisible') desktop.enabled = true; // Lets screenshots show the dock toggle.
      Object.assign(desktop, p);
      for (const send of desktopListeners.values()) send(JSON.stringify({ version: 1, event: 'desktopLyrics.changed', state: desktop }));
      return { ...desktop };
    }
    if (command.startsWith('updates.')) return updates.run(command, p);
    if (command.startsWith('window.')) return { enabled: false, maximized: false };
    if (command === 'player.getState') return player;
    if (command.startsWith('player.')) {
      if (!player.opened && command !== 'player.setVolume') fail('请先选择演示歌曲');
      switch (command) {
        case 'player.pause': player.playing = false; player.requestedPlaying = false; player.phase = 'paused'; break;
        case 'player.resume': player.playing = true; player.requestedPlaying = true; player.phase = 'playing'; lastTick = Date.now(); break;
        case 'player.seek': if (!Number.isInteger(p.positionMs) || p.positionMs < 0) fail('无效播放位置', 400); player.positionMs = Math.min(p.positionMs, player.durationMs); lastTick = Date.now(); break;
        case 'player.setVolume': if (!Number.isInteger(p.volumePercent) || p.volumePercent < 0 || p.volumePercent > 100) fail('无效音量', 400); if (player.volumePercent > 0) lastVolume = player.volumePercent; player.volumePercent = p.volumePercent; break;
        default: fail('不支持的演示命令', 404);
      }
      // Match the native event names so subscribers see the same stream as in CEF.
      emit(command === 'player.setVolume' ? 'player.volumeChanged' : command === 'player.seek' ? 'player.positionChanged' : 'player.stateChanged');
      return player;
    }
    if (command === 'library.getPlaybackSettings') return playbackSettings;
    if (command === 'library.setReplayGain') {
      if (typeof p.enabled !== 'boolean') fail('无效响度均衡设置', 400);
      playbackSettings = { ...playbackSettings, replayGain: p.enabled as boolean };
      return playbackSettings;
    }
    if (command === 'library.setExclusiveMode') {
      if (typeof p.enabled !== 'boolean') fail('无效独占模式设置', 400);
      playbackSettings = { ...playbackSettings, exclusiveMode: p.enabled as boolean };
      return playbackSettings;
    }
    if (command === 'library.setEqualizer') {
      if (!Array.isArray(p.gains) || p.gains.length !== 3 || !p.gains.every((n: unknown) => typeof n === 'number' && Number.isInteger(n) && n >= -12 && n <= 12))
        fail('均衡器频段增益须为 -12 至 +12 的整数', 400);
      playbackSettings = { ...playbackSettings, equalizer: [...p.gains] as [number, number, number] };
      return playbackSettings;
    }
    if (command === 'library.getAudioInfo') {
      const eq = playbackSettings.equalizer;
      return {
        sampleRate: player.opened ? 48000 : 0,
        channels: player.opened ? 2 : 0,
        outputDeviceId: playbackSettings.outputDevice,
        outputDeviceName: playbackSettings.outputDevice ? '演示音频设备' : '系统默认',
        exclusiveMode: player.opened ? playbackSettings.exclusiveMode : false,
        replayGain: playbackSettings.replayGain,
        equalizerActive: eq[0] !== 0 || eq[1] !== 0 || eq[2] !== 0,
        equalizer: [...eq],
        underruns: 0,
      };
    }
    if (command === 'library.getSleepTimer') return sleepTimerView();
    if (command === 'library.setSleepTimer') {
      if (p.mode === 'off') {
        clearSleepDeadlineTimer();
        sleepTimer = { mode: 'off', deadlineMs: 0, targetEpochMs: 0 };
      } else if (p.mode === 'end_of_track') {
        clearSleepDeadlineTimer();
        sleepTimer = { mode: 'end_of_track', deadlineMs: 0, targetEpochMs: 0 };
      } else if (p.mode === 'minutes' && Number.isInteger(p.minutes) && p.minutes >= 1 && p.minutes <= 480) {
        clearSleepDeadlineTimer();
        const ms = Number(p.minutes) * 60000;
        const target = Date.now() + ms;
        sleepTimer = { mode: 'minutes', deadlineMs: target, targetEpochMs: target };
        sleepDeadlineTimer = setTimeout(expireCountdownSleepTimer, ms);
      } else fail('无效定时关闭参数', 400);
      return sleepTimerView();
    }
    if (command === 'library.setPlaybackSettings') {
      if (!['128','320','flac','best'].includes(p.defaultQuality as string) || (p.outputDevice !== '' && p.outputDevice !== 'demo-output')) fail('无效播放设置', 400);
      playbackSettings = { ...playbackSettings, defaultQuality: String(p.defaultQuality), outputDevice: String(p.outputDevice) };
      return playbackSettings;
    }
    if (command === 'library.getState') {
      library.favoritesCount = favoriteRows().length;
      const rows = currentRows(); library.trackCount = rows.length;
      library.tracks = rows.slice((Math.max(1, p.page || 1) - 1) * 50, Math.max(1, p.page || 1) * 50);
      for (const list of [...library.playlists, ...library.localPlaylists!]) list.count = lists.get(list.id)?.length || 0;
      return { ...library, queueVersion: queueVersionStr() };
    }
    if (command === 'library.discover') return {status:'completed', rows:p.kind === 'playlists'
      ? recommendationLists.filter(list => list.platform === p.platform) : recommendationSongs(p.platform)};
    if (command === 'library.image') return '';
    if (command === 'library.lyricsMatch') return lyricsMatch.run(p);
    if (command === 'library.lyrics') {
      const selected=lyricsMatch.lyrics(String(p.id),p.retryTranslation===true);if(selected)return {...selected,source:p.source};
      const song = track(String(p.id));
      // Synthetic lines every eight seconds; same shape as the native reply. Each
      // song number shows one translation case (see demo/translation.ts).
      const lines = Array.from({ length: Math.min(40, Math.floor(song.duration / 8000)) }, (_, i) => {
        const text = `${song.name} · Demo lyric line ${i + 1}`;
        const start = i * 8000;
        const segments = text.split(/(\s+)/).filter(Boolean);
        let cursor = 0;
        const step = Math.floor(6200 / Math.max(1, segments.length));
        const words = segments.map((seg, idx) => {
          const textStart = cursor;
          cursor += seg.length;
          return {
            textStart,
            textEnd: cursor,
            startTimeMs: start + idx * step,
            endTimeMs: start + idx * step + step,
          };
        });
        return { timeMs: start, text, words, ...(i % 7 !== 3 ? { translation: `演示译文第 ${i + 1} 行` } : {}) };
      });
      return demoTranslation({ status: 'ready', source: p.source, id: song.id, platform: song.id.startsWith('local:') ? 'local' : 'kugou',
        origin: lines.length ? 'lrc-file' : '', kind: lines.length ? 'synced' : 'none', lines }, p.retryTranslation === true);
    }
    switch (command) {
      case 'library.sourceCollections': return fail('演示模式未安装外置音源', 404);
      case 'library.search': {
        if (p.extensionId !== undefined) return fail('演示模式未安装外置音源', 404);
        const keyword = String(p.keywords).trim().toLocaleLowerCase();
        library.keywords = p.keywords; library.searchPage = p.page;
        const matches = songs.filter(song => !song.id.startsWith('local:') && keyword && [song.name, song.artist, song.album || ''].some(field => field.toLocaleLowerCase().includes(keyword)));
        library.search = p.page === 1 ? matches : []; library.searchTotal = matches.length; break;
      }
      case 'library.open':
        if (p.id === 'musxi:cloud-favorites' && !library.connected) fail('请先登录音乐平台');
        if (p.id !== 'musxi:local' && p.id !== 'musxi:cloud-favorites' && !lists.has(p.id)) fail('演示歌单不存在', 404);
        library.playlistId = p.id; library.playlistName = p.id === 'musxi:cloud-favorites' ? '云端收藏整合' : [...library.playlists, ...library.localPlaylists!, ...recommendationLists].find(list => list.id === p.id)?.name || '本地歌曲整合'; break;
      case 'library.play': {
        const rows = p.source === 'recent' ? library.recent! : p.source === 'queue' ? queue() : p.source === 'search' ? library.search : p.source === 'local' ? songs.filter(song => song.id.startsWith('local:')) : currentRows();
        const song = rows.find(row => row.id === p.id) || fail('歌曲不在当前列表中', 404); play(song); break;
      }
      case 'library.playDiscovery': {
        const rows = recommendationSongs(p.platform);
        const song = rows.find(row => row.id === p.id) || fail('歌曲不在当前推荐中', 404);
        play(song); break;
      }
      case 'library.playPlaylist': {
        const rows = p.id === 'musxi:cloud-favorites' ? favoriteRows() : p.id === 'musxi:local' ? songs.filter(song => song.id.startsWith('local:')) : lists.get(p.id);
        const available = rows || fail('演示歌单不存在');
        if (!available.length) return fail('演示歌单为空');
        const prevRev = queueRevision;
        available.forEach(enqueue);
        if (queueRevision === prevRev) bumpQueueRevision();
        play(available[0]); break;
      }
      case 'library.importLocal':
        if (!lists.has('local-folder:demo')) {
          const rows = demoSongs().slice(0, 3).map(song => ({ ...song, id: `local:${localId++}`, name: `${song.name}.flac` }));
          songs.push(...rows); lists.set('local-folder:demo', rows);
          library.localPlaylists!.push({ id: 'local-folder:demo', name: '演示音乐文件夹', artist: '', cover: '', duration: 0, count: rows.length, editable: false });
        }
        library.notice = '已添加虚拟演示文件夹，不读取真实文件。'; break;
      case 'library.rescanLocal':
        if(p.id!=='musxi:local' && !library.localPlaylists?.some(list=>list.id===p.id))fail('本地文件夹不存在',404);
        library.notice='演示模式不会读取真实文件，列表保持不变。';break;
      case 'library.removeLocalFolder': {
        if(!library.localPlaylists?.some(list=>list.id===p.id))fail('本地文件夹不存在',404);
        const removed=new Set((lists.get(p.id) || []).map(song=>song.id));
        lists.delete(p.id);library.localPlaylists=library.localPlaylists!.filter(list=>list.id!==p.id);
        for(let index=songs.length-1;index>=0;index--)if(removed.has(songs[index].id))songs.splice(index,1);
        const prevQueueLen=queue().length;
        library.queue=queue().filter(song=>!removed.has(song.id));
        if(library.queue.length!==prevQueueLen)bumpQueueRevision();
        if(library.playlistId===p.id){library.playlistId='musxi:local';library.playlistName='本地歌曲整合';}
        library.notice='已移除音乐文件夹，磁盘文件未删除。';break;
      }
      case 'library.removeLocalTrack': {
        const scopes=library.localPlaylists!.filter(list=>p.playlistId==='musxi:local' || list.id===p.playlistId);
        if(!scopes.some(list=>lists.get(list.id)?.some(song=>song.id===p.id)))fail('歌曲不在该本地歌单中',404);
        for(const list of scopes){const rows=(lists.get(list.id) || []).filter(song=>song.id!==p.id);lists.set(list.id,rows);list.count=rows.length;}
        if(!library.localPlaylists!.some(list=>lists.get(list.id)?.some(song=>song.id===p.id))) {
          const index=songs.findIndex(song=>song.id===p.id);if(index>=0)songs.splice(index,1);
          const prevQueueLen=queue().length;
          library.queue=queue().filter(song=>song.id!==p.id);
          if(library.queue.length!==prevQueueLen)bumpQueueRevision();
        }
        library.notice='已从歌单移除歌曲，磁盘文件未删除。';break;
      }
      case 'library.queueMove': {
        if (!Number.isInteger(p.fromIndex) || !Number.isInteger(p.toIndex) || typeof p.version !== 'string') fail('无效队列排序参数', 400);
        if (p.version !== queueVersionStr()) fail('播放队列已更新，请重试', 409);
        const rows = queue();
        const from = Number(p.fromIndex), to = Number(p.toIndex);
        if (from < 0 || from >= rows.length || to < 0 || to >= rows.length) fail('队列索引超出范围', 400);
        if (from !== to) {
          const [moved] = rows.splice(from, 1);
          rows.splice(to, 0, moved);
          bumpQueueRevision();
        }
        return { id: String(++operationId), version: queueVersionStr(), currentIndex: rows.findIndex(row => row.id === player.trackId) };
      }
      case 'library.queueNext': {
        const song = track(p.id); if (song.id === player.trackId) fail('歌曲正在播放');
        library.queue = queue().filter(row => row.id !== p.id);
        queue().splice(queue().findIndex(row => row.id === player.trackId) + 1, 0, { ...song }); bumpQueueRevision(); break;
      }
      case 'library.queueRemove': library.queue = queue().filter(row => row.id !== p.id); bumpQueueRevision(); break;
      case 'library.queueClear': library.queue = []; bumpQueueRevision(); break;
      case 'library.recentRemove': library.recent=library.recent!.filter(row=>row.id!==p.id);break;
      case 'library.recentClear': library.recent=[];break;
      case 'library.skip': skip(p.delta); break;
      case 'library.setPlaybackOrder':
        if (!['sequential', 'random', 'repeat-one'].includes(p.order)) fail('无效播放模式', 400);
        library.playbackOrder = p.order as PlaybackOrder; break;
      case 'library.qualities':
        if (p.id !== player.trackId) fail('当前歌曲已改变'); online(p.id);
        library.qualities = { id: p.id, current: library.qualities?.current || '128', options: [{ id: '128', name: '标准音质' }, { id: '320', name: '高品质' }, { id: 'flac', name: '无损音质' }] }; break;
      case 'library.setQuality':
        if (p.id !== player.trackId || !library.qualities?.options.some(option => option.id === p.quality)) fail('请先获取当前歌曲的演示音质');
        (library.qualities || fail('请先获取演示音质')).current = p.quality as AudioQuality; break;
      case 'library.setPlatform':
        if (p.id !== player.trackId) fail('当前歌曲已改变');
        if (!['kugou','netease','qq'].includes(p.platform)) fail('未知播放平台',400);
        online(p.id);
        if (!(library.accounts?.find(account=>account.platform===p.platform)?.connected ?? (p.platform==='kugou' && library.connected))) fail('请先登录目标平台');
        library.now.platform=p.platform as MusicPlatform;
        library.now.platforms=[...new Set([...(library.now.platforms || ['kugou' as MusicPlatform]),p.platform as MusicPlatform])];
        break;
      case 'library.menu': {
        online(p.id);
        const providers=(['netease','kugou','qq'] as MusicPlatform[]).filter(platform=>library.accounts?.find(account=>account.platform===platform)?.connected ?? (platform==='kugou' && library.connected)).map(platform=>({platform,liked:platform==='kugou'?lists.get('demo-favorites')!.some(row=>row.id===p.id):!!platformLikes.get(platform)?.has(p.id),canFavorite:true,playlists:platform==='kugou'?library.playlists.filter(list=>list.editable):[]}));
        const current=providers.find(provider=>provider.platform===(library.now.platform || 'kugou'));
        library.menu = { id:p.id,liked:current?.liked || false,canFavorite:!!current,playlists:current?.playlists || [],providers }; break;
      }
      case 'library.favorite': {
        const target=p.platform || (player.trackId===p.id?library.now.platform:'kugou');
        if(target && target!=='kugou') {
          online(p.id);
          const provider=library.menu.providers?.find(provider=>provider.platform===target) || fail('请重新打开歌曲菜单');
          if(library.menu.id!==p.id)fail('请重新打开歌曲菜单');
          const liked=platformLikes.get(target) || new Set<string>();
          if(p.enabled)liked.add(p.id);else liked.delete(p.id);platformLikes.set(target,liked);provider.liked=!!p.enabled;
          if(library.now.platform===target && player.trackId===p.id)library.now.liked=!!p.enabled;
          break;
        }
        const song = online(p.id); const rows = lists.get('demo-favorites')!.filter(row => row.id !== p.id);
        if (p.enabled) rows.push({ ...song }); lists.set('demo-favorites', rows);
        library.menu.liked = !!p.enabled; if (player.trackId === p.id) library.now.liked = !!p.enabled; break;
      }
      case 'library.add': {
        const song = online(p.id); const list = library.playlists.find(list => list.id === p.playlistId && list.editable) || fail('此歌单不可编辑');
        const rows = lists.get(list.id)!; if (!rows.some(row => row.id === p.id)) rows.push({ ...song }); break;
      }
      case 'library.login': case 'library.logout': {
        const platform=(p.platform || 'kugou') as MusicPlatform;
        if(!['kugou','netease','qq'].includes(platform))fail('未知账号平台');
        accounts.find(a=>a.platform===platform)!.connected=command==='library.login';
        library.loginPlatform=platform;library.connected=accounts.some(a=>a.connected);
        library.notice=command==='library.login'?'已登录虚拟演示账号，不连接真实服务。':'已退出所选虚拟演示账号。';break;
      }
      case 'library.sync': library.notice = '演示数据无需同步。'; break;
      case 'library.cancel': break;
      default: fail('不支持的演示命令', 404);
    }
    const id = String(++operationId);
    library.operation = { id, status: 'completed', kind: ['library.favorite', 'library.add'].includes(command) ? 'song_update' : command, error: '' };
    return { id };
  }
  return {
    cefQuery(query) {
      const id = ++requestId;
      try {
        const { version, command, params } = JSON.parse(query.request);
        if (version !== 1) fail('无效协议版本', 400);
        if (command === 'player.subscribe' && query.persistent) { listeners.set(id, query.onSuccess); emit(); }
        else if (command === 'changes.subscribe' && query.persistent && params?.domain === 'library') { libraryChangeListeners.set(id, query.onSuccess); }
        else if (command === 'desktopLyrics.subscribe') { desktopListeners.set(id, query.onSuccess); query.onSuccess(JSON.stringify({ version: 1, event: 'desktopLyrics.changed', state: desktop })); }
        else query.onSuccess(JSON.stringify({ version: 1, result: run(command, params || {}) }));
      } catch (error) { query.onFailure(error instanceof NativeError ? error.code : 400, error instanceof Error ? error.message : '演示请求失败'); }
      return id;
    },
    cefQueryCancel(id) { listeners.delete(id); libraryChangeListeners.delete(id); desktopListeners.delete(id); emit(); }
  };
}
