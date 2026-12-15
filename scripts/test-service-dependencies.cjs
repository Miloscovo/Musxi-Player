'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const {createRequire} = require('node:module');
const root = path.resolve(process.argv[2] || path.join(__dirname, '../services'));
const lock = require('../services/package-lock.json').packages;
const licenses = require('../licenses/cloud-node/manifest.json');
const installed = [];

// Check the actual tree, including nested copies left over after a skipped install.
function collect(dir) {
  for (const name of fs.readdirSync(dir)) {
    if (name.startsWith('.')) continue;
    const folder = path.join(dir, name);
    if (name.startsWith('@')) {
      collect(folder);
      continue;
    }
    const key = path.relative(root, folder).split(path.sep).join('/');
    const pkg = JSON.parse(fs.readFileSync(path.join(folder, 'package.json'), 'utf8'));
    assert.ok(lock[key], 'Unexpected package ' + key + '. Check for stale files in node_modules.');
    assert.equal(pkg.name, key.split('node_modules/').pop(), key);
    assert.equal(pkg.version, lock[key].version, key);
    installed.push(key);
    const nested = path.join(folder, 'node_modules');
    if (fs.existsSync(nested)) collect(nested);
  }
}

assert.deepEqual(require('../services/package.json').dependencies, lock[''].dependencies);
collect(path.join(root, 'node_modules'));
assert.deepEqual(installed.sort(), Object.keys(lock).filter(Boolean).sort());
const identity = (name, version, license, source) => JSON.stringify([name, version, license, source]);
assert.deepEqual(licenses.map(item => {
  const dir = path.join(__dirname, '../licenses/cloud-node', item.licenseDirectory);
  assert.ok(fs.readdirSync(dir).length, 'Missing license for ' + item.name);
  return identity(item.name, item.version, item.license, item.source);
}).sort(), installed.map(key => {
  const pkg = lock[key];
  return identity(key.split('node_modules/').pop(), pkg.version, pkg.license, pkg.resolved);
}).sort());

// The NetEase transport reads a token at import time. Keep this process isolated.
const temp = fs.mkdtempSync(path.join(os.tmpdir(), 'musxi-modules-'));
let count = 0;
try {
  process.env.TEMP = process.env.TMP = process.env.TMPDIR = temp;
  fs.writeFileSync(path.join(temp, 'anonymous_token'), '');
  for (const vendor of [
    'KuGouMusicApi-a5a98013cce79fe0ae2ad65fc84b68176ebcfc1e',
    'NeteaseCloudMusicApi-2aab9957dfd5231e5b192aecdb177f93ace4c92e',
  ]) {
    const dir = path.join(root, 'vendor', vendor);
    const load = createRequire(path.join(dir, 'package.json'));
    assert.equal(load.resolve('url'), 'url');
    load('./util/request.js');
    const files = fs.readdirSync(path.join(dir, 'module')).filter(name => name.endsWith('.js'));
    assert.ok(files.length, 'Missing modules for ' + vendor);
    for (const file of files) load('./module/' + file);
    count += files.length;
  }
} finally {
  fs.unlinkSync(path.join(temp, 'anonymous_token'));
  fs.rmdirSync(temp);
}
console.log('Verified %d package instances and loaded %d vendor modules.', installed.length, count);
