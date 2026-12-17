import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createNativeClient } from '../src/native/client.ts';
import { parseLibraryState, parseLyrics, safeImage } from '../src/native/library.ts';
import { createPlaylistFilter, PlaylistPages } from '../src/composables/playlistPages.ts';
import { canOpenPlaylist } from '../src/lib/playlistLoadingCounts.ts';
import type { Track } from '../src/native/library.ts';
const snapshot = {
  connected: false, busy: false, user: '', status: '', notice: '', qr: '', avatar: '',
  playlists: [], tracks: [], trackCount: 0, playlistId: '', playlistName: '', search: [],
  keywords: '', searchPage: 1, searchMore: false, searchTotal: 0,
  now: { name: '', artist: '', cover: '' }, menu: { id: '', liked: false, canFavorite: false, playlists: [] },
  operation: { id: '0', status: 'idle', kind: '', error: '' }
};

test('external track and lyrics identities are scoped to their connection while pairing stays built-in', () => {
  const platform = `ext:org.example.fixture:${'a'.repeat(32)}`;
  const other = `ext:org.example.fixture:${'b'.repeat(32)}`;
  const row = { id: `${platform}:e88a82e68b8d`, platform, platforms: [platform], platformLabel: 'Fixture',
    name: 'Track', artist: '', cover: '', duration: 0, count: 0, editable: false };
  assert.deepEqual(parseLibraryState({ ...snapshot, tracks: [row] }).tracks, [row]);
  assert.equal(canOpenPlaylist(parseLibraryState({ ...snapshot, playlists: [row] }), row.id), true);
  assert.equal(canOpenPlaylist(parseLibraryState(snapshot), row.id), false);
  assert.throws(() => parseLibraryState({ ...snapshot, tracks: [{ ...row, platform: other }] }), { code: 502 });
  assert.throws(() => parseLibraryState({ ...snapshot, tracks: [{ ...row, id: `${platform}:abc` }] }), { code: 502 });
  assert.throws(() => parseLibraryState({ ...snapshot, pairing: { status: 'waiting', platforms: [platform] } }), { code: 502 });
  const lyrics = { id: row.id, platform, source: 'search', status: 'ready', kind: 'none', origin: '', lines: [] };
  assert.equal(parseLyrics(lyrics).platform, platform);
  assert.throws(() => parseLyrics({ ...lyrics, platform: other }), { code: 502 });
});

test('routes legacy and external searches through the same one-shot library bridge', async()=>{
  const calls:unknown[]=[];
  const client=createNativeClient({cefQuery(query){
    calls.push(JSON.parse(query.request));
    assert.equal(query.persistent,false);
    query.onSuccess(JSON.stringify({version:1,result:{id:'1'}}));
    return calls.length;
  },cefQueryCancel(){}});
  await client.library.search('tone',1);
  await client.library.search('tone',2,undefined,'org.example.fixture');
  await client.library.sourceCollections('org.example.fixture');
  assert.deepEqual(calls,[
    {version:1,command:'library.search',params:{keywords:'tone',page:1}},
    {version:1,command:'library.search',params:{keywords:'tone',page:2,extensionId:'org.example.fixture'}},
    {version:1,command:'library.sourceCollections',params:{extensionId:'org.example.fixture'}},
  ]);
});

test('cover size is optional and thumbnails request their own native variant',async()=>{
 const calls:unknown[]=[];
 const client=createNativeClient({cefQuery(query){const call=JSON.parse(query.request);calls.push(call.params);query.onSuccess(JSON.stringify({version:1,result:''}));return 1;},cefQueryCancel(){}});
 await client.library.image('https://p1.music.126.net/cover.jpg');
 await client.library.image('https://p1.music.126.net/cover.jpg',undefined,300);
 assert.deepEqual(calls,[{url:'https://p1.music.126.net/cover.jpg'},{url:'https://p1.music.126.net/cover.jpg',size:300}]);
});

test('confirmed playlist edits replace all loaded pages, including shifted and emptied pages', async () => {
  for (const removed of [0, 60, 100]) {
    const cache = new PlaylistPages();
    let tracks: Track[] = Array.from({ length: 101 }, (_, index) => ({ id: String(index), name: String(index), artist: '', cover: '', duration: 0, count: 0, editable: false }));
    let edit = '0';
    const read = async (page: number) => parseLibraryState({ ...snapshot, playlistId: 'liked', trackCount: tracks.length,
      tracks: tracks.slice((page - 1) * 50, page * 50), operation: { id: edit, status: 'completed', kind: 'song_update', error: '' } });
    for (let page = 1; page <= 3; page++) await cache.update(await read(page), page, read);
    tracks = tracks.filter(track => track.id !== String(removed)); edit = '1';
    const result = await cache.update(await read(3), 3, read);
    assert.equal(result?.page, 2);
    assert.deepEqual(result?.state.tracks, tracks);
    assert.equal(new Set(result?.state.tracks.map(track => track.id)).size, 100);
    assert.deepEqual((await cache.update(await read(2), 2, read))?.state.tracks, tracks);
  }
});

test('merged favorites replace platform labels and representatives even when the count is unchanged', async () => {
  const cache = new PlaylistPages();
  const row: Track = { id: 'netease:one', name: 'Song', artist: '', cover: '', duration: 0, count: 0, editable: false, platforms: ['netease', 'qq'] };
  const state = parseLibraryState({ ...snapshot, playlistId: 'musxi:cloud-favorites', trackCount: 1, tracks: [row] });
  await cache.update(state, 1, async () => state);
  const changed = { ...state, tracks: [{ ...row, id: 'qq:one', platforms: ['qq' as const] }], operation: { id: '1', status: 'completed' as const, kind: 'song_update', error: '' } };
  assert.deepEqual((await cache.update(changed, 1, async () => changed))?.state.tracks, changed.tracks);
  const empty = { ...changed, trackCount: 0, tracks: [], operation: { ...changed.operation, id: '2' } };
  assert.deepEqual((await cache.update(empty, 1, async () => empty))?.state.tracks, []);
});

test('page refresh refuses mixed playlist snapshots and retries after a racing operation', async () => {
  const cache = new PlaylistPages();
  const before = parseLibraryState({ ...snapshot, playlistId: 'liked', trackCount: 51 });
  await cache.update(before, 1, async () => before);
  const changed = { ...before, operation: { id: '1', status: 'completed' as const, kind: 'song_update', error: '' } };
  assert.equal(await cache.update(changed, 2, async () => ({ ...changed, playlistId: 'other' })), null);
  const later = { ...changed, operation: { ...changed.operation, id: '2', kind: 'song_menu' } };
  const pages: number[] = [];
  assert.ok(await cache.update(later, 2, async page => { pages.push(page); return later; }));
  assert.deepEqual(pages, [1]);
});

test('playlist refresh completion replaces cached pages even when playback owns the operation',async()=>{
  const pages=new PlaylistPages();
  const rows:Track[]=Array.from({length:75},(_,id)=>({id:String(id),name:'Cached',artist:'',cover:'',duration:0,count:0,editable:false}));
  let loading=true;
  const read=async(page:number)=>parseLibraryState({...snapshot,playlistId:'list',playlistLoading:loading,trackCount:rows.length,
    tracks:rows.slice((page-1)*50,page*50),operation:{id:'play',kind:'audio',status:'pending',error:''}});
  await pages.update(await read(1),1,read);await pages.update(await read(2),2,read);
  rows[0]={...rows[0],name:'Fresh'};loading=false;
  const updated=await pages.update(await read(2),2,read);
  assert.equal(updated?.state.tracks[0].name,'Fresh');assert.equal(updated?.state.tracks.length,75);
});
test('library snapshot rejects invalid rows and operation status', () => {
  assert.deepEqual(parseLibraryState(snapshot), snapshot);
  const startup={...snapshot,playlistsRefreshing:true,favoritesCountKnown:false,accounts:[{platform:'netease',name:'NetEase',connected:true,user:'Fixture',error:'',verifying:false,playlistsReady:true}]};
  assert.deepEqual(parseLibraryState(startup),startup);
  assert.throws(()=>parseLibraryState({...startup,accounts:[{...startup.accounts[0],playlistsReady:'yes'}]}),{code:502});
  assert.throws(() => parseLibraryState({ ...snapshot, tracks: [{ id: '1' }] }), { code: 502 });
  assert.throws(() => parseLibraryState({ ...snapshot, operation: { ...snapshot.operation, status: 'made-up' } }), { code: 502 });
  assert.throws(() => parseLibraryState({ ...snapshot, trackCount: -1 }), { code: 502 });
  assert.throws(() => parseLibraryState({ ...snapshot, queue: [{ id: 'invalid' }] }), { code: 502 });
  assert.throws(() => parseLibraryState({ ...snapshot, queueCurrentId: 5 }), { code: 502 });
  assert.throws(() => parseLibraryState({ ...snapshot, playbackOrder: 'invalid' }), { code: 502 });
  assert.throws(() => parseLibraryState({ ...snapshot, now: { ...snapshot.now, liked: 'yes' } }), { code: 502 });
  assert.throws(() => parseLibraryState({ ...snapshot, qualities: { id:'song',current:'',options:[{id:'invalid',name:'invalid'}] } }), { code: 502 });
});
test('images allow only raster data, never remote or executable URLs', () => {
  assert.equal(safeImage('https://example.com/a.jpg'), '');
  assert.equal(safeImage('data:image/svg+xml;base64,AAAA'), '');
  assert.equal(safeImage('data:image/png;base64,AAAA'), 'data:image/png;base64,AAAA');
});
test('platform metadata is optional for legacy hosts but rejects unknown providers',()=>{
  const favorite={id:'liked',name:'我喜欢',artist:'',cover:'',duration:0,count:1,editable:true,favorite:true};
  assert.equal(parseLibraryState({...snapshot,playlists:[favorite]}).playlists[0].favorite,true);
  assert.throws(()=>parseLibraryState({...snapshot,playlists:[{...favorite,favorite:'yes'}]}),{code:502});
  assert.equal(parseLibraryState({...snapshot,recent:[favorite]}).recent?.length,1);
  assert.throws(()=>parseLibraryState({...snapshot,recent:Array(501).fill(favorite)}),{code:502});
  assert.equal(parseLibraryState({...snapshot,now:{...snapshot.now,platform:'qq'}}).now.platform,'qq');
  assert.deepEqual(parseLibraryState({...snapshot,now:{...snapshot.now,platforms:['qq','netease']}}).now.platforms,['qq','netease']);
  assert.throws(()=>parseLibraryState({...snapshot,now:{...snapshot.now,platforms:['unknown']}}),{code:502});
  const provider={platform:'qq',liked:true,canFavorite:true,playlists:[]};
  assert.equal(parseLibraryState({...snapshot,menu:{...snapshot.menu,providers:[provider]}}).menu.providers?.[0].liked,true);
  assert.throws(()=>parseLibraryState({...snapshot,menu:{...snapshot.menu,providers:[provider,provider]}}),{code:502});
  assert.throws(()=>parseLibraryState({...snapshot,now:{...snapshot.now,platform:'invalid'}}),{code:502});
  const accounts=[{platform:'qq',name:'QQ 音乐',connected:true,user:'Account',error:''}];
  assert.equal(parseLibraryState({...snapshot,accounts,loginPlatform:'qq'}).accounts?.[0].platform,'qq');
  assert.throws(()=>parseLibraryState({...snapshot,accounts:[{...accounts[0],platform:'unknown'}]}),{code:502});
  assert.throws(()=>parseLibraryState({...snapshot,loginPlatform:'unknown'}),{code:502});
  assert.equal(parseLibraryState({...snapshot,accounts:[{...accounts[0],avatar:'data:image/png;base64,AAAA'}]}).accounts?.[0].avatar,'data:image/png;base64,AAAA');
  assert.throws(()=>parseLibraryState({...snapshot,accounts:[{...accounts[0],avatar:123}]}),{code:502});
  const track={id:'song',name:'Song',artist:'Artist',cover:'',duration:0,count:0,editable:false,platforms:['netease','qq']};
  assert.deepEqual(parseLibraryState({...snapshot,search:[track]}).search[0].platforms,['netease','qq']);
  assert.throws(()=>parseLibraryState({...snapshot,search:[{...track,platforms:['unknown']}]}),{code:502});
  assert.throws(()=>parseLibraryState({...snapshot,search:[{...track,platforms:['qq','qq']}]}),{code:502});
});
test('library client sends typed business actions and preserves operation IDs', async () => {
  const seen: unknown[] = [];
  const native = createNativeClient({ cefQuery(q) {
    seen.push(JSON.parse(q.request)); q.onSuccess(JSON.stringify({ version: 1, result: { id: '14' } })); return 1;
  }, cefQueryCancel() {} });
  assert.deepEqual(await native.library.play('search', 'track-id'), { id: '14' });
  await native.library.favorite('track-id', false); await native.library.add('track-id', 'playlist-id');
  assert.deepEqual(seen, [
    { version: 1, command: 'library.play', params: { source: 'search', id: 'track-id' } },
    { version: 1, command: 'library.favorite', params: { id: 'track-id', enabled: false } },
    { version: 1, command: 'library.add', params: { id: 'track-id', playlistId: 'playlist-id' } }
  ]);
  await native.library.importLocal();
  assert.deepEqual(seen.at(-1), { version: 1, command: 'library.importLocal', params: {} });
  await native.library.rescanLocal('local-folder:1');
  assert.deepEqual(seen.at(-1), { version: 1, command: 'library.rescanLocal', params: { id: 'local-folder:1' } });
  await native.library.removeLocalFolder('local-folder:1');
  assert.deepEqual(seen.at(-1), { version: 1, command: 'library.removeLocalFolder', params: { id: 'local-folder:1' } });
  await native.library.removeLocalTrack('local:1','musxi:local');
  assert.deepEqual(seen.at(-1), { version: 1, command: 'library.removeLocalTrack', params: { id: 'local:1', playlistId: 'musxi:local' } });
  await native.library.play('local', 'local:1');
  assert.deepEqual(seen.at(-1), { version: 1, command: 'library.play', params: { source: 'local', id: 'local:1' } });
  await native.library.queueNext('local', 'local:1');
  assert.deepEqual(seen.at(-1), { version: 1, command: 'library.queueNext', params: { source: 'local', id: 'local:1' } });
  await native.library.queueRemove('local:1');
  assert.deepEqual(seen.at(-1), { version: 1, command: 'library.queueRemove', params: { id: 'local:1' } });
  await native.library.queueClear();
  assert.deepEqual(seen.at(-1), { version: 1, command: 'library.queueClear', params: {} });
  await native.library.playPlaylist('playlist-id');
  assert.deepEqual(seen.at(-1), { version: 1, command: 'library.playPlaylist', params: { id: 'playlist-id' } });
  await native.library.setPlaybackOrder('repeat-one');
  assert.deepEqual(seen.at(-1), { version: 1, command: 'library.setPlaybackOrder', params: { order: 'repeat-one' } });
  await native.library.qualities('song');
  assert.deepEqual(seen.at(-1), { version: 1, command: 'library.qualities', params: { id: 'song' } });
  await native.library.setQuality('song','flac');
  assert.deepEqual(seen.at(-1), { version: 1, command: 'library.setQuality', params: { id: 'song', quality: 'flac' } });
  await native.library.setPlatform('song','qq');
  assert.deepEqual(seen.at(-1), { version: 1, command: 'library.setPlatform', params: { id: 'song', platform: 'qq' } });
  await native.library.favorite('song',false,undefined,'qq');
  assert.deepEqual(seen.at(-1), { version: 1, command: 'library.favorite', params: { id: 'song', enabled:false, platform:'qq' } });
  await native.library.add('song','qq:playlist',undefined,'qq');
  assert.deepEqual(seen.at(-1), { version: 1, command: 'library.add', params: { id: 'song', playlistId:'qq:playlist', platform:'qq' } });
  await native.library.login(undefined,'netease');
  assert.deepEqual(seen.at(-1),{version:1,command:'library.login',params:{platform:'netease'}});
  await native.library.logout(undefined,'qq');
  assert.deepEqual(seen.at(-1),{version:1,command:'library.logout',params:{platform:'qq'}});
  await native.library.pairStart('multi');
  assert.deepEqual(seen.at(-1),{version:1,command:'library.pairStart',params:{mode:'multi'}});
  await native.library.pairStart('single','netease');
  assert.deepEqual(seen.at(-1),{version:1,command:'library.pairStart',params:{mode:'single',platform:'netease'}});
  await native.library.pairStop();
  assert.deepEqual(seen.at(-1),{version:1,command:'library.pairStop',params:{}});
});
test('lyrics replies are validated before reaching the UI', () => {
  const reply = { status: 'ready', source: 'local', id: 'local:1', platform: 'local', origin: 'lrc-file', kind: 'synced', lines: [{ timeMs: 500, text: 'line' }] };
  assert.deepEqual(parseLyrics(reply), reply);
  assert.deepEqual(parseLyrics({ ...reply, status: 'pending', platform: '', origin: '', kind: 'none', lines: [] }).status, 'pending');
  for (const bad of [{ status: 'done' }, { source: 'elsewhere' }, { platform: 'spotify' }, { origin: 'web' }, { kind: 'karaoke' },
    { lines: [{ timeMs: -1, text: 'x' }] }, { lines: [{ timeMs: 1 }] }, { lines: 'x' }, { id: 7 }])
    assert.throws(() => parseLyrics({ ...reply, ...bad }), { code: 502 });
});

test('account membership accepts legacy snapshots and validates expiry before rendering',()=>{
  const account={platform:'netease',name:'网易云音乐',connected:true,user:'Fixture',error:''};
  assert.equal(parseLibraryState({...snapshot,accounts:[account]}).accounts?.[0].membership,undefined);
  assert.deepEqual(parseLibraryState({...snapshot,accounts:[{...account,membership:{name:'黑胶 VIP',expiresAt:1800000000000}}]}).accounts?.[0].membership,{name:'黑胶 VIP',expiresAt:1800000000000});
  for(const expiresAt of [NaN,-1,'tomorrow',253402300800000])assert.throws(()=>parseLibraryState({...snapshot,accounts:[{...account,membership:{name:'VIP',expiresAt}}]}),{code:502});
});

test('advanced quality IDs survive native snapshots without accepting unknown tiers',()=>{
 const options=['netease:hires','netease:jyeffect','kugou:high'].map(id=>({id,name:id}));
 const state={...snapshot,qualities:{id:'song',current:'netease:hires',options}};
 assert.deepEqual(parseLibraryState(state).qualities,state.qualities);
 assert.throws(()=>parseLibraryState({...state,qualities:{...state.qualities,options:[{id:'qq:nac',name:'Unsupported'}]}}));
  for(const id of ['netease:jymaster','qq:master','qq:atmos2','kugou:viper_clear','kugou:viper_tape'])
   assert.throws(()=>parseLibraryState({...state,qualities:{...state.qualities,options:[{id,name:'Removed'}]}}));
});

test('lan pairing state validates status, mode, platforms, and results',()=>{
  const pairing={
    status:'waiting',mode:'multi',platforms:['netease','kugou','qq'],
    qr:'data:image/png;base64,AAAA',code:'4829',computerName:'Desk',expiresAt:1800000000000,
    results:[{platform:'netease',ok:true,user:'测试用户'}],error:''
  };
  assert.deepEqual(parseLibraryState({...snapshot,pairing}).pairing,pairing);
  assert.throws(()=>parseLibraryState({...snapshot,pairing:{...pairing,status:'bad'}}),{code:502});
  assert.throws(()=>parseLibraryState({...snapshot,pairing:{...pairing,platforms:['spotify']}}),{code:502});
  assert.throws(()=>parseLibraryState({...snapshot,pairing:{...pairing,results:[{platform:'qq',ok:'yes'}]}}),{code:502});
});

const pagedRows = (count: number, suffix = ''): Track[] => Array.from({ length: count }, (_, id) => ({
  id: String(id), name: `Track ${id}${suffix}`, artist: '', cover: '', duration: 0, count: 0, editable: false
}));
const pagedState = (rows: Track[], page: number, revision: number, unchangedPrefix: number,
  operationId = 'operation', session = 'session') => parseLibraryState({
    ...snapshot, playlistId: 'large', trackCount: rows.length, tracks: rows.slice((page - 1) * 50, page * 50),
    operation: { id: operationId, status: 'completed', kind: 'song_update', error: '' },
    trackSnapshot: { session, revision, unchangedPrefix }
  });

test('finishing a 24-page playlist with identical content only needs the state read', async () => {
  const rows = pagedRows(1200);
  const cache = new PlaylistPages();
  const reads: number[] = [];
  const read = async (page: number) => { reads.push(page); return pagedState(rows, page, 1, 0, 'operation-1'); };
  const loaded = await cache.update({ ...pagedState(rows, 24, 1, 0, 'operation-1'), playlistLoading: true }, 24, read);
  assert.deepEqual(reads, Array.from({ length: 23 }, (_, index) => index + 1));
  assert.deepEqual(loaded?.state.tracks.map(track => track.id), rows.map(track => track.id));

  reads.length = 0;
  const operationChanged = await cache.update({ ...pagedState(rows, 24, 1, 0, 'operation-2'), playlistLoading: false }, 24, read);
  assert.deepEqual(reads, []);
  assert.equal(operationChanged?.state.tracks, loaded?.state.tracks);
  assert.equal(operationChanged?.state.playlistLoading, false);
});

test('same-size replacement refreshes earlier pages even if the operation is unchanged', async () => {
  const rows = pagedRows(101);
  const cache = new PlaylistPages();
  const reads: number[] = [];
  await cache.update(pagedState(rows, 3, 1, 0), 3, async page => pagedState(rows, page, 1, 0));
  rows[0] = { ...rows[0], name: 'Replaced first track' };
  reads.length = 0;
  const replaced = await cache.update(pagedState(rows, 3, 2, 0), 3, async page => {
    reads.push(page);
    return pagedState(rows, page, 2, 0);
  });
  assert.deepEqual(reads, [1, 2]);
  assert.deepEqual(replaced?.state.tracks, rows);
});

test('next revision reuses complete pages for append and truncate', async () => {
  const rows = pagedRows(1200);
  const cache = new PlaylistPages();
  const reads: number[] = [];
  const read = async (page: number, revision: number, unchangedPrefix: number) => {
    reads.push(page);
    return pagedState(rows, page, revision, unchangedPrefix);
  };
  await cache.update(pagedState(rows, 24, 1, 0), 24, page => read(page, 1, 0));

  rows.push(...pagedRows(10, ' appended').map(row => ({ ...row, id: `appended-${row.id}` })));
  reads.length = 0;
  const appended = await cache.update(pagedState(rows, 25, 2, 1200), 25, page => read(page, 2, 1200));
  assert.deepEqual(reads, []);
  assert.deepEqual(appended?.state.tracks, rows);

  rows.splice(1175);
  reads.length = 0;
  const truncated = await cache.update(pagedState(rows, 25, 3, 1175), 25, page => read(page, 3, 1175));
  assert.deepEqual(reads, [24]);
  assert.equal(truncated?.page, 24);
  assert.deepEqual(truncated?.state.tracks, rows);
  rows.splice(1000);
  reads.length = 0;
  const exact = await cache.update(pagedState(rows, 24, 4, 1000), 24, page => read(page, 4, 1000));
  assert.deepEqual(reads, []);
  assert.equal(exact?.page, 20);
  assert.deepEqual(exact?.state.tracks, rows);
});

test('crossed revisions or sessions abort without committing partial pages', async () => {
  const rows = pagedRows(150);
  const cache = new PlaylistPages();
  await cache.update(pagedState(rows, 3, 1, 0, 'operation', 'session-a'), 3,
    async page => pagedState(rows, page, 1, 0, 'operation', 'session-a'));

  const revisionReads: number[] = [];
  assert.equal(await cache.update(pagedState(rows, 3, 3, 150, 'operation', 'session-a'), 3, async page => {
    revisionReads.push(page);
    return pagedState(rows, page, page === 2 ? 2 : 3, 150, 'operation', 'session-a');
  }), null);
  assert.deepEqual(revisionReads, [1, 2]);

  revisionReads.length = 0;
  const retried = await cache.update(pagedState(rows, 3, 3, 150, 'operation', 'session-a'), 3, async page => {
    revisionReads.push(page);
    return pagedState(rows, page, 3, 150, 'operation', 'session-a');
  });
  assert.deepEqual(revisionReads, [1, 2]);
  assert.deepEqual(retried?.state.tracks, rows);

  const sessionReads: number[] = [];
  assert.equal(await cache.update(pagedState(rows, 3, 3, 150, 'operation', 'session-b'), 3, async page => {
    sessionReads.push(page);
    return pagedState(rows, page, 3, 150, 'operation', page === 2 ? 'session-a' : 'session-b');
  }), null);
  assert.deepEqual(sessionReads, [1, 2]);

  sessionReads.length = 0;
  const switched = await cache.update(pagedState(rows, 3, 3, 150, 'operation', 'session-b'), 3, async page => {
    sessionReads.push(page);
    return pagedState(rows, page, 3, 150, 'operation', 'session-b');
  });
  assert.deepEqual(sessionReads, [1, 2]);
  assert.deepEqual(switched?.state.tracks, rows);
});

test('native client validates playlist and queue pages with the advertised size', async () => {
  const rows = pagedRows(30);
  const initial = { ...pagedState(rows, 1, 3, 0), pageSize: 25, tracks: rows.slice(0, 25),
    queue: [], queueSnapshot: { version: 'v1', count: 30, currentIndex: 26 } };
  let response: unknown = initial;
  const { library } = createNativeClient({ cefQuery(query) {
    query.onSuccess(JSON.stringify({ version: 1, result: response }));
    return 1;
  }, cefQueryCancel() {} });
  const state = await library.getState(1, undefined, true);
  const queue = { ...initial.queueSnapshot, pageSize: state.pageSize };
  const tail = rows.slice(25);
  response = { playlistId: state.playlistId, trackSnapshot: state.trackSnapshot, page: 2, tracks: tail };
  assert.deepEqual((await library.getTrackPage(state, 2))?.tracks, tail);
  response = { version: 'v1', page: 2, queue: tail };
  assert.deepEqual(await library.getQueuePage(queue, 2), tail);
  response = { version: 'v1', page: 2, queue: [] };
  await assert.rejects(library.getQueuePage(queue, 2), { code: 502 });
  for (const invalid of [{ tracks: rows }, { pageSize: 0 }, { pageSize: 25.5 }, { pageSize: 50 }]) {
    response = { ...initial, ...invalid };
    await assert.rejects(library.getState(), { code: 502 });
  }
});

test('lightweight page requests are opt-in, version-bound and only retry stale snapshots', async () => {
  const rows = pagedRows(51);
  const versioned = pagedState(rows, 1, 3, 0);
  const legacy = parseLibraryState(snapshot);
  const calls: unknown[] = [];
  let response: unknown = legacy;
  let failure = 0;
  const client = createNativeClient({ cefQuery(query) {
    calls.push(JSON.parse(query.request));
    if (failure) query.onFailure(failure, 'fixture');
    else query.onSuccess(JSON.stringify({ version: 1, result: response }));
    return 1;
  }, cefQueryCancel() {} });
  assert.deepEqual(await client.library.getTrackPage(legacy, 1), legacy);
  const page = { playlistId: 'large', page: 2, trackSnapshot: versioned.trackSnapshot, tracks: rows.slice(50) };
  response = page;
  assert.deepEqual(await client.library.getTrackPage(versioned, 2), page);
  assert.deepEqual(calls, [
    { version: 1, command: 'library.getState', params: { page: 1 } },
    { version: 1, command: 'library.getTrackPage', params: { page: 2, playlistId: 'large', session: 'session', revision: 3 } }
  ]);
  for (const invalid of [{ page: 1 }, { playlistId: 'other' }, { tracks: [] },
    { trackSnapshot: { ...versioned.trackSnapshot, revision: 4 } }]) {
    response = { ...page, ...invalid };
    await assert.rejects(client.library.getTrackPage(versioned, 2), { code: 502 });
  }
  failure = 409;
  assert.equal(await client.library.getTrackPage(versioned, 2), null);
  failure = 503;
  await assert.rejects(client.library.getTrackPage(versioned, 2), { code: 503 });
  assert.equal(calls.length, 8);
  for (const invalid of [{ revision: -1 }, { session: '' }, { unchangedPrefix: 52 }]) {
    assert.throws(() => parseLibraryState({ ...versioned, trackSnapshot: { ...versioned.trackSnapshot, ...invalid } }), { code: 502 });
  }
});

test('a late page cannot overwrite a newer committed snapshot', async () => {
  const cache = new PlaylistPages();
  const rows = pagedRows(51);
  let resolveLate!: (value: ReturnType<typeof pagedState>) => void;
  const late = new Promise<ReturnType<typeof pagedState>>(resolve => { resolveLate = resolve; });
  const old = cache.update(pagedState(rows, 2, 1, 0), 2, () => late);
  const fresh = pagedRows(51, ' fresh');
  await cache.update(pagedState(fresh, 2, 2, 0), 2, async page => pagedState(fresh, page, 2, 0));
  resolveLate(pagedState(rows, 1, 1, 0));
  assert.equal(await old, null);
  const stable = await cache.update(pagedState(fresh, 2, 2, 0), 2, async () => assert.fail('unexpected read'));
  assert.deepEqual(stable?.state.tracks, fresh);
});

test('queue pages reject stale versions and malformed tail lengths', async () => {
  const queueSnapshot = { version:'host-7', count:51, currentIndex:50 };
  const queue = pagedRows(1);
  const state = { ...snapshot, queue:[], queueSnapshot };
  assert.throws(() => parseLibraryState({ ...state, queueSnapshot:{ ...queueSnapshot, currentIndex:51 } }), {code:502});
  let response: unknown = state;
  const client = createNativeClient({ cefQuery(query) {
    query.onSuccess(JSON.stringify({ version:1, result:response }));
    return 1;
  }, cefQueryCancel() {} });
  assert.deepEqual((await client.library.getState(1, undefined, true)).queueSnapshot, queueSnapshot);
  response = { version:'host-7', page:2, queue };
  assert.deepEqual(await client.library.getQueuePage(queueSnapshot, 2), queue);
  response = { version:'host-8', page:2, queue };
  await assert.rejects(client.library.getQueuePage(queueSnapshot, 2), { code:502 });
  response = { version:'host-7', page:2, queue:[] };
  await assert.rejects(client.library.getQueuePage(queueSnapshot, 2), { code:502 });
});

test('legacy hosts reject pagedQueue once and continue returning the full queue', async () => {
  let probes = 0;
  const queue = pagedRows(51);
  const client = createNativeClient({ cefQuery(query) {
    if (JSON.parse(query.request).params.pagedQueue) { probes++; query.onFailure(400, 'legacy'); }
    else query.onSuccess(JSON.stringify({ version:1, result:{ ...snapshot, queue } }));
    return 1;
  }, cefQueryCancel() {} });
  for (let i=0;i<2;i++) assert.deepEqual((await client.library.getState(1, undefined, true)).queue, queue);
  assert.equal(probes, 1);
});


test('a playlist filter reads only newly appended songs and keeps prior results immutable', async () => {
  const rows = pagedRows(101);
  rows[0].artist = 'MATCH';
  rows[100].album = 'Match';
  const pages = new PlaylistPages();
  const read = async (page: number) => pagedState(rows, page, 1, 0);
  const filter = createPlaylistFilter('match');
  const first = (await pages.update(await read(1), 1, read))!.state.tracks;
  let visits = 0;
  const title = first[0].name;
  Object.defineProperty(first[0], 'name', { get() { visits++; return title; } });
  const initial = filter(first);
  assert.deepEqual(initial.map(row => row.id), ['0']);
  const next = (await pages.update(await read(2), 2, read))!.state.tracks;
  assert.equal(filter(next), initial);
  const last = (await pages.update(await read(3), 3, read))!.state.tracks;
  const final = filter(last);
  assert.equal(visits, 1);
  assert.deepEqual(final.map(row => row.id), ['0', '100']);
  assert.equal(initial.length, 1);
  assert.equal(filter(last), final);
  assert.equal(createPlaylistFilter('')(last), last);
  assert.equal(createPlaylistFilter('track 100')(last).length, 1);
});

test('playlist filters invalidate on edits, truncated tails, skipped renders and legacy arrays', async () => {
  const pages = new PlaylistPages();
  const filter = createPlaylistFilter('hit');
  const rows = pagedRows(151);
  rows[1].name = rows[100].name = 'Hit';
  const read = async (page: number) => pagedState(rows, page, 1, 0);
  const first = (await pages.update(await read(1), 1, read))!.state.tracks;
  assert.equal(filter(first).length, 1);
  await pages.update(await read(2), 2, read);
  const third = (await pages.update(await read(3), 3, read))!.state.tracks;
  assert.equal(filter(third).length, 2);
  const changed = pagedRows(51);
  changed[50].artist = 'Hit';
  const edited = async (page: number) => pagedState(changed, page, 2, 0);
  const replacement = (await pages.update(await edited(2), 2, edited))!.state.tracks;
  assert.deepEqual(filter(replacement).map(row => row.id), ['50']);
  assert.deepEqual(filter(pagedRows(51)), []);
  assert.equal(filter(first).length, 1);
});

test('automatic filtering bounds batches, respects expired deadlines and preserves dense results', async () => {
  const rows = pagedRows(551);
  rows.forEach((row, index) => { if (index % 10) row.album = 'Album'; });
  const read = async (page: number) => pagedState(rows, page, 1, 0);
  const pages = new PlaylistPages();
  const filter = createPlaylistFilter('album');
  const all = createPlaylistFilter('track');
  const first = (await pages.update(await read(1), 1, read))!;
  const initial = filter(first.state.tracks);
  assert.equal(first.page, 1);
  assert.equal(all(first.state.tracks), first.state.tracks);
  for (const [page, deadline, expected] of [[2, -1, 2], [3, Infinity, 10], [11, Infinity, 12]]) {
    const result = (await pages.update(await read(page), page, read, deadline))!;
    assert.equal(result.page, expected);
    const loaded = result.state.tracks;
    assert.equal(loaded.length, Math.min(expected * 50, rows.length));
    assert.deepEqual(filter(loaded), loaded.filter(row => row.album === 'Album'));
    assert.equal(all(loaded), loaded);
  }
  assert.equal(initial.length, 45);
  assert.equal(first.state.tracks.length, 50);
});

test('a stale intermediate page discards the whole filter batch', async () => {
  const rows = pagedRows(400);
  const pages = new PlaylistPages();
  const read = async (page: number) => pagedState(rows, page, 1, 0);
  const first = (await pages.update(await read(1), 1, read))!;
  const stale = await pages.update(await read(2), 2,
    async index => pagedState(rows, index, index === 4 ? 2 : 1, 0), Infinity);
  assert.equal(stale, null);
  assert.equal((await pages.update(await read(1), 1, read))!.state.tracks, first.state.tracks);
  const retry = (await pages.update(await read(2), 2, read, Infinity))!;
  assert.deepEqual(retry.state.tracks.map(row => row.id), rows.map(row => row.id));
});

test('batched filtering agrees with full matching for mixed fields and partial final pages', async () => {
  const rows = pagedRows(1037);
  rows.forEach((row, i) => {
    if (i % 3 === 0) row.artist = '歌手 A';
    if (i % 7 === 0) row.album = 'Été';
    if (i % 11 === 0) row.name = '歌手 A';
  });
  const pages = new PlaylistPages();
  const read = async (page: number) => pagedState(rows, page, 1, 0);
  const filters = ['', '歌手', 'a', 'été', '1036', 'missing'].map(query => ({ query, filter: createPlaylistFilter(query) }));
  for (let page = 1; page <= Math.ceil(rows.length / 50);) {
    const result = (await pages.update(await read(page), page, read, page === 1 ? 0 : Infinity))!;
    const loaded = result.state.tracks;
    for (const {query, filter} of filters) {
      const expected = loaded.filter(song => [song.name, song.artist, song.album ?? '']
        .some(value => value.toLocaleLowerCase().includes(query)));
      assert.deepEqual(filter(loaded), expected);
    }
    page = result.page + 1;
  }
});
