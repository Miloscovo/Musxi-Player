// Run with Node 24 after building library-interface in Release mode.
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { PlaylistPages } from '../frontend/src/composables/playlistPages.ts';
import { parseLibraryState } from '../frontend/src/native/library.ts';

const root = path.resolve(import.meta.dirname, '..');
const build = path.resolve(root, process.argv[2] ?? 'build/cef-msvc');
const output = path.join(root, 'build', 'architecture');
mkdirSync(output, { recursive: true });
const dir = mkdtempSync(path.join(output, 'run-'));
console.log(dir);
function run(command, ...args) {
  return execFileSync(command, args, { cwd: root, encoding: 'utf8', windowsHide: true, timeout: 180000 }).trim();
}
function summarize(samples) {
  const ordered = samples.toSorted((a, b) => a - b);
  const rank = p => ordered[Math.ceil(p * ordered.length) - 1];
  return { median: rank(0.5), p95: rank(0.95), samples };
}

async function refreshBenchmark(total) {
  const pages = new PlaylistPages();
  const last = total / 50;
  const rows = Array.from({ length: total }, (_, i) => ({
    id: 'local:' + (i + 1), name: (i + 1) + '.flac', artist: 'Artist', album: 'Album',
    cover: '', duration: 180000, count: 0, editable: false
  }));
  let reads = 0;
  let edit = 0;
  async function read(page) {
    reads++;
    return parseLibraryState({
      connected: false, busy: false, user: '', status: '', notice: '', qr: '', avatar: '',
      playlists: [], tracks: rows.slice((page - 1) * 50, page * 50), trackCount: total,
      playlistId: 'fixture', playlistName: '', search: [], keywords: '', searchPage: 1,
      searchMore: false, searchTotal: 0, now: { name: '', artist: '', cover: '' },
      menu: { id: '', liked: false, canFavorite: false, playlists: [] },
      operation: { id: String(edit), status: 'completed', kind: 'song_update', error: '' }
    });
  }
  await pages.update(await read(1), 1, read);
  const rebuild = [], cached = [];
  for (let i = -1; i < 20; i++) {
    for (const samples of [rebuild, cached]) {
      if (samples === rebuild) rows[0] = { ...rows[0], name: 'edit-' + (++edit) };
      reads = 0;
      const start = performance.now();
      const result = await pages.update(await read(last), last, read);
      const ms = performance.now() - start;
      assert.equal(reads, samples === rebuild ? last : 1);
      assert.equal(result.state.tracks.length, total);
      assert.equal(result.state.tracks[0].name, 'edit-' + edit);
      assert.equal(result.state.tracks.at(-1).id, 'local:' + total);
      if (i >= 0) samples.push(ms);
    }
  }
  return { tracks: total, rebuildReads: last, rebuildMs: summarize(rebuild), cachedMs: summarize(cached) };
}

async function completionReads(versioned) {
  const pages = new PlaylistPages();
  let calls = 0;
  const read = async page => {
    calls++;
    return {
      playlistId: 'fixture', trackCount: 1200, operation: { id: '1', kind: 'tracks', status: 'pending' },
      tracks: Array.from({ length: 50 }, (_, i) => ({ id: String(50 * (page - 1) + i) })),
      trackSnapshot: versioned ? { session: 'fixture', revision: 1, unchangedPrefix: 0 } : undefined
    };
  };
  for (let page = 1; page <= 24; page++) {
    await pages.update({ ...await read(page), playlistLoading: true }, page, read);
  }
  calls = 0;
  const result = await pages.update({ ...await read(24), playlistLoading: false }, 24, read);
  assert.equal(result.state.tracks.length, 1200);
  assert.equal(result.state.tracks.at(-1).id, '1199');
  assert.equal(calls, versioned ? 1 : 24);
  return calls;
}

const report = {
  version: 1, utc: new Date().toISOString(), revision: run('git', 'rev-parse', 'HEAD'),
  dirty: Boolean(run('git', 'status', '--porcelain', '--untracked-files=no')),
  node: process.version, os: os.release(), cpu: os.cpus()[0].model, arch: os.arch()
};
const native = JSON.parse(run(path.join(build, 'Release', 'library-interface.exe'), '--benchmark'));
assert.deepEqual(native.map(row => row.tracks), [10000, 50000, 100000]);
for (const row of native) {
  for (const key of [...(row.tracks === 10000 ? ['rescan500Ms'] : []), 'localLookupMs', 'saveMs', 'loadMs', 'lastPageMs', 'withoutFolderCountsMs', 'acceptLastPlayMs', 'trackPageMs', 'compareUnchangedMs']) {
    assert.ok(row[key].length >= 5 && row[key].every(ms => Number.isFinite(ms) && ms >= 0));
    row[key] = summarize(row[key]);
  }
}
report.native = native;
report.playlistCompletion = { tracks: 1200, legacyReads: await completionReads(false), versionedReads: await completionReads(true) };
report.frontend = [];
for (const row of native) report.frontend.push(await refreshBenchmark(row.tracks));
const service = path.join(root, 'tests', 'online-latency.cjs');
report.startup = JSON.parse(run(process.execPath, service, '--startup', path.join(dir, 'startup.json')));
report.online = JSON.parse(run(process.execPath, service, path.join(dir, 'online.json')));
writeFileSync(path.join(dir, 'baseline.json'), JSON.stringify(report, null, 2) + '\n');
console.table(native.map((row, i) => ({
  tracks: row.tracks, saveMs: row.saveMs.median, loadMs: row.loadMs.median,
  pageMs: row.lastPageMs.median, acceptMs: row.acceptLastPlayMs.median,
  cachedMs: report.frontend[i].cachedMs.median, rebuildMs: report.frontend[i].rebuildMs.median
})));
