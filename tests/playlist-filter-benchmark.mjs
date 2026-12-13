import assert from 'node:assert/strict';
import { createPlaylistFilter, PlaylistPages } from '../frontend/src/composables/playlistPages.ts';
import { trackPageSize } from '../frontend/src/native/library.ts';

const report = [];
for (const count of [10000, 50000, 100000]) {
  const rows = Array.from({length:count}, (_, i) => ({
    id: String(i), name: i === count - 1 ? 'OnlyLast' : 'Track ' + i, artist:i % 10 ? 'Artist' : 'Other', album:'Album'
  }));
  for (const mode of ['full', 'single', 'batch', 'dense-single', 'dense-batch', 'typing']) {
    const dense = mode.startsWith('dense');
    const batch = mode.endsWith('batch');
    const samples = [];
    for (let trial = -1; trial < 3; trial++) {
      const pages = new PlaylistPages();
      const filter = createPlaylistFilter(dense ? 'artist' : 'onlylast');
      let filterMs = 0;
      const start = performance.now();
      let updates = 0;
      const read = async page => ({
        playlistId:'list', trackCount:count, tracks:rows.slice((page - 1) * trackPageSize, page * trackPageSize),
        trackSnapshot:{session:'benchmark',revision:1,unchangedPrefix:0}
      });
      if (mode === 'typing') {
        for (const query of ['t','tr','tra','trac','track','track ','track 9','track 99','track 9','onlylast']) {
          const before = performance.now();
          const matches = createPlaylistFilter(query.trim())(rows);
          filterMs += performance.now() - before;
          assert.equal(matches.length, query === 'onlylast' ? 1 : query === 't' ? count : query.startsWith('track 9') ? rows.filter(r => r.name.toLowerCase().includes(query)).length : count - 1);
          updates++;
        }
      } else for (let page = 1; page <= count / trackPageSize;) {
        const {state,page:last} = await pages.update(await read(page), page, read,
          batch && page > 1 ? performance.now() + 16 : 0);
        updates++;
        page = last + 1;
        const before = performance.now();
        const matches = mode === 'full'
          ? state.tracks.filter(song => [song.name,song.artist,song.album ?? ''].some(v => v.toLocaleLowerCase().includes('onlylast')))
          : filter(state.tracks);
        filterMs += performance.now() - before;
        assert.equal(matches.length, dense ? last * trackPageSize * 0.9 : last * trackPageSize === count ? 1 : 0);
        if (!dense && matches.length) assert.equal(matches[0], rows[count - 1]);
      }
      if (trial >= 0) samples.push({updates,filterMs,totalMs:performance.now() - start});
    }
    report.push({count,mode,samples});
  }
}
console.log(JSON.stringify(report,null,2));
