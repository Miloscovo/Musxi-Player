'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');

const {
  isPrivateLanIpv4,
  createPairingKeyPair,
  buildPairingUri,
  parsePairingUri,
  sealPayload,
  openEnvelope,
  buildNeteaseCookieString,
  buildKugouSession,
  validateQqCredential,
} = require('./lan-pairing-crypto.cjs');
const { LanPairingService } = require('./lan-pairing-server.cjs');
const { MultiPlatform } = require('./multi-platform.cjs');

test('isPrivateLanIpv4 accepts RFC1918 addresses and rejects loopback/public/malformed', () => {
  assert.equal(isPrivateLanIpv4('192.168.1.25'), true);
  assert.equal(isPrivateLanIpv4('10.0.0.8'), true);
  assert.equal(isPrivateLanIpv4('172.16.0.1'), true);
  assert.equal(isPrivateLanIpv4('172.31.255.254'), true);
  assert.equal(isPrivateLanIpv4('172.32.0.1'), false);
  assert.equal(isPrivateLanIpv4('127.0.0.1'), false);
  assert.equal(isPrivateLanIpv4('8.8.8.8'), false);
  assert.equal(isPrivateLanIpv4('192.168.1.999'), false);
  assert.equal(isPrivateLanIpv4('not-an-ip'), false);
});

test('X25519 + HKDF-SHA256 + AES-256-GCM round-trip and tamper/code rejection', () => {
  const pcKeyPair = createPairingKeyPair();
  const phoneKeyPair = createPairingKeyPair();
  const sessionId = '0123456789abcdef0123456789abcdef';
  const code = '4829';

  const uri = buildPairingUri({
    hosts: ['192.168.1.10', '10.0.0.5'],
    port: 51234,
    sessionId,
    pcPubB64Url: pcKeyPair.publicB64Url,
    code,
    computerName: 'Workstation',
    mode: 'multi',
    platforms: ['netease', 'kugou'],
  });
  const parsed = parsePairingUri(uri);
  assert.deepEqual(parsed.hosts, ['192.168.1.10', '10.0.0.5']);
  assert.equal(parsed.port, 51234);
  assert.equal(parsed.code, code);
  assert.equal(parsed.mode, 'multi');
  assert.deepEqual(parsed.platforms, ['netease', 'kugou']);

  const envelope = sealPayload(
    {
      v: 1,
      sessionId,
      code,
      sentAtMs: 1733550000000,
      accounts: [{ platform: 'netease', cookies: { MUSIC_U: 'token_val' } }],
    },
    { sessionId, code, pcPubB64Url: pcKeyPair.publicB64Url, phoneKeyPair }
  );

  const opened = openEnvelope(envelope, { sessionId, code, pcKeyPair });
  assert.equal(opened.accounts[0].cookies.MUSIC_U, 'token_val');

  assert.throws(() => openEnvelope(envelope, { sessionId, code: '0000', pcKeyPair }), /安全解密未通过/);
  const ciphertext = Buffer.from(envelope.ciphertext, 'base64url');
  ciphertext[0] ^= 1;
  const tampered = { ...envelope, ciphertext: ciphertext.toString('base64url') };
  assert.throws(() => openEnvelope(tampered, { sessionId, code, pcKeyPair }), /安全解密未通过/);
});

test('credential format builders normalize valid payloads and reject invalid ones', () => {
  assert.equal(buildNeteaseCookieString({ MUSIC_U: 'abc123', __csrf: 'csrf456' }), 'MUSIC_U=abc123; __csrf=csrf456');
  assert.throws(() => buildNeteaseCookieString({ MUSIC_U: 'bad;cookie' }));

  const kugou = buildKugouSession('tok', '123456');
  assert.equal(kugou.platform, 'lite');
  assert.match(kugou.cookie.KUGOU_API_MID, /^[0-9a-f]{32}$/);
  assert.equal(kugou.cookie.token, 'tok');
  assert.equal(kugou.cookie.userid, '123456');

  const qq = validateQqCredential({ musicid: 987654, musickey: 'W_X_key', encryptUin: 'owvAoKCP7w**' });
  assert.equal(qq.musicid, 987654);
  assert.equal(qq.loginType, 1);
  assert.throws(() => validateQqCredential({ musicid: 987654, musickey: 'W_X_key' }));
});

test('LanPairingService enforces single-use consumption, isolated verification, and TTL expiry', async () => {
  const verifiedCalls = [];
  const service = new LanPairingService({
    hostFinder: () => ['127.0.0.1'],
    hostNameProvider: () => 'TestPC',
    qrGenerator: async (text) => `data:image/png;base64,${Buffer.from(text).toString('base64')}`,
    verifiers: {
      async netease(payload) {
        verifiedCalls.push(payload.platform);
        return {
          profile: { id: '42', name: '网易测试号' },
          session: { platform: 'netease', cookie: buildNeteaseCookieString(payload.cookies), profile: { id: '42', name: '网易测试号' } },
        };
      },
      async kugou() {
        verifiedCalls.push('kugou');
        throw new Error('酷狗登录态验证未通过');
      },
      async qq() {
        throw new Error('unexpected');
      },
    },
  });

  try {
    const started = await service.start({
      mode: 'multi',
      platforms: ['netease', 'kugou'],
      ttlMs: 30_000,
      allowLoopback: true,
    });
    assert.equal(started.status, 'waiting');
    assert.match(started.code, /^[0-9]{4}$/);
    const parsed = parsePairingUri(started.uri, { allowLoopback: true });
    const phoneKeyPair = createPairingKeyPair();
    const envelope = sealPayload(
      {
        v: 1,
        sessionId: parsed.sessionId,
        code: parsed.code,
        sentAtMs: Date.now(),
        accounts: [
          { platform: 'netease', cookies: { MUSIC_U: 'valid_u' } },
          { platform: 'kugou', token: 'bad_tok', userId: '10001' },
        ],
      },
      { sessionId: parsed.sessionId, code: parsed.code, pcPubB64Url: parsed.pcPubB64Url, phoneKeyPair }
    );

    const resp = await fetch(`http://127.0.0.1:${started.port}/v1/pair`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(envelope),
    });
    assert.equal(resp.status, 200);
    const json = await resp.json();
    assert.equal(json.ok, true);
    assert.deepEqual(json.results, [
      { platform: 'netease', ok: true, user: '网易测试号' },
      { platform: 'kugou', ok: false, error: '酷狗登录态验证未通过' },
    ]);
    assert.deepEqual(verifiedCalls, ['netease', 'kugou']);

    // Single-use: server is already closed after consumption.
    await assert.rejects(() =>
      fetch(`http://127.0.0.1:${started.port}/v1/pair`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(envelope),
      })
    );

    const polled = service.poll();
    assert.equal(polled.status, 'completed');
    assert.ok(polled.verifiedSessions.netease);
    assert.equal(polled.verifiedSessions.kugou, undefined);
    // Second poll no longer holds verifiedSessions in memory.
    assert.deepEqual(service.poll().verifiedSessions, {});
  } finally {
    await service.stop();
  }
});

test('LanPairingService expires after TTL and closes listener', async () => {
  let fakeNow = 1_000_000;
  const service = new LanPairingService({
    hostFinder: () => ['127.0.0.1'],
    qrGenerator: async () => 'data:image/png;base64,AAAA',
    now: () => fakeNow,
  });
  try {
    const started = await service.start({
      mode: 'single',
      platforms: ['netease'],
      ttlMs: 1000,
      allowLoopback: true,
    });
    fakeNow += 1500;
    const polled = service.poll();
    assert.equal(polled.status, 'expired');
    await assert.rejects(() =>
      fetch(`http://127.0.0.1:${started.port}/v1/pair`, { method: 'POST', body: '{}' })
    );
  } finally {
    await service.stop();
  }
});

test('LanPairingService closes the listener when QR generation fails', async () => {
  let port;
  const service = new LanPairingService({
    hostFinder: () => ['127.0.0.1'],
    qrGenerator: async (uri) => {
      port = parsePairingUri(uri, { allowLoopback: true }).port;
      throw new Error('QR generation failed');
    },
  });
  await assert.rejects(service.start({ mode: 'single', platforms: ['qq'], allowLoopback: true }), /QR generation failed/);
  assert.equal(service.poll().status, 'idle');
  assert.ok(port);
  await assert.rejects(fetch(`http://127.0.0.1:${port}/v1/pair`, { method: 'POST', body: '{}' }));
});

test('MultiPlatform import_sessions adopts verified accounts while keeping unrelated accounts intact', async () => {
  function fakeAdapter(platform, existingConnected) {
    const state = {
      connected: existingConnected,
      profile: existingConnected ? { id: `${platform}_old`, name: `${platform}_old_user` } : null,
      session: existingConnected ? { platform: platform === 'kugou' ? 'lite' : platform, cookie: platform === 'netease' ? 'MUSIC_U=old' : { token: 'old', userid: '1' } } : null,
    };
    return {
      async run(req) {
        if (req.op === 'init') {
          return { connected: state.connected, profile: state.profile, session: state.session };
        }
        if (req.op === 'adopt_session') {
          state.connected = true;
          state.profile = req.session.profile;
          state.session = req.session;
          return { connected: true, profile: state.profile, session: state.session };
        }
        if (req.op === 'sync') {
          return {
            playlists: [
              { id: `${platform}:fav`, name: '我喜欢', cover: '', count: 0, editable: true, favorite: true },
            ],
            session: state.session,
          };
        }
        if (req.op === 'tracks') {
          return { playlist: { id: req.id, name: '我喜欢', editable: true, favorite: true }, tracks: [] };
        }
        return {};
      },
    };
  }

  const mp = new MultiPlatform({
    kugou: fakeAdapter('kugou', true),
    netease: fakeAdapter('netease', false),
    qq: fakeAdapter('qq', false),
  });
  await mp.run({
    op: 'init',
    session: {
      platform: 'multi',
      accounts: {
        kugou: { platform: 'lite', cookie: { token: 'old', userid: '1' }, profile: { id: 'kugou_old', name: 'kugou_old_user' } },
      },
    },
  });

  const imported = await mp.run({
    op: 'import_sessions',
    sessions: {
      netease: { platform: 'netease', cookie: 'MUSIC_U=new_u', profile: { id: '99', name: '新网易云' } },
      qq: { platform: 'qq' },
    },
  });

  assert.deepEqual(imported.importedPlatforms, ['netease']);
  assert.deepEqual(imported.results.map(({ platform, ok }) => [platform, ok]), [['netease', true], ['qq', false]]);
  const kugouAcc = imported.accounts.find((a) => a.platform === 'kugou');
  const neteaseAcc = imported.accounts.find((a) => a.platform === 'netease');
  assert.equal(kugouAcc.connected, true);
  assert.equal(kugouAcc.user, 'kugou_old_user');
  assert.equal(neteaseAcc.connected, true);
  assert.equal(neteaseAcc.user, '新网易云');
  assert.equal(imported.session.accounts.kugou.cookie.token, 'old');
  assert.equal(imported.session.accounts.netease.cookie, 'MUSIC_U=new_u');

  const synced = await mp.run({ op: 'sync', platforms: ['netease'], light: true });
  assert.deepEqual(synced.playlists.map(row => row.id), ['netease:fav']);

  const restarted = new MultiPlatform({
    kugou: fakeAdapter('kugou', true),
    netease: fakeAdapter('netease', false),
    qq: fakeAdapter('qq', false),
  });
  const afterRestart = await restarted.run({
    op: 'import_sessions',
    savedSession: imported.session,
    sessions: { netease: { platform: 'netease', cookie: 'MUSIC_U=newer_u', profile: { id: '100', name: '新账号' } } },
  });
  assert.equal(afterRestart.session.accounts.kugou.cookie.token, 'old');
  assert.equal(afterRestart.session.accounts.netease.cookie, 'MUSIC_U=newer_u');
});
