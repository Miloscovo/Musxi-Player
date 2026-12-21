import assert from 'node:assert/strict';
import test from 'node:test';
import { buildTrackActionMenuVm } from '../src/viewmodels/trackActionMenuVm.ts';
import type { LibraryState, Track } from '../src/native/library.ts';

function makePlaylist(id: string, name: string): Track {
  return {
    id,
    name,
    artist: '',
    cover: '',
    duration: 0,
    count: 10,
    editable: true,
  };
}

function makeState(overrides: Partial<LibraryState> = {}): LibraryState {
  return {
    connected: true,
    busy: false,
    user: 'Tester',
    status: '',
    notice: '',
    qr: '',
    avatar: '',
    playlists: [],
    tracks: [],
    trackCount: 0,
    playlistId: '',
    playlistName: '',
    search: [],
    keywords: '',
    searchPage: 1,
    searchMore: false,
    searchTotal: 0,
    now: { name: 'Song', artist: 'Artist', cover: '', platform: 'kugou', liked: false },
    menu: { id: '', liked: false, canFavorite: true, playlists: [] },
    operation: { id: '0', status: 'idle', kind: '', error: '' },
    ...overrides,
  };
}

test('local and cue tracks report isLocal, unliked, and original quality', () => {
  for (const trackId of ['local:song-1', 'cue:sheet-1:01']) {
    const vm = buildTrackActionMenuVm({
      trackId,
      state: makeState({ connected: false }),
      pending: false,
    });
    assert.equal(vm.isLocal, true);
    assert.equal(vm.isExternal, false);
    assert.equal(vm.unavailable, false);
    assert.equal(vm.liked, false);
    assert.deepEqual(vm.qualities, {
      ready: true,
      loading: false,
      options: [{ id: 'original', name: '原始音质', selected: true, disabled: false }],
      emptyText: '',
    });
  }
});

test('external tracks format platform label and hide unsupported favorite/playlist actions', () => {
  const extPlatform = `ext:org.example.fixture:${'a'.repeat(32)}` as const;
  const trackId = `${extPlatform}:010203`;

  const supported = buildTrackActionMenuVm({
    trackId,
    state: makeState({
      connected: false,
      now: { name: 'Ext', artist: 'A', cover: '', platform: extPlatform, platformLabel: '示例扩展' },
      menu: {
        id: trackId,
        liked: true,
        canFavorite: true,
        playlists: [makePlaylist('ext-pl-1', '扩展歌单')],
      },
    }),
    pending: false,
  });

  assert.equal(supported.isExternal, true);
  assert.equal(supported.unavailable, false);
  assert.equal(supported.ready, true);
  assert.equal(supported.liked, true);
  assert.equal(supported.showFavorite, true);
  assert.equal(supported.showAddToPlaylist, true);
  assert.equal(supported.favoriteTargets.length, 1);
  assert.equal(supported.favoriteTargets[0].label, '示例扩展');
  assert.equal(supported.playlistGroups.length, 1);
  assert.equal(supported.playlistGroups[0].playlists[0].name, '扩展歌单');

  const unsupported = buildTrackActionMenuVm({
    trackId,
    state: makeState({
      now: { name: 'Ext', artist: 'A', cover: '', platform: extPlatform },
      menu: { id: trackId, liked: false, canFavorite: false, playlists: [] },
    }),
    pending: false,
  });

  assert.equal(unsupported.showFavorite, false);
  assert.equal(unsupported.showAddToPlaylist, false);
});

test('single-platform fallback uses full platform names and flat playlists', () => {
  const vm = buildTrackActionMenuVm({
    trackId: 'netease:12345',
    state: makeState({
      now: { name: 'Song', artist: 'Artist', cover: '', platform: 'netease', liked: true },
      menu: {
        id: 'netease:12345',
        liked: true,
        canFavorite: true,
        playlists: [makePlaylist('ne-1', '深夜歌单')],
      },
    }),
    pending: false,
  });

  assert.equal(vm.ready, true);
  assert.equal(vm.hasProviders, false);
  assert.equal(vm.liked, true);
  assert.equal(vm.favoriteTargets.length, 1);
  assert.equal(vm.favoriteTargets[0].label, '网易云音乐');
  assert.equal(vm.favoriteTargets[0].platform, undefined);
  assert.equal(vm.playlistGroups.length, 1);
  assert.equal(vm.playlistGroups[0].label, '网易云音乐');
  assert.equal(vm.playlistGroups[0].playlists.length, 1);
});

test('multi-platform providers group favorites and playlists by platform full names', () => {
  const vm = buildTrackActionMenuVm({
    trackId: 'qq:999',
    state: makeState({
      menu: {
        id: 'qq:999',
        liked: true,
        canFavorite: true,
        playlists: [],
        providers: [
          {
            platform: 'netease',
            liked: true,
            canFavorite: true,
            playlists: [makePlaylist('ne-pl', '网易歌单')],
          },
          {
            platform: 'kugou',
            liked: false,
            canFavorite: true,
            playlists: [],
          },
          {
            platform: 'qq',
            liked: false,
            canFavorite: false,
            playlists: [makePlaylist('qq-pl', 'QQ 歌单')],
          },
        ],
      },
    }),
    pending: false,
  });

  assert.equal(vm.hasProviders, true);
  assert.equal(vm.liked, true);
  assert.deepEqual(
    vm.favoriteTargets.map(t => ({
      platform: t.platform,
      label: t.label,
      liked: t.liked,
      disabled: t.disabled,
    })),
    [
      { platform: 'netease', label: '网易云音乐', liked: true, disabled: false },
      { platform: 'kugou', label: '酷狗音乐', liked: false, disabled: false },
      { platform: 'qq', label: 'QQ音乐', liked: false, disabled: true },
    ],
  );
  assert.deepEqual(
    vm.playlistGroups.map(g => ({
      platform: g.platform,
      label: g.label,
      count: g.playlists.length,
    })),
    [
      { platform: 'netease', label: '网易云音乐', count: 1 },
      { platform: 'qq', label: 'QQ音乐', count: 1 },
    ],
  );
});

test('quality options, loading/empty texts, and not-ready error fallbacks behave accurately', () => {
  const onlineQualities = buildTrackActionMenuVm({
    trackId: 'kugou:1',
    state: makeState({
      qualities: {
        id: 'kugou:1',
        current: 'flac',
        options: [
          { id: '320', name: '高品 320k' },
          { id: 'flac', name: '无损 FLAC' },
        ],
      },
    }),
    pending: false,
  });
  assert.equal(onlineQualities.qualities.ready, true);
  assert.deepEqual(onlineQualities.qualities.options, [
    { id: '320', name: '高品 320k', selected: false, disabled: false },
    { id: 'flac', name: '无损 FLAC', selected: true, disabled: false },
  ]);

  const loadingQualities = buildTrackActionMenuVm({
    trackId: 'kugou:1',
    state: makeState({
      operation: { id: 'q1', status: 'pending', kind: 'qualities', error: '' },
    }),
    pending: false,
  });
  assert.equal(loadingQualities.qualities.loading, true);
  assert.equal(loadingQualities.qualities.emptyText, '正在获取可用音质…');

  const emptyQualities = buildTrackActionMenuVm({
    trackId: 'kugou:1',
    state: makeState(),
    pending: false,
  });
  assert.equal(emptyQualities.qualities.loading, false);
  assert.equal(emptyQualities.qualities.emptyText, '暂无可确认的可用音质');
  assert.equal(emptyQualities.ready, false);
  assert.equal(emptyQualities.loadingText, '正在读取歌曲信息…');

  const errored = buildTrackActionMenuVm({
    trackId: 'kugou:1',
    state: makeState(),
    pending: false,
    error: '网络连接失败',
  });
  assert.equal(errored.loadingText, '网络连接失败');
});

test('inferTrackPlatform prioritizes trackId prefix over now.platform and avoids leaking external labels', () => {
  const neteaseVm = buildTrackActionMenuVm({
    trackId: 'netease:123',
    state: makeState({
      now: { name: 'Playing', artist: 'A', cover: '', platform: 'kugou', liked: false },
      menu: {
        id: 'netease:123',
        liked: false,
        canFavorite: true,
        playlists: [makePlaylist('ne-pl', '网易歌单')],
      },
    }),
    pending: false,
  });
  assert.equal(neteaseVm.favoriteTargets[0].label, '网易云音乐');
  assert.equal(neteaseVm.playlistGroups[0].label, '网易云音乐');

  const qqVm = buildTrackActionMenuVm({
    trackId: 'qq:456',
    state: makeState({
      now: { name: 'Playing', artist: 'A', cover: '', platform: 'kugou', liked: false },
      menu: {
        id: 'qq:456',
        liked: false,
        canFavorite: true,
        playlists: [makePlaylist('qq-pl', 'QQ 歌单')],
      },
    }),
    pending: false,
  });
  assert.equal(qqVm.favoriteTargets[0].label, 'QQ音乐');
  assert.equal(qqVm.playlistGroups[0].label, 'QQ音乐');

  const extA = `ext:org.example.sourcea:${'a'.repeat(32)}` as const;
  const extB = `ext:org.example.sourceb:${'b'.repeat(32)}` as const;
  const extTrackB = `${extB}:track-9`;
  const extVm = buildTrackActionMenuVm({
    trackId: extTrackB,
    state: makeState({
      now: { name: 'Playing A', artist: 'A', cover: '', platform: extA, platformLabel: '源A标签' },
      menu: {
        id: extTrackB,
        liked: false,
        canFavorite: true,
        playlists: [makePlaylist('ext-b-pl', 'B 歌单')],
      },
    }),
    pending: false,
  });
  assert.notEqual(extVm.favoriteTargets[0].label, '源A标签');
  assert.notEqual(extVm.playlistGroups[0].label, '源A标签');
});
