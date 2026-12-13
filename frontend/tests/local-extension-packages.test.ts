import assert from 'node:assert/strict';
import { test } from 'node:test';
import { createDemoTransport } from '../src/demo/context.ts';
import { createExtensionsClient, type PackagePreview } from '../src/native/extensions.ts';
import { prepareLocalExtension } from '../src/views/localExtensionImport.ts';

const entry = {
  id: 'org.example.fixture', name: 'Fixture', version: '1.0.0',
  source: 'verified', publisher: 'Fixture publisher', permissions: ['fixture.read'],
} as const;
const ticket = 'a'.repeat(32);
const installed = [{ package: entry, previous: '2.0.0' }];
const preview: PackagePreview = {
  package: { ...entry, permissions: [...entry.permissions] }, ticket,
  current: '2.0.0', downgrade: true, addedPermissions: ['fixture.read'],
};

function fakeClient() {
  const queries: { version: number; command: string; params: object }[] = [];
  let reply: unknown;
  let failure: { code: number; message: string } | undefined;
  const extensions = createExtensionsClient({
    cefQuery({ request, onSuccess, onFailure }) {
      queries.push(JSON.parse(request));
      if (failure) onFailure(failure.code, failure.message);
      else onSuccess(JSON.stringify({ version: 1, result: reply }));
      return queries.length;
    },
    cefQueryCancel() {},
  });
  return { client: extensions.packages, extensions, queries, reply: (value: unknown) => { reply = value; },
    fail: (code: number, message: string) => { failure = { code, message }; } };
}

test('external music registration requires a well-formed approval and preserves the enable and retry envelopes', async () => {
  const { extensions, queries, reply } = fakeClient();
  const music = {
    ...entry, point: 'MusicSourceProvider', enabled: false, canDisable: true, state: 'disabled',
    approval: 'b'.repeat(64), apiHosts: ['api.example.test'], audioHosts: [],
    capabilities: ['search', 'listCollections', 'listTracks', 'resolveAudio'],
  };
  reply({ revision: 7, extensions: [music] });
  assert.deepEqual((await extensions.list()).extensions, [music]);
  await extensions.setEnabled(entry.id, true, music.approval);
  assert.deepEqual(queries.at(-1)?.params, { id: entry.id, enabled: true, approval: music.approval });
  await extensions.retry(entry.id);
  assert.deepEqual(queries.at(-1), { version: 1, command: 'extensions.retry', params: { id: entry.id } });
  for (const invalid of [{ approval: 'bad' }, { apiHosts: ['*.example.test'] }, { capabilities: ['search'] }]) {
    reply({ revision: 7, extensions: [{ ...music, ...invalid }] });
    await assert.rejects(extensions.list(), { code: 502 });
  }
  const authenticated = { ...music, capabilities: [...music.capabilities, 'auth'], authHost: 'api.example.test' };
  reply({ revision: 8, extensions: [authenticated] });
  assert.deepEqual((await extensions.list()).extensions, [authenticated]);
  reply({ revision: 8, extensions: [{ ...authenticated, authHost: 'other.example.test' }] });
  await assert.rejects(extensions.list(), { code: 502 });
  reply(null);
  assert.equal(await extensions.configureMusicSource(entry.id, music.approval), null);
  assert.deepEqual(queries.at(-1), { version: 1, command: 'extensions.musicSource.configure', params: { id: entry.id, approval: music.approval } });
  reply({ secret: 'invalid response' });
  await assert.rejects(extensions.configureMusicSource(entry.id, music.approval), { code: 502 });
});

test('local extension commands preserve parameters and validate every reply', async () => {
  const { client, queries, reply } = fakeClient();
  for (const [name, params, call] of [
    ['list', {}, () => client.list()],
    ['install', { ticket }, () => client.install(ticket)],
    ['cancel', { ticket }, () => client.cancel(ticket)],
    ['rollback', { id: entry.id }, () => client.rollback(entry.id)],
    ['remove', { id: entry.id, keepData: false }, () => client.remove(entry.id, false)],
  ] as const) {
    reply(installed);
    assert.deepEqual(await call(), installed);
    assert.deepEqual(queries.at(-1), { version: 1, command: `extensions.packages.${name}`, params });
    reply([{ package: entry, previous: false }]);
    await assert.rejects(call, { code: 502 });
  }
  reply(null);
  assert.equal(await client.prepare(), null);
  reply(preview);
  assert.deepEqual(await client.prepare(), preview);
  assert.deepEqual(queries.at(-1), { version: 1, command: 'extensions.packages.prepare', params: {} });
});

test('local extension replies reject inconsistent publisher and permission data', async () => {
  const { client, reply, fail } = fakeClient();
  for (const badPackage of [
    { ...entry, publisher: undefined },
    { ...entry, source: 'unverified' },
    { ...entry, source: 'official' },
    { ...entry, permissions: ['fixture.read', null] },
  ]) {
    reply([{ package: badPackage, previous: null }]);
    await assert.rejects(client.list(), { code: 502 });
  }
  reply([...installed, ...installed]);
  await assert.rejects(client.list(), { code: 502 });
  for (const badPreview of [
    { ...preview, ticket: '../escape' }, { ...preview, current: null },
    { ...preview, addedPermissions: ['other.read'] },
  ]) {
    reply(badPreview);
    await assert.rejects(client.prepare(), { code: 502 });
  }
  reply([{ package: { ...entry, source: 'unverified', publisher: undefined }, previous: null }]);
  assert.equal((await client.list())[0].package.source, 'unverified');
  fail(500, '扩展包文件校验失败');
  await assert.rejects(client.prepare(), { code: 500, message: '扩展包文件校验失败' });
});

test('the view reviews a live ticket, ignores picker cancellation, and cleans late tickets', async () => {
  let selected: PackagePreview | null = null;
  const reviewed: PackagePreview[] = [];
  const canceled: string[] = [];
  const client = {
    prepare: async () => selected,
    cancel: async (ticket: string) => { canceled.push(ticket); return []; },
  };
  const controller = new AbortController();
  const review = (result: PackagePreview) => reviewed.push(result);
  await prepareLocalExtension(client, controller.signal, review);
  assert.deepEqual(reviewed, []);
  selected = preview;
  await prepareLocalExtension(client, controller.signal, review);
  assert.deepEqual(reviewed, [preview]);
  const pending = prepareLocalExtension(client, controller.signal, review);
  controller.abort();
  await pending;
  assert.deepEqual(reviewed, [preview]);
  assert.deepEqual(canceled, [ticket]);
});

test('demo package listing is available and the picker resolves without a native selection', async () => {
  const client = createExtensionsClient(createDemoTransport()).packages;
  assert.deepEqual(await client.list(), []);
  assert.equal(await client.prepare(), null);
});
test('static pages negotiate known features without granting unknown actions', async () => {
  const { client, reply } = fakeClient();
  const rows = [{ title: 'Morning', detail: 'Acoustic' }];
  const page = { version: 1, required: ['list'], optional: ['filter', 'future'], rows };
  const item = { package: { ...entry, permissions: ['ui.page'] }, previous: null };
  reply([{ ...item, page }]);
  assert.deepEqual((await client.list())[0].page, { filter: true, rows });
  reply([{ ...item, page: { ...page, optional: ['future'] } }]);
  assert.deepEqual((await client.list())[0].page, { filter: false, rows });
  reply([{ ...installed[0], page }]);
  assert.deepEqual(await client.list(), installed);
  for (const invalid of [
    { version: 2 }, { required: ['list', 'future'] }, { required: [] }, { optional: ['list'] },
    { action: 'play' }, { rows: Array(25).fill(rows[0]) }, { rows: [{ ...rows[0], command: 'play' }] },
    { rows: [{ ...rows[0], title: 'a'.repeat(65) }] }, { rows: [{ ...rows[0], detail: 'x\ny' }] },
  ]) {
    reply([{ ...item, page: { ...page, ...invalid } }]);
    assert.deepEqual(await client.list(), [item]);
  }
});
