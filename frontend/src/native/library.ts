import { NativeError } from './types.ts';
import { request, type CefTransport } from './transport.ts';
import { isValidLineWords, MAX_WORDS_PER_LINE } from '../composables/wordLyrics.ts';
export type BuiltinMusicPlatform = 'kugou' | 'netease' | 'qq';
export type ExternalMusicPlatform = `ext:${string}:${string}`;
export type MusicPlatform = BuiltinMusicPlatform | ExternalMusicPlatform;
export const platformNames: Record<BuiltinMusicPlatform, string> = { kugou: '酷狗概念版', netease: '网易云音乐', qq: 'QQ 音乐' };
const externalPlatformPattern = /^ext:((?!musxi\.)[a-z][a-z0-9-]{0,31}(?:\.[a-z][a-z0-9-]{0,31})+):[0-9a-f]{32}$/;
export function isExternalMusicPlatform(value: unknown): value is ExternalMusicPlatform {
  const match = typeof value === 'string' && externalPlatformPattern.exec(value);
  return !!match && match[0] === value && match[1].length <= 95;
}
function externalTrackPlatform(id: string): ExternalMusicPlatform | undefined {
  const separator = id.lastIndexOf(':');
  const platform = id.slice(0, separator), opaque = id.slice(separator + 1);
  if (isExternalMusicPlatform(platform) && opaque.length >= 2 && opaque.length <= 768
    && opaque.length % 2 === 0 && !/[^0-9a-f]/.test(opaque)) return platform;
}
export function isBuiltinMusicPlatform(value: unknown): value is BuiltinMusicPlatform {
  return typeof value === 'string' && Object.hasOwn(platformNames, value);
}
function isMusicPlatform(value: unknown): value is MusicPlatform {
  return isBuiltinMusicPlatform(value) || isExternalMusicPlatform(value);
}
export function musicPlatformName(platform: MusicPlatform, label?: string) {
  return isExternalMusicPlatform(platform) ? label || '外置音源' : platformNames[platform];
}
export interface Track { readonly entryId?: string; platform?: MusicPlatform | ''; platformLabel?: string; platforms?: MusicPlatform[]; favorite?: boolean; id: string; name: string; artist: string; album?: string; cover: string; duration: number; count: number; editable: boolean }
export type PlaybackOrder = 'sequential' | 'random' | 'repeat-one';
export const audioQualities = ['128', '320', 'flac', 'netease:hires', 'netease:jyeffect', 'kugou:high'] as const;
export type AudioQuality = typeof audioQualities[number];
export type CoverSize = 300 | 1200;
export type DefaultAudioQuality = '128' | '320' | 'flac' | 'best';
export type EqualizerGains = [number, number, number];
export interface PlaybackSettings { defaultQuality: DefaultAudioQuality; outputDevice: string; devices: { id: string; name: string }[]; replayGain?: boolean; exclusiveMode?: boolean; equalizer?: EqualizerGains }
export interface AudioInfo {
  sampleRate: number;
  channels: number;
  outputDeviceId: string;
  outputDeviceName: string;
  exclusiveMode: boolean;
  replayGain: boolean;
  equalizerActive: boolean;
  equalizer: EqualizerGains;
  underruns: number;
}
export type SleepTimerMode = 'off' | 'minutes' | 'end_of_track';
export interface SleepTimerState {
  mode: SleepTimerMode;
  remainingMs: number;
  targetEpochMs: number;
}
function isValidEqualizer(value: unknown): value is EqualizerGains {
  return Array.isArray(value) && value.length === 3 && value.every(n => typeof n === 'number' && Number.isInteger(n) && n >= -12 && n <= 12);
}
export function parseAudioInfo(value: unknown): AudioInfo {
  const v = object(value);
  if (typeof v.sampleRate !== 'number' || !Number.isInteger(v.sampleRate) || v.sampleRate < 0
    || typeof v.channels !== 'number' || !Number.isInteger(v.channels) || v.channels < 0
    || typeof v.outputDeviceId !== 'string' || typeof v.outputDeviceName !== 'string'
    || typeof v.exclusiveMode !== 'boolean' || typeof v.replayGain !== 'boolean'
    || typeof v.equalizerActive !== 'boolean' || !isValidEqualizer(v.equalizer)
    || typeof v.underruns !== 'number' || !Number.isInteger(v.underruns) || v.underruns < 0)
    throw new NativeError(502, 'Invalid audio info');
  return value as AudioInfo;
}
export function parseSleepTimer(value: unknown): SleepTimerState {
  const v = object(value);
  if (!['off', 'minutes', 'end_of_track'].includes(v.mode as string)
    || typeof v.remainingMs !== 'number' || !Number.isFinite(v.remainingMs) || v.remainingMs < 0
    || typeof v.targetEpochMs !== 'number' || !Number.isFinite(v.targetEpochMs) || v.targetEpochMs < 0)
    throw new NativeError(502, 'Invalid sleep timer state');
  return value as SleepTimerState;
}
export function parsePlaybackSettings(value: unknown): PlaybackSettings {
  const v = object(value);
  if (!['128', '320', 'flac', 'best'].includes(v.defaultQuality as string) || typeof v.outputDevice !== 'string' || v.outputDevice.length > 1024
    || !Array.isArray(v.devices) || v.devices.length > 256
    || (v.replayGain !== undefined && typeof v.replayGain !== 'boolean')
    || (v.exclusiveMode !== undefined && typeof v.exclusiveMode !== 'boolean')
    || (v.equalizer !== undefined && !isValidEqualizer(v.equalizer))) throw new NativeError(502, 'Invalid playback settings');
  const ids = new Set<string>();
  for (const device of v.devices) {
    const row = object(device);
    if (typeof row.id !== 'string' || !row.id || row.id.length > 1024 || typeof row.name !== 'string' || !row.name || ids.has(row.id))
      throw new NativeError(502, 'Invalid output device');
    ids.add(row.id);
  }
  return value as PlaybackSettings;
}
export type LanPairingStatus = 'idle' | 'starting' | 'waiting' | 'verifying' | 'importing' | 'completed' | 'failed' | 'expired';
export interface LanPairingResult {
  platform: BuiltinMusicPlatform;
  ok: boolean;
  user?: string;
  error?: string;
}
export interface LanPairingState {
  status: LanPairingStatus;
  mode?: 'multi' | 'single' | '';
  platforms?: BuiltinMusicPlatform[];
  qr?: string;
  code?: string;
  computerName?: string;
  expiresAt?: number;
  results?: LanPairingResult[];
  error?: string;
}
export interface TrackSnapshot {
  session: string;
  revision: number;
  /** Consecutive revisions share this many leading rows. */
  unchangedPrefix: number;
}
export interface TrackPage {
  playlistId: string;
  trackSnapshot: TrackSnapshot;
  page: number;
  tracks: Track[];
}
export const trackPageSize = 50;
export function trackPageLength(count: number, page: number, pageSize = trackPageSize) {
  return Math.max(0, Math.min(pageSize, count - (page - 1) * pageSize));
}
export interface QueueSnapshot { version: string; count: number; currentIndex: number }
export interface LibraryState {
  readonly pageSize?: number;
  readonly queueSelection?: { readonly id: string; readonly index: number } | null;
  queueSnapshot?: QueueSnapshot;
  trackSnapshot?: TrackSnapshot;
  playlistsRefreshing?: boolean;
  favoritesCountKnown?: boolean;
  playlistLoading?: boolean;
  playlistIncomplete?: boolean;
  favoritesCount?: number;
  recent?: Track[];
  accounts?: { platform: BuiltinMusicPlatform; name: string; connected: boolean; user: string; error: string; avatar?: string; verifying?: boolean; playlistsReady?: boolean; membership?: { name: string; expiresAt?: number } }[];
  loginPlatform?: BuiltinMusicPlatform;
  pairing?: LanPairingState;
  connected: boolean; busy: boolean; user: string; status: string; notice: string; qr: string; avatar: string;
  playlists: Track[]; localPlaylists?: Track[]; tracks: Track[]; trackCount: number; playlistId: string; playlistName: string;
  queue?: Track[]; queueCurrentId?: string; queueVersion?: string;
  playbackOrder?: PlaybackOrder;
  qualities?: { id: string; current: string; options: { id: AudioQuality; name: string }[] };
  search: Track[]; keywords: string; searchPage: number; searchMore: boolean; searchTotal: number;
  now: { name: string; artist: string; cover: string; sourceTrackId?: string; platform?: MusicPlatform | 'local' | ''; platformLabel?: string; platforms?: MusicPlatform[]; liked?: boolean; canFavorite?: boolean };
  menu: { id: string; liked: boolean; canFavorite: boolean; playlists: Track[]; providers?: { platform: BuiltinMusicPlatform; liked: boolean; canFavorite: boolean; playlists: Track[] }[] };
  operation: { id: string; status: 'idle' | 'pending' | 'completed' | 'failed' | 'cancelled'; kind: string; error: string };
}
export type DiscoveryKind = 'songs' | 'playlists';
export interface DiscoveryResult { status: 'pending' | 'completed' | 'failed'; rows: Track[] }
export interface LibraryCommands {
  'library.playDiscovery': { platform: BuiltinMusicPlatform; id: string };
  'library.search': { keywords: string; page: number; extensionId?: string };
  'library.sourceCollections': { extensionId: string };
  'library.open': { id: string };
  'library.play': { source: 'search' | 'library' | 'queue' | 'local' | 'recent'; id: string };
  'library.importLocal': Record<string, never>;
  'library.rescanLocal': { id: string };
  'library.removeLocalFolder': { id: string };
  'library.removeLocalTrack': { id: string; playlistId: string };
  'library.playPlaylist': { id: string };
  'library.setPlaybackOrder': { order: PlaybackOrder };
  'library.qualities': { id: string };
  'library.setQuality': { id: string; quality: AudioQuality };
  'library.setPlatform': { id: string; platform: MusicPlatform };
  'library.queueNext': { source: 'search' | 'library' | 'local' | 'recent' | 'discovery'; id: string };
  'library.queueRemove': { id: string };
  'library.queueClear': Record<string, never>;
  'library.recentRemove': { id: string };
  'library.recentClear': Record<string, never>;
  'library.skip': { delta: -1 | 1 };
  'library.menu': { id: string };
  'library.favorite': { id: string; enabled: boolean; platform?: MusicPlatform };
  'library.add': { id: string; playlistId: string; platform?: MusicPlatform };
  'library.login': { platform?: BuiltinMusicPlatform }; 'library.logout': { platform?: BuiltinMusicPlatform };
  'library.pairStart': { mode: 'multi' } | { mode: 'single'; platform: BuiltinMusicPlatform };
  'library.pairStop': Record<string, never>;
  'library.sync': Record<string, never>; 'library.cancel': Record<string, never>;
}
export type LyricsSource = 'search' | 'library' | 'queue' | 'local' | 'recent';
export interface LyricsWord { textStart: number; textEnd: number; startTimeMs: number; endTimeMs: number }
export interface LyricsLine { timeMs: number; text: string; translation?: string; words?: LyricsWord[] }
// unknown: not looked up yet (e.g. v0.4 cache); translationPending: the Core is fetching it.
export type LyricsTranslation = 'available' | 'none' | 'unknown';
export interface Lyrics {
  status: 'pending' | 'ready'; source: LyricsSource; id: string;
  platform: MusicPlatform | 'local' | ''; origin: 'lrc-file' | 'embedded' | 'online' | 'cache' | 'matched' | '';
  offsetMs?: number;
  kind: 'synced' | 'plain' | 'none'; lines: LyricsLine[];
  translation?: LyricsTranslation; translationPending?: boolean; translationRetryable?: boolean;
  translationLookup?: TranslationLookup;
}
// The latest translation check, separate from what is on screen: a song can keep
// a saved translation while its update is pending or has failed. Absent on older Cores.
export const translationLookupReasons = ['not_provided', 'network', 'timeout', 'platform_error', 'invalid_data',
  'unsupported_format', 'version_mismatch', 'not_bound', 'not_synced', 'no_lyrics', 'internal_error'] as const;
export type TranslationLookupReason = typeof translationLookupReasons[number];
export interface TranslationLookup {
  status: 'idle' | 'pending' | 'succeeded' | 'failed' | 'unsupported';
  reason?: TranslationLookupReason; canRefresh: boolean;
}
const object = (value: unknown): Record<string, unknown> => {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw new NativeError(502, 'Invalid library object');
  return value as Record<string, unknown>;
};
const fields = (value: Record<string, unknown>, names: string[], type: string) => {
  for (const name of names) if (typeof value[name] !== type || (type === 'number' && (!Number.isFinite(value[name]) || (value[name] as number) < 0))) throw new NativeError(502, `Invalid library field: ${name}`);
};
function validateRows(value: unknown): asserts value is Track[] {
  if (!Array.isArray(value)) throw new NativeError(502, 'Invalid library rows');
  for (const row of value) {
    const r = object(row); fields(r, ['id', 'name', 'artist', 'cover'], 'string');
    if (r.entryId !== undefined && (typeof r.entryId !== 'string' || !r.entryId))
      throw new NativeError(502, 'Invalid library field: entryId');
    if (r.album !== undefined) fields(r, ['album'], 'string');
    if (r.favorite !== undefined) fields(r, ['favorite'], 'boolean');
    const id = r.id as string;
    const external = externalTrackPlatform(id);
    if ((id.startsWith('ext:') || isExternalMusicPlatform(r.platform)) && (!external || r.platform !== external))
      throw new NativeError(502, 'Invalid external track identity');
    validateMusicPlatforms(r, external);
    fields(r, ['duration', 'count'], 'number'); fields(r, ['editable'], 'boolean');
  }
}
function validateMusicPlatforms(row: Record<string, unknown>, external?: ExternalMusicPlatform, local = false) {
  if (row.platform !== undefined && row.platform !== '' && !(local && row.platform === 'local') && !isMusicPlatform(row.platform))
    throw new NativeError(502, 'Invalid music platform');
  if (row.platformLabel !== undefined && (typeof row.platformLabel !== 'string' || row.platformLabel.length > 200))
    throw new NativeError(502, 'Invalid music platform label');
  const allowed = external ? (platform: unknown) => platform === external : isBuiltinMusicPlatform;
  if (row.platforms !== undefined && (!Array.isArray(row.platforms) || row.platforms.length > (external ? 1 : 3)
    || new Set(row.platforms).size !== row.platforms.length || !row.platforms.every(allowed)))
    throw new NativeError(502, 'Invalid music platforms');
}
function validateTrackSnapshot(value: unknown): asserts value is TrackSnapshot {
  const snapshot = object(value);
  if (typeof snapshot.session !== 'string' || !snapshot.session || snapshot.session.length > 128
    || !Number.isSafeInteger(snapshot.revision) || (snapshot.revision as number) < 0
    || !Number.isSafeInteger(snapshot.unchangedPrefix) || (snapshot.unchangedPrefix as number) < 0)
    throw new NativeError(502, 'Invalid track snapshot');
}
export function parseLibraryState(value: unknown): LibraryState {
  const v = object(value);
  fields(v, ['connected', 'busy', 'searchMore'], 'boolean');
  for (const field of ['playlistLoading', 'playlistIncomplete', 'playlistsRefreshing', 'favoritesCountKnown']) if (v[field] !== undefined) fields(v, [field], 'boolean');
  fields(v, ['user', 'status', 'notice', 'qr', 'avatar', 'playlistId', 'playlistName', 'keywords'], 'string');
  fields(v, ['trackCount', 'searchPage', 'searchTotal'], 'number');
  if (v.trackSnapshot !== undefined) {
    validateTrackSnapshot(v.trackSnapshot);
    if (!Number.isSafeInteger(v.trackCount) || v.trackSnapshot.unchangedPrefix > (v.trackCount as number))
      throw new NativeError(502, 'Invalid track count');
  }
  if (v.favoritesCount !== undefined) fields(v, ['favoritesCount'], 'number');
  for (const key of ['playlists', 'tracks', 'search']) validateRows(v[key]);
  if (v.localPlaylists !== undefined) validateRows(v.localPlaylists);
  if (v.queue !== undefined) validateRows(v.queue);
  if (v.pageSize !== undefined && (typeof v.pageSize !== 'number' || !Number.isSafeInteger(v.pageSize) || v.pageSize < 10 || v.pageSize > 500))
    throw new NativeError(502, 'Invalid page size');
  if (v.queueSnapshot !== undefined) {
    const { version, count, currentIndex } = object(v.queueSnapshot);
    if (typeof version !== 'string' || !version || typeof count !== 'number' || !Number.isSafeInteger(count) ||
      count <= (v.pageSize ?? trackPageSize) || typeof currentIndex !== 'number' || !Number.isSafeInteger(currentIndex) ||
      currentIndex < -1 || currentIndex >= count || !Array.isArray(v.queue) || v.queue.length)
      throw new NativeError(502, 'Invalid queue snapshot');
  }
  if (v.recent !== undefined) { validateRows(v.recent); if ((v.recent as unknown[]).length > 500) throw new NativeError(502, 'Invalid recent history'); }
  if (v.queueCurrentId !== undefined) fields(v, ['queueCurrentId'], 'string');
  if (v.queueVersion !== undefined) fields(v, ['queueVersion'], 'string');
  if (v.queueSelection !== undefined && v.queueSelection !== null) {
    const sel = object(v.queueSelection);
    if (typeof sel.id !== 'string' || !sel.id || typeof sel.index !== 'number' || !Number.isSafeInteger(sel.index) || sel.index < 0)
      throw new NativeError(502, 'Invalid queue selection');
  }
  if (v.playbackOrder !== undefined && !['sequential', 'random', 'repeat-one'].includes(v.playbackOrder as string)) throw new NativeError(502, 'Invalid playback order');
  if (v.qualities !== undefined) {
    const quality = object(v.qualities); fields(quality, ['id', 'current'], 'string');
    if (!Array.isArray(quality.options)) throw new NativeError(502, 'Invalid audio qualities');
    for (const entry of quality.options) {
      const option = object(entry); fields(option, ['id', 'name'], 'string');
      if (!audioQualities.some(id => id === option.id)) throw new NativeError(502, 'Invalid audio quality');
    }
  }
  if (v.accounts !== undefined) {
    if (!Array.isArray(v.accounts)) throw new NativeError(502, 'Invalid accounts');
    for (const value of v.accounts) { const account = object(value); for (const field of ['verifying', 'playlistsReady']) if (account[field] !== undefined) fields(account, [field], 'boolean'); }
    for (const value of v.accounts) { const account = object(value); fields(account, ['name', 'user', 'error'], 'string'); fields(account, ['connected'], 'boolean'); if (account.avatar !== undefined) fields(account, ['avatar'], 'string'); if (!['kugou', 'netease', 'qq'].includes(account.platform as string)) throw new NativeError(502, 'Invalid account platform'); }
    for (const value of v.accounts) { const account = object(value); if (account.membership !== undefined) { const membership = object(account.membership); fields(membership, ['name'], 'string'); if (membership.expiresAt !== undefined && (typeof membership.expiresAt !== 'number' || !Number.isFinite(membership.expiresAt) || membership.expiresAt <= 0 || membership.expiresAt > 253402300799999)) throw new NativeError(502, 'Invalid membership expiry'); } }
  }
  if (v.loginPlatform !== undefined && !['kugou', 'netease', 'qq'].includes(v.loginPlatform as string)) throw new NativeError(502, 'Invalid login platform');
  if (v.pairing !== undefined) {
    const pairing = object(v.pairing);
    if (!['idle', 'starting', 'waiting', 'verifying', 'importing', 'completed', 'failed', 'expired'].includes(pairing.status as string))
      throw new NativeError(502, 'Invalid pairing status');
    if (pairing.mode !== undefined && !['', 'multi', 'single'].includes(pairing.mode as string))
      throw new NativeError(502, 'Invalid pairing mode');
    if (pairing.platforms !== undefined && (!Array.isArray(pairing.platforms) || pairing.platforms.length > 3 || pairing.platforms.some(p => !['kugou', 'netease', 'qq'].includes(p as string))))
      throw new NativeError(502, 'Invalid pairing platforms');
    for (const key of ['qr', 'code', 'computerName', 'error']) if (pairing[key] !== undefined) fields(pairing, [key], 'string');
    if (pairing.expiresAt !== undefined && (typeof pairing.expiresAt !== 'number' || !Number.isFinite(pairing.expiresAt) || pairing.expiresAt < 0))
      throw new NativeError(502, 'Invalid pairing expiry');
    if (pairing.results !== undefined) {
      if (!Array.isArray(pairing.results) || pairing.results.length > 3) throw new NativeError(502, 'Invalid pairing results');
      for (const row of pairing.results) {
        const entry = object(row);
        if (!['kugou', 'netease', 'qq'].includes(entry.platform as string)) throw new NativeError(502, 'Invalid pairing result platform');
        fields(entry, ['ok'], 'boolean');
        if (entry.user !== undefined) fields(entry, ['user'], 'string');
        if (entry.error !== undefined) fields(entry, ['error'], 'string');
      }
    }
  }
  const now = object(v.now); fields(now, ['name', 'artist', 'cover'], 'string');
  if (now.sourceTrackId !== undefined) fields(now, ['sourceTrackId'], 'string');
  validateMusicPlatforms(now, isExternalMusicPlatform(now.platform) ? now.platform : undefined, true);
  if (now.liked !== undefined) fields(now, ['liked'], 'boolean');
  if (now.canFavorite !== undefined) fields(now, ['canFavorite'], 'boolean');
  const menu = object(v.menu); fields(menu, ['id'], 'string'); fields(menu, ['liked', 'canFavorite'], 'boolean'); validateRows(menu.playlists);
  if (menu.providers !== undefined) {
    if (!Array.isArray(menu.providers) || menu.providers.length > 3) throw new NativeError(502, 'Invalid song menu providers');
    const platforms = new Set();
    for (const entry of menu.providers) {
      const provider = object(entry);
      if (!['kugou', 'netease', 'qq'].includes(provider.platform as string) || platforms.has(provider.platform)) throw new NativeError(502, 'Invalid song menu platform');
      platforms.add(provider.platform); fields(provider, ['liked', 'canFavorite'], 'boolean'); validateRows(provider.playlists);
    }
  }
  const operation = object(v.operation); fields(operation, ['id', 'status', 'kind', 'error'], 'string');
  if (!['idle', 'pending', 'completed', 'failed', 'cancelled'].includes(operation.status as string)) throw new NativeError(502, 'Invalid operation status');
  return value as LibraryState;
}
export function parseLyrics(value: unknown): Lyrics {
  const v = object(value); fields(v, ['id'], 'string');
  if (!['pending', 'ready'].includes(v.status as string)) throw new NativeError(502, 'Invalid lyrics status');
  if (!['search', 'library', 'queue', 'local', 'recent'].includes(v.source as string)) throw new NativeError(502, 'Invalid lyrics source');
  if (v.platform !== '' && v.platform !== 'local' && !isMusicPlatform(v.platform)) throw new NativeError(502, 'Invalid lyrics platform');
  if (isExternalMusicPlatform(v.platform) && externalTrackPlatform(v.id as string) !== v.platform)
    throw new NativeError(502, 'Invalid external lyrics identity');
  if (!['', 'lrc-file', 'embedded', 'online', 'cache', 'matched'].includes(v.origin as string)) throw new NativeError(502, 'Invalid lyrics origin');
  if (v.offsetMs !== undefined && (!Number.isInteger(v.offsetMs) || Math.abs(v.offsetMs as number) > 600000)) throw new NativeError(502, 'Invalid lyrics offset');
  if (!['synced', 'plain', 'none'].includes(v.kind as string)) throw new NativeError(502, 'Invalid lyrics kind');
  if (!Array.isArray(v.lines) || v.lines.length > 5000) throw new NativeError(502, 'Invalid lyrics lines');
  let totalWords = 0;
  for (const entry of v.lines) {
    const line = object(entry); fields(line, ['timeMs'], 'number'); fields(line, ['text'], 'string');
    if (line.translation !== undefined) fields(line, ['translation'], 'string');
    if (line.words !== undefined) {
      if (!Array.isArray(line.words) || line.words.length > MAX_WORDS_PER_LINE) throw new NativeError(502, 'Invalid lyrics words');
      for (const wordEntry of line.words) {
        const w = object(wordEntry);
        fields(w, ['textStart', 'textEnd', 'startTimeMs', 'endTimeMs'], 'number');
      }
      totalWords += line.words.length;
      if (totalWords > 100000 || !isValidLineWords(line.text as string, line.words as LyricsWord[])) {
        throw new NativeError(502, 'Invalid lyrics word timing');
      }
    }
  }
  if (v.translation !== undefined && !['available', 'none', 'unknown'].includes(v.translation as string)) throw new NativeError(502, 'Invalid lyrics translation');
  if (v.translationPending !== undefined) fields(v, ['translationPending'], 'boolean');
  if (v.translationRetryable !== undefined) fields(v, ['translationRetryable'], 'boolean');
  if (v.translationLookup !== undefined) {
    const lookup = object(v.translationLookup); fields(lookup, ['canRefresh'], 'boolean');
    if (!['idle', 'pending', 'succeeded', 'failed', 'unsupported'].includes(lookup.status as string)) throw new NativeError(502, 'Invalid translation lookup');
    if (lookup.reason !== undefined) {
      fields(lookup, ['reason'], 'string');
      // A reason added by a newer Core still reads as a failure, not a protocol error.
      if (!translationLookupReasons.includes(lookup.reason as TranslationLookupReason)) lookup.reason = 'internal_error';
    }
  }
  return value as Lyrics;
}
export const safeImage = (value: string) => /^data:image\/(png|jpeg|webp);base64,[A-Za-z0-9+/=\r\n]+$/.test(value) ? value : '';
export function createLibraryClient(host: CefTransport) {
  let supportsPaging = true;
  async function getState(page = 1, signal?: AbortSignal, pagedQueue = false): Promise<LibraryState> {
    let response: unknown;
    const probe = pagedQueue && supportsPaging;
    try {
      response = await request(host, 'library.getState', probe ? { page, pagedQueue: true } : { page }, { signal });
    } catch (error) {
      if (!probe || !(error instanceof NativeError) || error.code !== 400 || signal?.aborted) throw error;
      supportsPaging = false;
      return getState(page, signal);
    }
    const state = parseLibraryState(response);
    if (state.trackSnapshot && state.tracks.length !== trackPageLength(state.trackCount, page, state.pageSize))
      throw new NativeError(502, 'Invalid track page length');
    return state;
  }
  async function dispatch<K extends keyof LibraryCommands>(command: K, params: LibraryCommands[K], signal?: AbortSignal) {
    const result = object(await request(host, command, params, { signal }));
    fields(result, ['id'], 'string'); return { id: result.id as string };
  }
  return Object.freeze({
    async getPlaybackSettings(signal?: AbortSignal) { return parsePlaybackSettings(await request(host, 'library.getPlaybackSettings', {}, { signal })); },
    async setPlaybackSettings(settings: Pick<PlaybackSettings, 'defaultQuality' | 'outputDevice'>, signal?: AbortSignal) {
      return parsePlaybackSettings(await request(host, 'library.setPlaybackSettings', settings, { signal }));
    },
    async setReplayGain(enabled: boolean) {
      return parsePlaybackSettings(await request(host, 'library.setReplayGain', { enabled }));
    },
    async setExclusiveMode(enabled: boolean) {
      return parsePlaybackSettings(await request(host, 'library.setExclusiveMode', { enabled }));
    },
    async setEqualizer(gains: EqualizerGains) {
      return parsePlaybackSettings(await request(host, 'library.setEqualizer', { gains }));
    },
    async getAudioInfo(signal?: AbortSignal): Promise<AudioInfo | null> {
      try {
        return parseAudioInfo(await request(host, 'library.getAudioInfo', {}, { signal }));
      } catch (error) {
        if (error instanceof NativeError && (error.code === 404 || error.code === 400)) return null;
        throw error;
      }
    },
    async getSleepTimer(signal?: AbortSignal): Promise<SleepTimerState | null> {
      try {
        return parseSleepTimer(await request(host, 'library.getSleepTimer', {}, { signal }));
      } catch (error) {
        if (error instanceof NativeError && (error.code === 404 || error.code === 400)) return null;
        throw error;
      }
    },
    async setSleepTimer(params: { mode: 'off' } | { mode: 'end_of_track' } | { mode: 'minutes'; minutes: number }, signal?: AbortSignal): Promise<SleepTimerState | null> {
      try {
        return parseSleepTimer(await request(host, 'library.setSleepTimer', params, { signal }));
      } catch (error) {
        if (error instanceof NativeError && (error.code === 404 || error.code === 400)) return null;
        throw error;
      }
    },
    async queueMove(fromIndex: number, toIndex: number, version: string, signal?: AbortSignal) {
      const result = object(await request(host, 'library.queueMove', { fromIndex, toIndex, version }, { signal }));
      fields(result, ['id', 'version'], 'string');
      if (typeof result.currentIndex !== 'number' || !Number.isInteger(result.currentIndex) || result.currentIndex < -1)
        throw new NativeError(502, 'Invalid queue move reply');
      return { id: result.id as string, version: result.version as string, currentIndex: result.currentIndex as number };
    },
    getState,
    async getQueuePage(snapshot: Pick<QueueSnapshot, 'version' | 'count'> & Pick<LibraryState, 'pageSize'>, page: number, signal?: AbortSignal) {
      const { version, count } = snapshot;
      const result = object(await request(host, 'library.getQueuePage', { page, version }, { signal }));
      validateRows(result.queue);
      if (result.page !== page || result.version !== version || result.queue.length !== trackPageLength(count, page, snapshot.pageSize))
        throw new NativeError(502, 'Invalid queue page');
      return result.queue;
    },
    async getTrackPage(state: LibraryState, page: number, signal?: AbortSignal): Promise<TrackPage | LibraryState | null> {
      if (!state.trackSnapshot) return getState(page, signal);
      const { session, revision } = state.trackSnapshot;
      const params = { page, playlistId: state.playlistId, session, revision };
      let response: unknown;
      try { response = await request(host, 'library.getTrackPage', params, { signal }); }
      catch (error) {
        if (error instanceof NativeError && error.code === 409) return null;
        throw error;
      }
      const v = object(response);
      validateTrackSnapshot(v.trackSnapshot);
      validateRows(v.tracks);
      const expected = trackPageLength(state.trackCount, page, state.pageSize);
      if (v.page !== page || v.playlistId !== state.playlistId || v.trackSnapshot.session !== session
        || v.trackSnapshot.revision !== revision || v.tracks.length !== expected)
        throw new NativeError(502, 'Invalid track page');
      return { page, playlistId: state.playlistId, trackSnapshot: v.trackSnapshot, tracks: v.tracks };
    },
    async image(url: string, signal?: AbortSignal, size: CoverSize = 1200) {
      const value = await request(host, 'library.image', { url, ...(size === 300 ? { size } : {}) }, { signal });
      if (typeof value !== 'string') throw new NativeError(502, 'Invalid image'); return safeImage(value);
    },
    // Poll while status is 'pending'; discard replies whose id is no longer the current song.
    async lyrics(source: LyricsSource, id: string, signal?: AbortSignal, retryTranslation = false) { return parseLyrics(await request(host, 'library.lyrics', { source, id, ...(retryTranslation ? { retryTranslation: true } : {}) }, { signal })); },
    async discover(platform: BuiltinMusicPlatform, kind: DiscoveryKind, token: string, signal?: AbortSignal): Promise<DiscoveryResult> {
      const value = object(await request(host, 'library.discover', { platform, kind, token }, { signal }));
      const { status, rows } = value;
      if (status !== 'pending' && status !== 'completed' && status !== 'failed') throw new NativeError(502, 'Invalid discovery status');
      validateRows(rows);
      return { status, rows };
    },
    playDiscovery: (platform: BuiltinMusicPlatform, id: string, signal?: AbortSignal) => dispatch('library.playDiscovery', { platform, id }, signal),
    search: (keywords: string, page: number, signal?: AbortSignal, extensionId?: string) =>
      dispatch('library.search', { keywords, page, ...(extensionId ? { extensionId } : {}) }, signal),
    sourceCollections: (extensionId: string, signal?: AbortSignal) => dispatch('library.sourceCollections', { extensionId }, signal),
    open: (id: string, signal?: AbortSignal) => dispatch('library.open', { id }, signal),
    play: (source: 'search' | 'library' | 'queue' | 'local' | 'recent', id: string, signal?: AbortSignal) => dispatch('library.play', { source, id }, signal),
    importLocal: (signal?: AbortSignal) => dispatch('library.importLocal', {}, signal),
    rescanLocal: (id: string, signal?: AbortSignal) => dispatch('library.rescanLocal', { id }, signal),
    removeLocalFolder: (id: string, signal?: AbortSignal) => dispatch('library.removeLocalFolder', { id }, signal),
    removeLocalTrack: (id: string, playlistId: string, signal?: AbortSignal) => dispatch('library.removeLocalTrack', { id, playlistId }, signal),
    playPlaylist: (id: string, signal?: AbortSignal) => dispatch('library.playPlaylist', { id }, signal),
    setPlaybackOrder: (order: PlaybackOrder, signal?: AbortSignal) => dispatch('library.setPlaybackOrder', { order }, signal),
    qualities: (id: string, signal?: AbortSignal) => dispatch('library.qualities', { id }, signal),
    setQuality: (id: string, quality: AudioQuality, signal?: AbortSignal) => dispatch('library.setQuality', { id, quality }, signal),
    setPlatform: (id: string, platform: MusicPlatform, signal?: AbortSignal) => dispatch('library.setPlatform', { id, platform }, signal),
    queueNext: (source: 'search' | 'library' | 'local' | 'recent' | 'discovery', id: string, signal?: AbortSignal) => dispatch('library.queueNext', { source, id }, signal),
    queueRemove: (id: string, signal?: AbortSignal) => dispatch('library.queueRemove', { id }, signal),
    queueClear: (signal?: AbortSignal) => dispatch('library.queueClear', {}, signal),
    recentRemove: (id: string, signal?: AbortSignal) => dispatch('library.recentRemove', { id }, signal),
    recentClear: (signal?: AbortSignal) => dispatch('library.recentClear', {}, signal),
    skip: (delta: -1 | 1, signal?: AbortSignal) => dispatch('library.skip', { delta }, signal),
    menu: (id: string, signal?: AbortSignal) => dispatch('library.menu', { id }, signal),
    favorite: (id: string, enabled: boolean, signal?: AbortSignal, platform?: MusicPlatform) => dispatch('library.favorite', { id, enabled, ...(platform ? { platform } : {}) }, signal),
    add: (id: string, playlistId: string, signal?: AbortSignal, platform?: MusicPlatform) => dispatch('library.add', { id, playlistId, ...(platform ? { platform } : {}) }, signal),
    login: (signal?: AbortSignal, platform?: BuiltinMusicPlatform) => dispatch('library.login', platform ? { platform } : {}, signal),
    logout: (signal?: AbortSignal, platform?: BuiltinMusicPlatform) => dispatch('library.logout', platform ? { platform } : {}, signal),
    pairStart: (mode: 'multi' | 'single', platform?: BuiltinMusicPlatform, signal?: AbortSignal) =>
      dispatch('library.pairStart', mode === 'single' && platform ? { mode: 'single', platform } : { mode: 'multi' }, signal),
    pairStop: (signal?: AbortSignal) => dispatch('library.pairStop', {}, signal),
    sync: (signal?: AbortSignal) => dispatch('library.sync', {}, signal),
    cancel: (signal?: AbortSignal) => dispatch('library.cancel', {}, signal)
  });
}
