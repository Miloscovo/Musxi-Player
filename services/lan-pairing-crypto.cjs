'use strict';

const crypto = require('node:crypto');
const os = require('node:os');

const SUPPORTED_PLATFORMS = Object.freeze(['netease', 'kugou', 'qq']);
const X25519_SPKI_PREFIX = Buffer.from('302a300506032b656e032100', 'hex');
const HKDF_INFO_PREFIX = Buffer.from('Musxi.LanPair.v1.Key', 'utf8');
const MAX_URI_LENGTH = 1024;
const MAX_IPS = 4;

function isPrivateLanIpv4(ip) {
  if (typeof ip !== 'string') return false;
  const parts = ip.split('.');
  if (parts.length !== 4) return false;
  const nums = [];
  for (const part of parts) {
    if (!/^(?:0|[1-9][0-9]{0,2})$/.test(part)) return false;
    const n = Number(part);
    if (!Number.isInteger(n) || n < 0 || n > 255) return false;
    nums.push(n);
  }
  const [a, b] = nums;
  if (a === 10) return true;
  if (a === 172 && b >= 16 && b <= 31) return true;
  if (a === 192 && b === 168) return true;
  return false;
}

function isVirtualInterfaceName(name) {
  return /(vethernet|hyper-v|wsl|vmware|virtualbox|vbox|docker|loopback|tailscale|zerotier|tap|tun|vpn|hamachi|bluetooth)/i.test(
    String(name || '')
  );
}

function listLanIpv4Addresses() {
  const ifaces = os.networkInterfaces();
  const preferred = [];
  const secondary = [];
  const seen = new Set();
  for (const [name, entries] of Object.entries(ifaces)) {
    if (!Array.isArray(entries)) continue;
    const virtual = isVirtualInterfaceName(name);
    for (const entry of entries) {
      if (!entry || entry.internal) continue;
      if (entry.family !== 'IPv4' && entry.family !== 4) continue;
      if (!isPrivateLanIpv4(entry.address) || seen.has(entry.address)) continue;
      seen.add(entry.address);
      if (virtual) secondary.push(entry.address);
      else preferred.push(entry.address);
    }
  }
  return [...preferred, ...secondary].slice(0, MAX_IPS);
}

function sanitizeComputerName(name) {
  const cleaned = String(name || '')
    .replace(/[\u0000-\u001f\u007f-\u009f]/g, '')
    .trim();
  return (cleaned || 'Musxi PC').slice(0, 48);
}

function normalizeBase64Url(buf) {
  return Buffer.from(buf).toString('base64url');
}

function decodeBase64Url(str, expectedLength) {
  if (typeof str !== 'string' || !/^[A-Za-z0-9_-]+$/.test(str)) {
    throw new Error('无效的密钥或密文编码');
  }
  const buf = Buffer.from(str, 'base64url');
  if (expectedLength !== undefined && buf.length !== expectedLength) {
    throw new Error('密钥或校验参数长度无效');
  }
  return buf;
}

function extractRawX25519PublicKey(publicKey) {
  const spki = publicKey.export({ format: 'der', type: 'spki' });
  if (
    spki.length !== X25519_SPKI_PREFIX.length + 32 ||
    !spki.subarray(0, X25519_SPKI_PREFIX.length).equals(X25519_SPKI_PREFIX)
  ) {
    throw new Error('无法导出本机配对公钥');
  }
  return Buffer.from(spki.subarray(X25519_SPKI_PREFIX.length));
}

function importRawX25519PublicKey(raw32) {
  const buf = Buffer.isBuffer(raw32) ? raw32 : decodeBase64Url(raw32, 32);
  if (buf.length !== 32) {
    throw new Error('对方公钥长度无效');
  }
  return crypto.createPublicKey({
    key: Buffer.concat([X25519_SPKI_PREFIX, buf]),
    format: 'der',
    type: 'spki',
  });
}

function createPairingKeyPair() {
  const { publicKey, privateKey } = crypto.generateKeyPairSync('x25519');
  const publicRaw = extractRawX25519PublicKey(publicKey);
  return {
    privateKey,
    publicKey,
    publicRaw,
    publicB64Url: normalizeBase64Url(publicRaw),
  };
}

function isAllZero(buf) {
  let acc = 0;
  for (let i = 0; i < buf.length; i++) acc |= buf[i];
  return acc === 0;
}

function deriveAesKey(sharedSecret, sessionId, code, pcPubRaw, phonePubRaw) {
  if (!Buffer.isBuffer(sharedSecret) || sharedSecret.length !== 32 || isAllZero(sharedSecret)) {
    throw new Error('安全密钥协商未通过');
  }
  if (!/^[0-9a-f]{32}$/.test(String(sessionId || ''))) {
    throw new Error('配对会话标识无效');
  }
  if (!/^[0-9]{4}$/.test(String(code || ''))) {
    throw new Error('配对核对码无效');
  }
  if (!Buffer.isBuffer(pcPubRaw) || pcPubRaw.length !== 32 || !Buffer.isBuffer(phonePubRaw) || phonePubRaw.length !== 32) {
    throw new Error('公钥长度无效');
  }
  const salt = Buffer.from(`Musxi.LanPair.v1|${sessionId}|${code}`, 'utf8');
  const info = Buffer.concat([HKDF_INFO_PREFIX, pcPubRaw, phonePubRaw, Buffer.from([0x01])]);
  return Buffer.from(crypto.hkdfSync('sha256', sharedSecret, salt, info, 32));
}

function buildPairingAad(sessionId, code, pcPubB64Url, phonePubB64Url) {
  return Buffer.from(`musxi-pair-v1|${sessionId}|${code}|${pcPubB64Url}|${phonePubB64Url}`, 'utf8');
}

function normalizePlatforms(platforms, mode) {
  if (!Array.isArray(platforms) || platforms.length === 0) {
    throw new Error('未指定可配对平台');
  }
  const seen = new Set();
  const out = [];
  for (const p of platforms) {
    if (!SUPPORTED_PLATFORMS.includes(p)) throw new Error('包含不支持的平台');
    if (!seen.has(p)) {
      seen.add(p);
      out.push(p);
    }
  }
  if (mode === 'single' && out.length !== 1) {
    throw new Error('单平台配对只能选择一个平台');
  }
  return out;
}

function buildPairingUri({
  hosts,
  port,
  sessionId,
  pcPubB64Url,
  code,
  computerName,
  mode,
  platforms,
  allowLoopback = false,
}) {
  if (!Array.isArray(hosts) || hosts.length === 0 || hosts.length > MAX_IPS) {
    throw new Error('未检测到可用局域网地址');
  }
  for (const ip of hosts) {
    const valid = isPrivateLanIpv4(ip) || (allowLoopback && ip === '127.0.0.1');
    if (!valid) throw new Error('局域网地址不在允许范围内');
  }
  if (!Number.isInteger(port) || port < 1024 || port > 65535) {
    throw new Error('配对端口无效');
  }
  if (!/^[0-9a-f]{32}$/.test(String(sessionId || ''))) {
    throw new Error('配对会话标识无效');
  }
  decodeBase64Url(pcPubB64Url, 32);
  if (!/^[0-9]{4}$/.test(String(code || ''))) {
    throw new Error('核对码无效');
  }
  if (mode !== 'single' && mode !== 'multi') {
    throw new Error('配对模式无效');
  }
  const list = normalizePlatforms(platforms, mode);
  const name = sanitizeComputerName(computerName);
  const params = new URLSearchParams();
  params.set('h', hosts.join(','));
  params.set('p', String(port));
  params.set('s', sessionId);
  params.set('k', pcPubB64Url);
  params.set('c', code);
  params.set('n', name);
  params.set('m', mode);
  params.set('pl', list.join(','));
  const uri = `musxi://pair/v1?${params.toString()}`;
  if (uri.length > MAX_URI_LENGTH) {
    throw new Error('配对二维码数据过长');
  }
  return uri;
}

function parsePairingUri(raw, { allowLoopback = false } = {}) {
  if (typeof raw !== 'string' || !raw || raw.length > MAX_URI_LENGTH) {
    throw new Error('二维码内容无效');
  }
  let parsed;
  try {
    parsed = new URL(raw);
  } catch {
    throw new Error('无法识别配对二维码');
  }
  if (parsed.protocol !== 'musxi:' || parsed.hostname !== 'pair' || parsed.pathname !== '/v1') {
    throw new Error('不是有效的 Musxi PC 配对二维码');
  }
  const q = parsed.searchParams;
  const hostsRaw = q.get('h') || '';
  const hosts = hostsRaw.split(',').filter(Boolean);
  if (hosts.length === 0 || hosts.length > MAX_IPS) {
    throw new Error('二维码缺少局域网地址');
  }
  for (const ip of hosts) {
    if (!isPrivateLanIpv4(ip) && !(allowLoopback && ip === '127.0.0.1')) {
      throw new Error('二维码包含非局域网地址');
    }
  }
  const port = Number(q.get('p'));
  if (!Number.isInteger(port) || port < 1024 || port > 65535) {
    throw new Error('二维码端口无效');
  }
  const sessionId = q.get('s') || '';
  if (!/^[0-9a-f]{32}$/.test(sessionId)) {
    throw new Error('二维码会话标识无效');
  }
  const pcPubB64Url = q.get('k') || '';
  decodeBase64Url(pcPubB64Url, 32);
  const code = q.get('c') || '';
  if (!/^[0-9]{4}$/.test(code)) {
    throw new Error('二维码核对码无效');
  }
  const mode = q.get('m') || '';
  if (mode !== 'single' && mode !== 'multi') {
    throw new Error('二维码配对模式无效');
  }
  const platforms = normalizePlatforms((q.get('pl') || '').split(',').filter(Boolean), mode);
  const computerName = sanitizeComputerName(q.get('n') || 'Musxi PC');
  return { hosts, port, sessionId, pcPubB64Url, code, computerName, mode, platforms };
}

function sealPayload(payloadObj, { sessionId, code, pcPubB64Url, phoneKeyPair }) {
  const kp = phoneKeyPair || createPairingKeyPair();
  const pcPubRaw = decodeBase64Url(pcPubB64Url, 32);
  const pcKeyObj = importRawX25519PublicKey(pcPubRaw);
  const shared = crypto.diffieHellman({ privateKey: kp.privateKey, publicKey: pcKeyObj });
  let aesKey;
  let plainBuf;
  try {
    aesKey = deriveAesKey(shared, sessionId, code, pcPubRaw, kp.publicRaw);
    const iv = crypto.randomBytes(12);
    const aad = buildPairingAad(sessionId, code, pcPubB64Url, kp.publicB64Url);
    plainBuf = Buffer.from(JSON.stringify(payloadObj), 'utf8');
    const cipher = crypto.createCipheriv('aes-256-gcm', aesKey, iv);
    cipher.setAAD(aad);
    const encrypted = Buffer.concat([cipher.update(plainBuf), cipher.final()]);
    const tag = cipher.getAuthTag();
    return {
      v: 1,
      sessionId,
      phonePubKey: kp.publicB64Url,
      iv: normalizeBase64Url(iv),
      ciphertext: normalizeBase64Url(Buffer.concat([encrypted, tag])),
    };
  } finally {
    shared.fill(0);
    if (aesKey) aesKey.fill(0);
    if (plainBuf) plainBuf.fill(0);
  }
}

function openEnvelope(envelope, { sessionId, code, pcKeyPair }) {
  if (!envelope || typeof envelope !== 'object' || Array.isArray(envelope)) {
    throw new Error('配对请求格式无效');
  }
  if (envelope.v !== 1 || envelope.sessionId !== sessionId) {
    throw new Error('配对会话已失效或标识不匹配');
  }
  const phonePubRaw = decodeBase64Url(envelope.phonePubKey, 32);
  const iv = decodeBase64Url(envelope.iv, 12);
  const sealed = decodeBase64Url(envelope.ciphertext);
  if (sealed.length < 17) {
    throw new Error('配对密文长度无效');
  }
  const phoneKeyObj = importRawX25519PublicKey(phonePubRaw);
  const shared = crypto.diffieHellman({ privateKey: pcKeyPair.privateKey, publicKey: phoneKeyObj });
  let aesKey;
  let plainBuf;
  try {
    aesKey = deriveAesKey(shared, sessionId, code, pcKeyPair.publicRaw, phonePubRaw);
    const aad = buildPairingAad(sessionId, code, pcKeyPair.publicB64Url, envelope.phonePubKey);
    const ct = sealed.subarray(0, sealed.length - 16);
    const tag = sealed.subarray(sealed.length - 16);
    const decipher = crypto.createDecipheriv('aes-256-gcm', aesKey, iv);
    decipher.setAAD(aad);
    decipher.setAuthTag(tag);
    plainBuf = Buffer.concat([decipher.update(ct), decipher.final()]);
    const parsed = JSON.parse(plainBuf.toString('utf8'));
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      throw new Error('配对内容格式无效');
    }
    if (parsed.v !== 1 || parsed.sessionId !== sessionId || parsed.code !== code) {
      throw new Error('核对码校验未通过');
    }
    if (!Array.isArray(parsed.accounts) || parsed.accounts.length === 0 || parsed.accounts.length > 3) {
      throw new Error('未包含可同步的账号信息');
    }
    return parsed;
  } catch (err) {
    if (err && typeof err.message === 'string' && /配对|核对码|账号|会话|格式|密钥/.test(err.message)) {
      throw err;
    }
    throw new Error('安全解密未通过，请重新扫码并核对验证码');
  } finally {
    shared.fill(0);
    if (aesKey) aesKey.fill(0);
    if (plainBuf) plainBuf.fill(0);
  }
}

function safeCookieScalar(value, maxLen) {
  return (
    typeof value === 'string' &&
    value.length > 0 &&
    value.length <= maxLen &&
    /^[!-~]+$/.test(value) &&
    !/[;,"\\=]/.test(value)
  );
}

function buildNeteaseCookieString(cookies) {
  if (!cookies || typeof cookies !== 'object' || Array.isArray(cookies)) {
    throw new Error('网易云凭证格式无效');
  }
  const musicU = cookies.MUSIC_U;
  if (!safeCookieScalar(musicU, 8192)) {
    throw new Error('网易云登录凭证缺失或格式无效');
  }
  const parts = [`MUSIC_U=${musicU}`];
  if (cookies.__csrf !== undefined && cookies.__csrf !== '') {
    if (!safeCookieScalar(cookies.__csrf, 256)) {
      throw new Error('网易云校验字段格式无效');
    }
    parts.push(`__csrf=${cookies.__csrf}`);
  }
  return parts.join('; ');
}

function buildKugouSession(token, userId, deviceCookies = null) {
  if (
    typeof token !== 'string' ||
    !token ||
    token.length > 4096 ||
    /[\u0000-\u001f\u007f]/.test(token)
  ) {
    throw new Error('酷狗登录令牌无效');
  }
  const uidText = typeof userId === 'number' ? String(userId) : userId;
  if (typeof uidText !== 'string' || !/^[1-9][0-9]{0,31}$/.test(uidText)) {
    throw new Error('酷狗账号标识无效');
  }
  const guid =
    deviceCookies && typeof deviceCookies.KUGOU_API_GUID === 'string' && deviceCookies.KUGOU_API_GUID
      ? deviceCookies.KUGOU_API_GUID
      : crypto.randomUUID();
  const mid =
    deviceCookies && typeof deviceCookies.KUGOU_API_MID === 'string' && /^[0-9a-f]{32}$/i.test(deviceCookies.KUGOU_API_MID)
      ? deviceCookies.KUGOU_API_MID.toLowerCase()
      : crypto.randomBytes(16).toString('hex');
  const dev =
    deviceCookies && typeof deviceCookies.KUGOU_API_DEV === 'string' && /^[0-9a-f]{16}$/i.test(deviceCookies.KUGOU_API_DEV)
      ? deviceCookies.KUGOU_API_DEV.toLowerCase()
      : crypto.randomBytes(8).toString('hex');
  return {
    platform: 'lite',
    cookie: {
      KUGOU_API_GUID: guid,
      KUGOU_API_MID: mid,
      KUGOU_API_DEV: dev,
      token,
      userid: uidText,
    },
    profile: null,
  };
}

const QQ_CREDENTIAL_FIELDS = new Set([
  'openid',
  'refresh_token',
  'access_token',
  'expired_at',
  'musicid',
  'musickey',
  'unionid',
  'str_musicid',
  'refresh_key',
  'musickeyCreateTime',
  'keyExpiresIn',
  'first_login',
  'bindAccountType',
  'needRefreshKeyIn',
  'encryptUin',
  'loginType',
]);

function validateQqCredential(credential) {
  if (!credential || typeof credential !== 'object' || Array.isArray(credential)) {
    throw new Error('QQ 音乐凭证格式无效');
  }
  const out = {};
  for (const [key, val] of Object.entries(credential)) {
    if (!QQ_CREDENTIAL_FIELDS.has(key)) continue;
    if (typeof val !== 'string' && (typeof val !== 'number' || !Number.isFinite(val))) {
      throw new Error('QQ 音乐凭证字段类型无效');
    }
    const str = String(val);
    if (str.length > 4096 || /[\u0000-\u001f\u007f]/.test(str)) {
      throw new Error('QQ 音乐凭证字段长度或字符无效');
    }
    out[key] = val;
  }
  const musicid = Number(out.musicid);
  if (!Number.isInteger(musicid) || musicid <= 0) {
    throw new Error('QQ 音乐账号标识无效');
  }
  out.musicid = musicid;
  if (typeof out.musickey !== 'string' || !out.musickey) {
    throw new Error('QQ 音乐缺少登录密钥');
  }
  if (typeof out.encryptUin !== 'string' || !out.encryptUin) {
    throw new Error('QQ 音乐缺少加密标识');
  }
  if (out.loginType === undefined) {
    out.loginType = out.musickey.startsWith('W_X') ? 1 : 2;
  }
  return out;
}

module.exports = {
  SUPPORTED_PLATFORMS,
  isPrivateLanIpv4,
  listLanIpv4Addresses,
  sanitizeComputerName,
  createPairingKeyPair,
  importRawX25519PublicKey,
  extractRawX25519PublicKey,
  deriveAesKey,
  buildPairingAad,
  buildPairingUri,
  parsePairingUri,
  sealPayload,
  openEnvelope,
  buildNeteaseCookieString,
  buildKugouSession,
  validateQqCredential,
};
