'use strict';
// Run with the staged Node binary. Never pass account data or print IPC replies.
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const {spawnSync} = require('node:child_process');
const root = path.dirname(path.dirname(process.execPath));
const services = path.join(root, 'services');
const names = ['kugou', 'netease', 'qq'];

async function sample(mode, first, profileDir) {
  const {createManager} = require(path.join(services, 'bridge.cjs'));
  const manager = createManager(mode === 'eager');
  const {platforms} = require(path.join(services, 'music-providers.cjs'));
  const {adapters} = manager;
  if (platforms.join() !== names.join()) throw Error('Provider list changed');
  const ready = performance.now();
  try {
    const result = await manager.call(first, {op: 'init', profileDir, tracks: []});
    const initialized = performance.now();
    if (result.connected !== false || result.profile !== null ||
        result.session?.platform !== (first === 'kugou' ? 'lite' : first) ||
        Object.keys(adapters).length !== (mode === 'eager' ? platforms.length : 1))
      throw Error('Unexpected initialization');
    for (const platform of platforms) manager.adapterFor(platform);
    const loaded = performance.now();
    const reply = await manager.run({op: 'logout', platform: first, profileDir});
    if (reply.platform !== first || reply.connected || reply.accounts.length !== platforms.length ||
        reply.session.accounts[first] !== undefined) throw Error('Unexpected logout');
    process.stdout.write(JSON.stringify([ready, initialized, loaded].map(ms => Math.round(ms * 10) / 10)));
  } finally {
    await manager.close();
  }
}

function bytes(dir) {
  return fs.readdirSync(dir, {withFileTypes: true}).reduce((sum, entry) => {
    const file = path.join(dir, entry.name);
    return sum + (entry.isDirectory() ? bytes(file) : fs.statSync(file).size);
  }, 0);
}

function benchmark(rounds) {
  if (!Number.isInteger(rounds) || rounds < 1) throw Error('Expected a positive round count');
  const vendor = path.join(services, 'vendor');
  const sizes = {node: fs.statSync(process.execPath).size, modules: bytes(path.join(services, 'node_modules')),
    python: bytes(path.join(root, 'runtime', 'python'))};
  for (const dir of fs.readdirSync(vendor)) sizes[dir] = bytes(path.join(vendor, dir));
  const samples = [];
  for (let round = 0; round < rounds; round++) {
    for (const first of names) {
      for (const mode of round % 2 ? ['lazy', 'eager'] : ['eager', 'lazy']) {
        const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'musxi-provider-'));
        try {
          const child = spawnSync(process.execPath, [__filename, '--sample', mode, first, dir], {
            windowsHide: true, timeout: 30000, encoding: 'utf8', cwd: dir,
            env: {...process.env, LOCALAPPDATA: dir, TEMP: dir, TMP: dir, MUSXI_PROFILE_DIR: dir}
          });
          if (child.status !== 0) throw Error('Failed sample: ' + first + '/' + mode);
          samples.push([round + 1, first, mode, ...JSON.parse(child.stdout)]);
        } finally {
          fs.rmSync(dir, {recursive: true, force: true, maxRetries: 3});
        }
      }
    }
  }
  console.log(JSON.stringify({node: process.version, arch: process.arch, sizes,
    columns: ['round', 'first', 'mode', 'readyMs', 'initMs', 'allConstructedMs'], samples}));
}

if (process.argv[2] === '--sample') {
  sample(...process.argv.slice(3)).catch(() => { process.exitCode = 1; });
} else benchmark(Number(process.argv[2] ?? 6));
