import assert from 'node:assert/strict';
import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import test from 'node:test';
import { computeQueuePageMetrics, useQueueVm } from '../src/viewmodels/queueVm.ts';
import type { LibraryState, Track } from '../src/native/library.ts';
import { resolvePlaybackIdentity } from '../src/native/adapter/identity.ts';

function makeTrack(id: string): Track {
  return {
    id,
    name: `Song ${id}`,
    artist: 'Artist',
    cover: '',
    duration: 180000,
    count: 0,
    editable: false,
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
    now: { name: 'Song', artist: 'Artist', cover: '', platform: 'kugou' },
    menu: { id: '', liked: false, canFavorite: true, playlists: [] },
    operation: { id: '0', status: 'idle', kind: '', error: '' },
    ...overrides,
  };
}

test('computeQueuePageMetrics respects custom pageSize, clamps page, and encodes pageSize in listKey', () => {
  const libraryState = makeState({
    pageSize: 25,
    queueCurrentId: 'kugou:2',
    queueSnapshot: { version: 'v3', count: 60, currentIndex: 27 },
  });
  const identity = resolvePlaybackIdentity(
    { opened: true, trackId: 'kugou:2' },
    libraryState,
  );

  const defaultMetrics = computeQueuePageMetrics({
    libraryState,
    identity,
    retry: 0,
  });
  assert.equal(defaultMetrics.pageSize, 25);
  assert.equal(defaultMetrics.pages, 3);
  assert.equal(defaultMetrics.currentPage, 2);
  assert.equal(defaultMetrics.page, 2);
  assert.equal(defaultMetrics.pageStart, 25);
  assert.equal(defaultMetrics.listKey, 'v3/25/2/0');

  const clamped = computeQueuePageMetrics({
    libraryState,
    identity,
    selection: { id: defaultMetrics.selectionKey, page: 99 },
    retry: 2,
  });
  assert.equal(clamped.page, 3);
  assert.equal(clamped.pageStart, 50);
  assert.equal(clamped.listKey, 'v3/25/3/2');
});

test('computeQueuePageMetrics tracks queueSelection identity for duplicate queue entries and inline queue fallback', () => {
  const libraryState = makeState({
    queueCurrentId: 'qq:10',
    queueSelection: { id: 'entry-b', index: 1 },
    queue: [makeTrack('qq:10'), makeTrack('qq:10')],
  });
  const identity = resolvePlaybackIdentity(
    { opened: true, trackId: 'qq:10', queueEntryId: 'entry-b' },
    libraryState,
  );
  const metrics = computeQueuePageMetrics({
    libraryState,
    identity,
    retry: 0,
  });
  assert.equal(metrics.count, 2);
  assert.equal(metrics.page, 1);
  assert.equal(metrics.pageStart, 0);
  assert.equal(metrics.selectionKey, 'entry-b:1');
});

test('canPlayRow allows external extension tracks while offline and still respects pending', () => {
  const externalId = `ext:org.example.source:${'a'.repeat(32)}:track-1`;
  let vm: ReturnType<typeof useQueueVm> | undefined;

  function Probe({ library }: { library: Parameters<typeof useQueueVm>[0]['library'] }) {
    vm = useQueueVm({ library, open: false });
    return null;
  }

  const makeLibrary = (pending: boolean, connected: boolean) => ({
    state: makeState({ connected, queue: [makeTrack(externalId)] }),
    pending,
  }) as unknown as Parameters<typeof useQueueVm>[0]['library'];

  renderToStaticMarkup(createElement(Probe, { library: makeLibrary(false, false) }));
  assert.equal(vm?.canPlayRow(makeTrack(externalId)), true);
  assert.equal(vm?.canPlayRow(makeTrack('local:song.flac')), true);
  assert.equal(vm?.canPlayRow(makeTrack('kugou:1')), false);

  renderToStaticMarkup(createElement(Probe, { library: makeLibrary(false, true) }));
  assert.equal(vm?.canPlayRow(makeTrack('kugou:1')), true);

  renderToStaticMarkup(createElement(Probe, { library: makeLibrary(true, false) }));
  assert.equal(vm?.canPlayRow(makeTrack(externalId)), false);
  assert.equal(vm?.canPlayRow(makeTrack('local:song.flac')), false);
});
