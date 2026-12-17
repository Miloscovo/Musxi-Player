import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  LEGACY_V1_CAPABILITIES,
  createCapabilityNegotiator,
  parseHostCapabilities,
} from '../src/native/capabilities.ts';
import { createNativeClient } from '../src/native/client.ts';
import { parsePlayerState } from '../src/native/types.ts';
import { parseLibraryState, type Track } from '../src/native/library.ts';
import {
  isSelectedQueueRow,
  queueRowKey,
  resolvePlaybackIdentity,
  resolveTrackMetadata,
} from '../src/native/adapter/identity.ts';
import {
  formatBorrowedSourceLabel,
  formatPlatformName,
  isExternalTrackId,
  isLocalTrackId,
  trackOriginKind,
} from '../src/native/adapter/platformRegistry.ts';
import { matchingTrack } from '../src/composables/useTrackMetadata.ts';
import { isCurrentSong } from '../src/lib/songPlayback.ts';
import { createDemoLibrary } from '../src/demo/data.ts';
import type { CefTransport } from '../src/native/transport.ts';

function makeTrack(id: string, extra: Partial<Track> = {}): Track {
  return {
    id,
    name: `Song ${id}`,
    artist: 'Artist',
    cover: '',
    duration: 180_000,
    count: 0,
    editable: false,
    ...extra,
  };
}

test('parseHostCapabilities handles defaults, clamping, and unknown fields', () => {
  assert.deepEqual(parseHostCapabilities(null), LEGACY_V1_CAPABILITIES);
  assert.deepEqual(parseHostCapabilities({}), LEGACY_V1_CAPABILITIES);

  const parsed = parseHostCapabilities({
    protocolVersion: 2,
    defaultPageSize: 100,
    pagedQueue: true,
    trackSnapshot: true,
    queueEntryIds: true,
    sourceTrackId: true,
    multiPlatform: true,
    externalExtensions: true,
    futureFlag: 'ignored',
  });
  assert.equal(parsed.protocolVersion, 2);
  assert.equal(parsed.defaultPageSize, 100);
  assert.equal(parsed.queueEntryIds, true);
  assert.equal(parsed.sourceTrackId, true);
  assert.equal('futureFlag' in parsed, false);

  assert.equal(parseHostCapabilities({ defaultPageSize: 5 }).defaultPageSize, 10);
  assert.equal(parseHostCapabilities({ defaultPageSize: 999 }).defaultPageSize, 500);
  assert.equal(parseHostCapabilities({ defaultPageSize: 12.5 }).defaultPageSize, 50);
  assert.equal(parseHostCapabilities({ protocolVersion: 0 }).protocolVersion, 1);
});

test('createCapabilityNegotiator caches single-flight calls and falls back on 404/400', async () => {
  let calls = 0;
  let resolveQuery: ((reply: string) => void) | undefined;
  const newHost: CefTransport = {
    cefQuery(query) {
      calls++;
      assert.equal(JSON.parse(query.request).command, 'app.getCapabilities');
      resolveQuery = query.onSuccess;
      return calls;
    },
    cefQueryCancel() {},
  };

  const negotiator = createCapabilityNegotiator(newHost);
  const p1 = negotiator.get();
  const p2 = negotiator.get();
  assert.equal(calls, 1);
  resolveQuery!(JSON.stringify({
    version: 1,
    result: { protocolVersion: 2, defaultPageSize: 80, queueEntryIds: true, sourceTrackId: true },
  }));
  const [c1, c2] = await Promise.all([p1, p2]);
  assert.equal(c1, c2);
  assert.equal(c1.protocolVersion, 2);
  assert.equal(c1.defaultPageSize, 80);
  assert.equal(c1.queueEntryIds, true);
  assert.equal(await negotiator.get(), c1);
  assert.equal(calls, 1);

  let legacyCalls = 0;
  const legacyHost: CefTransport = {
    cefQuery(query) {
      legacyCalls++;
      query.onFailure(404, 'Unknown command');
      return legacyCalls;
    },
    cefQueryCancel() {},
  };
  const client = createNativeClient(legacyHost);
  assert.deepEqual(await client.getCapabilities(), LEGACY_V1_CAPABILITIES);
  assert.deepEqual(await client.getCapabilities(), LEGACY_V1_CAPABILITIES);
  assert.equal(legacyCalls, 1);
});

test('parsePlayerState and parseLibraryState validate optional v2 identity fields', () => {
  const player = parsePlayerState({
    opened: true,
    playing: true,
    positionMs: 1200,
    durationMs: 240_000,
    volumePercent: 75,
    trackId: 'netease:1',
    sourceTrackId: 'qq:99',
    queueEntryId: 'qe-1',
  });
  assert.equal(player.sourceTrackId, 'qq:99');
  assert.equal(player.queueEntryId, 'qe-1');
  assert.throws(() => parsePlayerState({
    opened: true, playing: true, positionMs: 0, durationMs: 0, volumePercent: 50, trackId: 'a', sourceTrackId: 123,
  }), { code: 502 });
  assert.throws(() => parsePlayerState({
    opened: true, playing: true, positionMs: 0, durationMs: 0, volumePercent: 50, trackId: 'a', queueEntryId: null,
  }), { code: 502 });

  const base = createDemoLibrary();
  const valid = parseLibraryState({
    ...base,
    pageSize: 100,
    queueSelection: { id: 'qe-2', index: 1 },
    queue: [makeTrack('a', { entryId: 'qe-1' }), makeTrack('a', { entryId: 'qe-2' })],
    now: { ...base.now, sourceTrackId: 'qq:99' },
  });
  assert.equal(valid.pageSize, 100);
  assert.deepEqual(valid.queueSelection, { id: 'qe-2', index: 1 });
  assert.equal(valid.now.sourceTrackId, 'qq:99');
  assert.equal(valid.queue?.[1].entryId, 'qe-2');

  assert.equal(parseLibraryState({ ...base, queueSelection: null }).queueSelection, null);
  assert.throws(() => parseLibraryState({ ...base, queueSelection: { id: '', index: 0 } }), { code: 502 });
  assert.throws(() => parseLibraryState({ ...base, queueSelection: { id: 'qe-1', index: -1 } }), { code: 502 });
  assert.throws(() => parseLibraryState({ ...base, queueSelection: { id: 'qe-1', index: 1.5 } }), { code: 502 });
  assert.throws(() => parseLibraryState({ ...base, pageSize: 9 }), { code: 502 });
  assert.throws(() => parseLibraryState({ ...base, pageSize: 501 }), { code: 502 });
  assert.throws(() => parseLibraryState({ ...base, now: { ...base.now, sourceTrackId: 42 } }), { code: 502 });
  assert.throws(() => parseLibraryState({ ...base, queue: [makeTrack('a', { entryId: '' })] }), { code: 502 });
});

test('identity selects only the exact queue row for duplicate tracks and binds borrowed metadata to sourceTrackId', () => {
  const rows = [
    makeTrack('netease:A', { entryId: 'entry-0' }),
    makeTrack('netease:A', { entryId: 'entry-1' }),
    makeTrack('netease:B', { entryId: 'entry-2' }),
  ];

  const keys = rows.map((track, idx) => queueRowKey(track, idx));
  assert.equal(new Set(keys).size, rows.length);

  const fallbackRows = [makeTrack('netease:A'), makeTrack('netease:A'), makeTrack('netease:B')];
  assert.equal(new Set(fallbackRows.map((track, idx) => queueRowKey(track, idx))).size, 3);

  const player = {
    opened: true,
    trackId: 'netease:A',
    sourceTrackId: 'qq:borrowed-A',
    queueEntryId: 'entry-1',
  };
  const now = { name: 'Song A', artist: 'Artist', cover: 'cover', sourceTrackId: 'qq:borrowed-A' };
  const library = {
    queue: rows,
    queueCurrentId: 'netease:A',
    queueSelection: { id: 'entry-1', index: 1 },
    now,
  };

  const identity = resolvePlaybackIdentity(player, library);
  assert.equal(identity.sourceTrackId, 'qq:borrowed-A');
  assert.deepEqual(identity.queueSelection, { id: 'entry-1', index: 1 });
  assert.equal(identity.hasNativeQueueEntryId, true);

  assert.deepEqual(
    rows.map((track, idx) => isSelectedQueueRow(track, idx, identity, 'netease:A')),
    [false, true, false],
  );
  // Even without entryId on rows, index-based selection highlights only index 1.
  assert.deepEqual(
    fallbackRows.map((track, idx) => isSelectedQueueRow(track, idx, identity, 'netease:A')),
    [false, true, false],
  );

  // Borrowed metadata binds strictly to sourceTrackId, while queueSelection stays on original entry.
  assert.equal(resolveTrackMetadata(identity, library), now);
  assert.equal(matchingTrack('qq:borrowed-A', library), now);
  assert.equal(matchingTrack('netease:A', library), undefined);

  assert.equal(isCurrentSong(makeTrack('qq:borrowed-A'), identity), true);
  assert.equal(isCurrentSong(makeTrack('netease:A'), identity), false);
  assert.equal(isCurrentSong(makeTrack('qq:borrowed-A'), player), true);
});

test('platformRegistry formats platform names, origin kinds, and borrowed source labels', () => {
  const extPlatform = `ext:org.demo:${'a'.repeat(32)}`;
  const extTrackId = `${extPlatform}:abcd`;

  assert.equal(isLocalTrackId('local:1'), true);
  assert.equal(isLocalTrackId('cue:1'), true);
  assert.equal(isLocalTrackId('netease:1'), false);
  assert.equal(isExternalTrackId(extTrackId), true);
  assert.equal(isExternalTrackId('local:1'), false);

  assert.equal(trackOriginKind('local:1'), 'local');
  assert.equal(trackOriginKind('cue:album#1'), 'cue');
  assert.equal(trackOriginKind('local:cue:1'), 'cue');
  assert.equal(trackOriginKind(extTrackId, extPlatform), 'external');
  assert.equal(trackOriginKind('netease:1', 'netease'), 'builtin');

  assert.equal(formatPlatformName('kugou'), '酷狗音乐');
  assert.equal(formatPlatformName('netease'), '网易云音乐');
  assert.equal(formatPlatformName('qq'), 'QQ音乐');
  assert.equal(formatPlatformName('kuwo'), '酷我音乐');
  assert.equal(formatPlatformName('bilibili'), '哔哩哔哩');

  assert.equal(formatPlatformName('kugou', undefined, true), '酷狗');
  assert.equal(formatPlatformName('netease', undefined, true), '网易云');
  assert.equal(formatPlatformName('qq', undefined, true), 'QQ');
  assert.equal(formatPlatformName('kuwo', undefined, true), '酷我');
  assert.equal(formatPlatformName('bilibili', undefined, true), 'B站');

  assert.equal(formatPlatformName(extPlatform), '外部扩展音源');
  assert.equal(formatPlatformName(extPlatform, '演示扩展'), '演示扩展');

  assert.equal(formatBorrowedSourceLabel('netease', 'qq'), '网易云音乐 · 由QQ音乐提供');
  assert.equal(formatBorrowedSourceLabel('kugou', extPlatform, '自建源'), '酷狗音乐 · 由自建源提供');
});

test('capabilities.reset prevents stale inflight responses from polluting cache, and identity handles player.queueEntryId', async () => {
  let rejectFirst!: (reason?: unknown) => void;
  let resolveSecond!: (value: unknown) => void;
  let callIndex = 0;
  const host: CefTransport = {
    cefQuery(query) {
      callIndex += 1;
      if (callIndex === 1) {
        rejectFirst = reason => query.onFailure(404, String(reason));
      } else {
        resolveSecond = value => query.onSuccess(JSON.stringify({ version: 1, result: value }));
      }
      return callIndex;
    },
    cefQueryCancel() {},
  };
  const negotiator = createCapabilityNegotiator(host);
  const first = negotiator.get();
  negotiator.reset();
  const second = negotiator.get();
  rejectFirst('stale');
  await first;
  assert.equal(negotiator.peek(), null);
  resolveSecond({ protocolVersion: 2, queueEntryIds: true });
  const settled = await second;
  assert.equal(settled.queueEntryIds, true);
  assert.equal(negotiator.peek()?.queueEntryIds, true);

  const playerFallback = resolvePlaybackIdentity(
    { opened: true, trackId: 'a', queueEntryId: 'entry-1' },
    { queue: [makeTrack('a', { entryId: 'entry-0' }), makeTrack('a', { entryId: 'entry-1' })] },
  );
  assert.equal(playerFallback.hasNativeQueueEntryId, true);
  assert.deepEqual(playerFallback.queueSelection, { id: 'entry-1', index: 1 });

  assert.equal(resolveTrackMetadata('a', {
    queueCurrentId: '',
    now: { name: 'A', artist: 'B', cover: '', platform: 'kugou' },
  }), undefined);
});
