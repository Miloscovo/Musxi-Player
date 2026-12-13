import assert from 'node:assert/strict';
import { test } from 'node:test';
import { createDemoLibrary, demoSongs } from '../src/demo/data.ts';
import { collectionRows } from '../src/composables/useCollectionRows.ts';
import { settleSearch } from '../src/composables/useSearchResults.ts';
import { matchingTrack } from '../src/composables/useTrackMetadata.ts';

const [a, b] = demoSongs();
const result = { ...createDemoLibrary(), busy: false, keywords: 'same', search: [a], searchMore: true,
  searchPage: 1, operation: { id: '2', kind: 'search', status: 'completed' as const, error: '' } };
const request = { query: 'same', source: '', page: 1, rows: [], more: false, before: '1', operation: '2' };

test('repeated searches ignore prior snapshots and never republish retained rows on failure', () => {
  assert.equal(settleSearch(request, { ...result, operation: { ...result.operation, id: '1' } }), request);
  assert.equal(settleSearch(request, { ...result, operation: { ...result.operation, status: 'pending' } }), request);
  for (const status of ['cancelled', 'failed'] as const) {
    const failed = settleSearch(request, { ...result, operation: { ...result.operation, status } });
    assert.deepEqual(failed.rows, []);
    assert.equal(failed.more, false);
    assert.equal(failed.operation, null);
  }
  for (const stale of [{ keywords: 'other' }, { searchPage: 2 }, { operation: { ...result.operation, id: '3' } }])
    assert.deepEqual(settleSearch(request, { ...result, ...stale }).rows, []);
});

test('audio can supersede the operation slot without mixing sources or consuming pending results', () => {
  const audio = { ...result, operation: { ...result.operation, id: '3', kind: 'audio' } };
  const external = { ...request, source: 'org.demo' };
  assert.equal(settleSearch(external, { ...audio, busy: true }), external);
  assert.deepEqual(settleSearch(external, audio).rows, []);
  const row = { ...a, id: 'ext:org.demo:' + 'a'.repeat(32) + ':ab' };
  assert.deepEqual(settleSearch(external, { ...audio, search: [row] }).rows, [row]);
  assert.deepEqual(settleSearch(request, { ...result, search: [row] }).rows, []);
});

test('search pagination updates duplicates in place and stops when no new ids arrive', () => {
  const first = settleSearch(request, result);
  assert.equal(first.more, true);
  const renamed = { ...a, name: 'updated' };
  const second = settleSearch({ ...first, page: 2, operation: '2' }, { ...result, searchPage: 2, search: [renamed, b, b] });
  assert.deepEqual(second.rows, [renamed, b]);
  assert.equal(settleSearch(second, result), second);
  assert.equal(settleSearch({ ...second, operation: '2' }, { ...result, searchPage: 2, search: [b] }).more, false);
});

test('late or rejected playlist opens cannot expose old local songs or hide recent songs', () => {
  const state = { ...result, tracks: [a], recent: [b], playlistId: 'local-folder:a' };
  const view = { state, view: 'library' as const, showTracks: true, requestedPlaylist: 'local-folder:b',
    playlistOpenRejected: false, playlistQuery: '', searchRows: [] };
  assert.deepEqual(collectionRows(view), { rows: [], waitingForPlaylist: true });
  const opened = { ...view, requestedPlaylist: state.playlistId };
  assert.deepEqual(collectionRows(opened).rows, [a]);
  assert.deepEqual(collectionRows({ ...opened, playlistOpenRejected: true }).rows, []);
  assert.deepEqual(collectionRows({ ...view, view: 'recent' }).rows, [b]);
});

test('main and overlay metadata require a matching track when the host supplies identity', () => {
  const now = { name: a.name, artist: a.artist, cover: 'a' };
  assert.equal(matchingTrack(b.id, { now, queueCurrentId: a.id }), undefined);
  assert.equal(matchingTrack(b.id, { now, queueCurrentId: '' }), undefined);
  assert.equal(matchingTrack('', { now }), undefined);
  assert.equal(matchingTrack(a.id, { now, queueCurrentId: a.id }), now);
  assert.equal(matchingTrack(a.id, { now }), now);
});
