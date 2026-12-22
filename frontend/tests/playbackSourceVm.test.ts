import assert from 'node:assert/strict';
import test from 'node:test';
import {
  inferTrackOriginPlatform,
  resolvePlaybackSourceSlot,
} from '../src/viewmodels/playbackSourceVm.ts';

test('inferTrackOriginPlatform honors explicit platform and falls back to track ID prefix', () => {
  assert.equal(inferTrackOriginPlatform('netease:123'), 'netease');
  assert.equal(inferTrackOriginPlatform('qq:abc'), 'qq');
  assert.equal(inferTrackOriginPlatform('kugou:xyz'), 'kugou');
  assert.equal(inferTrackOriginPlatform('local:song.flac'), 'local');
  assert.equal(inferTrackOriginPlatform('cue:album:1'), 'cue');
  assert.equal(inferTrackOriginPlatform('local:cue:album:1'), 'cue');
  assert.equal(
    inferTrackOriginPlatform('ext:org.example.src:0123456789abcdef0123456789abcdef:aabb'),
    'ext:org.example.src:0123456789abcdef0123456789abcdef',
  );
  assert.equal(inferTrackOriginPlatform('netease:123', 'qq'), 'qq');
  assert.equal(inferTrackOriginPlatform('ext:'), 'ext:');
  assert.equal(inferTrackOriginPlatform('ext:foo'), 'ext:');
  assert.equal(inferTrackOriginPlatform(''), '');
});

test('resolvePlaybackSourceSlot marks borrowed builtin and external sources only on active rows', () => {
  const normal = resolvePlaybackSourceSlot({
    trackId: 'netease:100',
    actualPlatform: 'netease',
    isCurrent: true,
    entryId: 'q-1',
  });
  assert.equal(normal.isBorrowed, false);
  assert.equal(normal.borrowedCompactLabel, '');
  assert.equal(normal.borrowedTooltip, '');
  assert.equal(normal.compactSourceLabel, '网易云');
  assert.equal(normal.entryId, 'q-1');

  const borrowedBuiltin = resolvePlaybackSourceSlot({
    trackId: 'netease:100',
    actualPlatform: 'qq',
    isCurrent: true,
    entryId: 'q-2',
  });
  assert.equal(borrowedBuiltin.isBorrowed, true);
  assert.equal(borrowedBuiltin.origin, 'netease');
  assert.equal(borrowedBuiltin.actual, 'qq');
  assert.equal(borrowedBuiltin.borrowedCompactLabel, '借源 · QQ');
  assert.equal(borrowedBuiltin.borrowedTooltip, '网易云音乐 · 由QQ音乐提供');

  const borrowedExternal = resolvePlaybackSourceSlot({
    trackId: 'netease:100',
    actualPlatform: 'ext:org.example.source:0123456789abcdef0123456789abcdef',
    actualLabel: '示例音源',
    isCurrent: true,
  });
  assert.equal(borrowedExternal.isBorrowed, true);
  assert.equal(borrowedExternal.isExternal, true);
  assert.equal(borrowedExternal.borrowedCompactLabel, '借源 · 示例音源');
  assert.equal(borrowedExternal.borrowedTooltip, '网易云音乐 · 由示例音源提供');

  const inactiveRow = resolvePlaybackSourceSlot({
    trackId: 'netease:100',
    actualPlatform: 'qq',
    isCurrent: false,
  });
  assert.equal(inactiveRow.isBorrowed, false);
  assert.equal(inactiveRow.borrowedTooltip, '');

  const localTrack = resolvePlaybackSourceSlot({
    trackId: 'local:test.flac',
    actualPlatform: 'qq',
    isCurrent: true,
  });
  assert.equal(localTrack.isBorrowed, false);

  const cueTrack = resolvePlaybackSourceSlot({
    trackId: 'cue:disc:1',
    actualPlatform: 'kugou',
    isCurrent: true,
  });
  assert.equal(cueTrack.isBorrowed, false);
});
