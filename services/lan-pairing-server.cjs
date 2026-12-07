'use strict';

const crypto = require('node:crypto');
const http = require('node:http');
const os = require('node:os');
const readline = require('node:readline');
const QRCode = require('qrcode');

const {
  SUPPORTED_PLATFORMS,
  isPrivateLanIpv4,
  listLanIpv4Addresses,
  sanitizeComputerName,
  createPairingKeyPair,
  buildPairingUri,
  openEnvelope,
  buildNeteaseCookieString,
  buildKugouSession,
  validateQqCredential,
} = require('./lan-pairing-crypto.cjs');

const DEFAULT_TTL_MS = 120_000;
const VERIFY_TIMEOUT_MS = 20_000;
const PLATFORM_TIMEOUT_MS = 18_000;
const MAX_BODY_BYTES = 64 * 1024;

function normalizeRemoteIpv4(remoteAddress) {
  if (typeof remoteAddress !== 'string') return '';
  if (remoteAddress.startsWith('::ffff:')) return remoteAddress.slice(7);
  if (remoteAddress === '::1') return '127.0.0.1';
  return remoteAddress;
}

function defaultVerifiers() {
  return {
    async netease(accountPayload) {
      const cookie = buildNeteaseCookieString(accountPayload.cookies);
      const { liveNetease } = require('./netease.cjs');
      const adapter = liveNetease();
      const result = await adapter.run({ op: 'init', timeout: PLATFORM_TIMEOUT_MS, session: { platform: 'netease', cookie } });
      if (!result?.connected || !result.profile?.id) {
        throw new Error('网易云登录态验证未通过');
      }
      return {
        profile: { id: String(result.profile.id), name: String(result.profile.name || '网易云用户') },
        session: result.session,
      };
    },
    async kugou(accountPayload) {
      const session = buildKugouSession(accountPayload.token, accountPayload.userId);
      const { Adapter, liveCaller } = require('./bridge.cjs');
      const adapter = new Adapter(liveCaller());
      const result = await adapter.run({ op: 'init', session });
      if (!result?.connected || !result.profile?.id) {
        throw new Error('酷狗登录态验证未通过');
      }
      return {
        profile: { id: String(result.profile.id), name: String(result.profile.name || '酷狗用户') },
        session: result.session,
      };
    },
    async qq(accountPayload, { profileDir, signal }) {
      const credential = validateQqCredential(accountPayload.credential);
      const { QQAdapter } = require('./qq.cjs');
      const adapter = new QQAdapter();
      const cancel = () => adapter.stop('配对校验已结束');
      signal.addEventListener('abort', cancel, { once: true });
      try {
        const result = await adapter.run({
          op: 'init',
          profileDir: profileDir || '',
          session: { platform: 'qq', credential },
          signal,
        });
        if (!result?.connected || !result.profile?.id) {
          throw new Error('QQ 音乐登录态验证未通过');
        }
        return {
          profile: {
            id: String(result.profile.id),
            name: String(result.profile.name || 'QQ 音乐用户'),
            avatar: String(result.profile.avatar || ''),
          },
          session: result.session,
        };
      } finally {
        signal.removeEventListener('abort', cancel);
        cancel();
      }
    },
  };
}

class LanPairingService {
  constructor(options = {}) {
    this.verifiers = options.verifiers || defaultVerifiers();
    this.qrGenerator = options.qrGenerator || ((text) => QRCode.toDataURL(text, { errorCorrectionLevel: 'M', margin: 2, width: 240 }));
    this.hostFinder = options.hostFinder || listLanIpv4Addresses;
    this.hostNameProvider = options.hostNameProvider || (() => sanitizeComputerName(os.hostname()));
    this.now = options.now || (() => Date.now());
    this.session = null;
  }

  async stop() {
    const active = this.session;
    this.session = null;
    if (!active) return { status: 'idle' };
    if (active.timer) clearTimeout(active.timer);
    active.verification.abort();
    active.keyPair = null;
    active.verifiedSessions = null;
    await active.closeServer();
    return { status: 'stopped' };
  }

  async start(request = {}) {
    await this.stop();
    const mode = request.mode === 'single' ? 'single' : 'multi';
    const rawPlatforms = Array.isArray(request.platforms) ? request.platforms : [];
    const platforms = [...new Set(rawPlatforms.filter((p) => SUPPORTED_PLATFORMS.includes(p)))];
    if (platforms.length === 0) throw new Error('没有可配对的平台');
    if (mode === 'single' && platforms.length !== 1) throw new Error('单平台配对只能选择一个平台');

    const allowLoopback = request.allowLoopback === true;
    const ttlMs = Number.isInteger(request.ttlMs) && request.ttlMs >= 1000 && request.ttlMs <= 300_000
      ? request.ttlMs
      : DEFAULT_TTL_MS;
    const hosts = this.hostFinder();
    const validHosts = hosts.filter((ip) => isPrivateLanIpv4(ip) || (allowLoopback && ip === '127.0.0.1'));
    if (validHosts.length === 0) {
      throw new Error('未检测到局域网连接，请确认电脑已接入 Wi-Fi 或有线局域网');
    }

    const sessionId = crypto.randomBytes(16).toString('hex');
    const code = String(crypto.randomInt(0, 10000)).padStart(4, '0');
    const keyPair = createPairingKeyPair();
    const computerName = this.hostNameProvider();
    const profileDir = typeof request.profileDir === 'string' ? request.profileDir : '';

    const state = {
      status: 'waiting',
      mode,
      platforms,
      sessionId,
      code,
      computerName,
      profileDir,
      allowLoopback,
      keyPair,
      consumed: false,
      expiresAt: this.now() + ttlMs,
      results: [],
      error: '',
      verifiedSessions: null,
      timer: null,
      verification: new AbortController(),
    };

    const server = http.createServer((req, res) => {
      void this.handleHttp(state, req, res);
    });
    const sockets = new Set();
    server.on('connection', socket => {
      sockets.add(socket);
      socket.once('close', () => sockets.delete(socket));
    });
    let closed;
    state.closeServer = (keepSocket) => {
      if (!closed && server.listening) closed = new Promise(resolve => server.close(resolve));
      for (const socket of sockets) if (socket !== keepSocket) socket.destroy();
      return closed;
    };

    let port, uri, qr;
    try {
      await new Promise((resolve, reject) => {
        const onError = (err) => reject(err);
        server.once('error', onError);
        server.listen(0, '0.0.0.0', () => {
          server.removeListener('error', onError);
          resolve();
        });
      });
      port = server.address().port;
      uri = buildPairingUri({
        hosts: validHosts, port, sessionId, pcPubB64Url: keyPair.publicB64Url,
        code, computerName, mode, platforms, allowLoopback,
      });
      qr = await this.qrGenerator(uri);
    } catch (error) {
      state.keyPair = null;
      await state.closeServer();
      throw error;
    }

    state.timer = setTimeout(() => {
      if (this.session === state && state.status === 'waiting') {
        state.status = 'expired';
        state.error = '配对二维码已过期，请重新生成';
        state.keyPair = null;
        void state.closeServer?.();
      }
    }, Math.max(0, state.expiresAt - this.now()));
    state.timer.unref?.();

    this.session = state;
    return {
      status: 'waiting',
      mode,
      platforms,
      qr,
      code,
      computerName,
      expiresAt: state.expiresAt,
      ...(allowLoopback || request.includeEndpoint ? { port, uri } : {}),
    };
  }

  poll() {
    const active = this.session;
    if (!active) return { status: 'idle' };
    if (active.status === 'waiting' && this.now() >= active.expiresAt) {
      active.status = 'expired';
      active.error = '配对二维码已过期，请重新生成';
      active.keyPair = null;
      void active.closeServer?.();
    }
    if (active.status === 'completed') {
      const payload = {
        status: 'completed',
        mode: active.mode,
        platforms: active.platforms,
        results: active.results,
        verifiedSessions: active.verifiedSessions || {},
      };
      // Consume verified sessions once to avoid retaining credentials in memory.
      active.verifiedSessions = null;
      return payload;
    }
    return {
      status: active.status,
      mode: active.mode,
      platforms: active.platforms,
      code: active.code,
      computerName: active.computerName,
      expiresAt: active.expiresAt,
      results: active.results,
      error: active.error,
    };
  }

  async handleHttp(state, req, res) {
    const replyJson = (statusCode, body) => {
      if (res.writableEnded || res.destroyed) return;
      res.writeHead(statusCode, {
        'Content-Type': 'application/json; charset=utf-8',
        'Cache-Control': 'no-store',
        Connection: 'close',
      });
      res.end(JSON.stringify(body));
    };

    try {
      const remoteIp = normalizeRemoteIpv4(req.socket?.remoteAddress || '');
      const allowedRemote = isPrivateLanIpv4(remoteIp) || (state.allowLoopback && remoteIp === '127.0.0.1');
      if (!allowedRemote) {
        return replyJson(403, { ok: false, error: '仅允许同一局域网设备配对' });
      }
      if (req.method !== 'POST' || (req.url || '').split('?')[0] !== '/v1/pair') {
        return replyJson(404, { ok: false, error: '无效的配对请求路径' });
      }
      if (this.session !== state || state.status !== 'waiting' || state.consumed || this.now() >= state.expiresAt) {
        return replyJson(410, { ok: false, error: '配对请求已过期或已被使用' });
      }

      const chunks = [];
      let size = 0;
      for await (const chunk of req) {
        size += chunk.length;
        if (size > MAX_BODY_BYTES) {
          return replyJson(413, { ok: false, error: '配对请求数据过大' });
        }
        chunks.push(chunk);
      }

      let envelope;
      try {
        envelope = JSON.parse(Buffer.concat(chunks).toString('utf8'));
      } catch {
        return replyJson(400, { ok: false, error: '配对请求格式无效' });
      }

      if (this.session !== state || state.consumed || state.status !== 'waiting' || this.now() >= state.expiresAt) {
        return replyJson(410, { ok: false, error: '配对请求已被使用' });
      }

      let plaintext;
      try {
        plaintext = openEnvelope(envelope, {
          sessionId: state.sessionId,
          code: state.code,
          pcKeyPair: state.keyPair,
        });
      } catch (err) {
        return replyJson(400, { ok: false, error: err?.message || '安全解密未通过' });
      }

      // Single-use: consume immediately and stop listening once authenticated plaintext arrives.
      state.consumed = true;
      state.status = 'verifying';
      if (state.timer) clearTimeout(state.timer);
      state.keyPair = null;
      void state.closeServer(req.socket);

      const allowedSet = new Set(state.platforms);
      const verifiedSessions = {};
      const seenAccounts = new Set();
      const verification = [];
      const signal = state.verification.signal;
      const timer = setTimeout(() => state.verification.abort(), VERIFY_TIMEOUT_MS);
      const timedOut = new Promise(resolve => signal.addEventListener('abort', resolve, { once: true }));
      for (const item of plaintext.accounts) {
        if (!item || typeof item !== 'object' || Array.isArray(item)) continue;
        const platform = item.platform;
        if (!allowedSet.has(platform) || seenAccounts.has(platform)) continue;
        seenAccounts.add(platform);
        verification.push(Promise.race([
          Promise.resolve().then(() => this.verifiers[platform](item, { profileDir: state.profileDir, signal })),
          timedOut.then(() => { throw new Error('账号验证超时，请重新扫码'); }),
        ]).then(verified => {
          if (!verified?.session) throw new Error('账号验证未返回会话');
          verifiedSessions[platform] = verified.session;
          return { platform, ok: true, user: String(verified.profile?.name || '') };
        }).catch(err => ({ platform, ok: false, error: err?.message || '账号验证未通过' })));
      }
      const results = await Promise.all(verification).finally(() => clearTimeout(timer));
      if (this.session !== state) return;

      const anySuccess = Object.keys(verifiedSessions).length > 0;
      const error = anySuccess ? '' : results[0]?.error || '未成功验证任何账号，已保留电脑端原有登录';
      if (!res.destroyed) {
        await new Promise(resolve => {
          const settled = () => {
            res.off('finish', settled);
            res.off('close', settled);
            resolve();
          };
          res.once('finish', settled);
          res.once('close', settled);
          replyJson(anySuccess ? 200 : 422, { ok: anySuccess, results, ...(error ? { error } : {}) });
        });
      }
      if (this.session !== state) return;
      state.results = results;
      if (anySuccess) {
        state.verifiedSessions = verifiedSessions;
        state.status = 'completed';
      } else {
        state.verifiedSessions = null;
        state.status = 'failed';
        state.error = error;
      }
    } catch {
      return replyJson(500, { ok: false, error: '处理配对请求时出现异常' });
    }
  }
}

async function main() {
  const service = new LanPairingService();
  const send = process.stdout.write.bind(process.stdout);
  const lines = readline.createInterface({ input: process.stdin, crlfDelay: Infinity });
  try {
    for await (const line of lines) {
      if (line.length > 128 * 1024) {
        send(JSON.stringify({ ok: false, error: '配对请求过大' }) + '\n');
        continue;
      }
      try {
        const req = JSON.parse(line);
        let data;
        if (req.op === 'start') data = await service.start(req);
        else if (req.op === 'poll') data = service.poll();
        else if (req.op === 'stop') data = await service.stop();
        else throw new Error('不支持的配对操作');
        send(JSON.stringify({ ok: true, data }) + '\n');
      } catch (err) {
        send(JSON.stringify({ ok: false, error: err?.message || '配对服务处理失败' }) + '\n');
      }
    }
  } finally {
    await service.stop();
  }
}

module.exports = { LanPairingService, normalizeRemoteIpv4 };
if (require.main === module) {
  main().catch(() => {
    process.exitCode = 1;
  });
}
