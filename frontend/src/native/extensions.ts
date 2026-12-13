import { request, type CefTransport } from './transport.ts';
import { parseDynamicState, type DynamicWallpaperState } from './dynamicWallpaper.ts';
import { NativeError, type RequestOptions } from './types.ts';

export const wallpaperExtensionId = 'musxi.webwallgl';
const states = ['disabled', 'idle', 'starting', 'running', 'stopping', 'failed'] as const;
const packageStatuses = ['ok', 'warning', 'error'] as const;
const downloadPhases = ['checking', 'downloading', 'verifying', 'installing'] as const;
export interface WallpaperDownloadProgress {
  phase: typeof downloadPhases[number];
  receivedBytes: number;
  totalBytes: number | null;
}
export interface ExtensionEntry {
  id: string;
  name: string;
  version: string;
  point: string;
  source: 'builtin' | 'official' | 'verified' | 'unverified';
  installed?: boolean;
  pendingVersion?: string;
  packageMessage?: string;
  packageStatus?: typeof packageStatuses[number];
  downloadProgress?: WallpaperDownloadProgress;
  permissions: string[];
  canDisable: boolean;
  enabled: boolean;
  state: typeof states[number];
  reason?: { code: string; retryable: boolean };
}
const requiredMusicCapabilities = ['search', 'listCollections', 'listTracks', 'resolveAudio'] as const;
const musicCapabilities = [...requiredMusicCapabilities, 'auth', 'favorites', 'playlistWrite', 'lyrics'] as const;
export interface MusicSourceEntry extends ExtensionEntry {
  source: 'verified' | 'unverified';
  publisher?: string;
  approval: string;
  capabilities: typeof musicCapabilities[number][];
  apiHosts: string[];
  audioHosts: string[];
  authHost?: string;
}
function isMusicHosts(value: unknown): value is string[] {
  return Array.isArray(value) && value.length <= 16 && new Set(value).size === value.length
    && value.every(host => typeof host === 'string' && host.length <= 253 && /^[a-z0-9.-]+$/.test(host));
}
export function isMusicSource(entry: ExtensionEntry): entry is MusicSourceEntry {
  const local = entry as MusicSourceEntry;
  return (local.source === 'verified' || local.source === 'unverified') && local.point === 'MusicSourceProvider'
    && local.canDisable === true && typeof local.approval === 'string' && /^[a-f0-9]{64}$/.test(local.approval)
    && (local.source === 'verified' ? isText(local.publisher) : local.publisher === undefined)
    && Array.isArray(local.capabilities) && new Set(local.capabilities).size === local.capabilities.length
    && local.capabilities.every(capability => musicCapabilities.includes(capability))
    && requiredMusicCapabilities.every(capability => local.capabilities.includes(capability))
    && isMusicHosts(local.apiHosts) && isMusicHosts(local.audioHosts)
    && (local.capabilities.includes('auth') ? typeof local.authHost === 'string' && local.apiHosts.includes(local.authHost)
      : local.authHost === undefined);
}
export interface ExtensionSnapshot { revision: number; extensions: ExtensionEntry[] }
export interface ExtensionPackage {
  id: string; name: string; version: string; source: 'verified' | 'unverified'; publisher?: string; permissions: string[];
}
export const pageFeatures = ['ui.menu', 'ui.toolbar', 'playback.events'] as const;
export type PageFeature = typeof pageFeatures[number];
export interface ExtensionPage {
  access?: { identity: string; features: PageFeature[] };
  filter: boolean;
  rows: { title: string; detail: string }[];
}
export interface InstalledPackage { package: ExtensionPackage; previous: string | null; page?: ExtensionPage }
export interface PackagePreview {
  package: ExtensionPackage; ticket: string; current: string | null; downgrade: boolean; addedPermissions: string[];
}
function parseSnapshot(value: unknown): ExtensionSnapshot {
  const snapshot = value as ExtensionSnapshot;
  if (!snapshot || !Number.isSafeInteger(snapshot.revision) || snapshot.revision < 0 || !Array.isArray(snapshot.extensions)
    || !snapshot.extensions.every(entry => entry && typeof entry.id === 'string' && typeof entry.name === 'string'
      && typeof entry.version === 'string' && typeof entry.point === 'string'
      && (entry.source === 'builtin' || entry.source === 'official' || isMusicSource(entry))
      && (entry.source !== 'official' || typeof entry.installed === 'boolean' && typeof entry.pendingVersion === 'string'
        && typeof entry.packageMessage === 'string' && (entry.packageStatus === undefined || packageStatuses.includes(entry.packageStatus)))
      && (entry.downloadProgress === undefined || entry.id === wallpaperExtensionId && entry.source === 'official'
        && isWallpaperDownloadProgress(entry.downloadProgress))
      && typeof entry.canDisable === 'boolean' && typeof entry.enabled === 'boolean' && states.includes(entry.state)
      && Array.isArray(entry.permissions) && entry.permissions.every(permission => typeof permission === 'string')
      && (entry.reason === undefined || entry.reason && typeof entry.reason.code === 'string' && typeof entry.reason.retryable === 'boolean'))
    || new Set(snapshot.extensions.map(entry => entry.id)).size !== snapshot.extensions.length)
    throw new NativeError(502, '无效扩展状态');
  return snapshot;
}

const invalidPackageReply = () => new NativeError(502, '无效扩展包响应');
function isRecord(value: unknown): value is Record<string, unknown> {
  return !!value && typeof value === 'object' && !Array.isArray(value);
}
function isWallpaperDownloadProgress(value: unknown): value is WallpaperDownloadProgress {
  if (!isRecord(value) || !downloadPhases.some(phase => phase === value.phase)) return false;
  const { phase, receivedBytes, totalBytes } = value;
  const archiveLimit = 32 * 1024 * 1024;
  return typeof receivedBytes === 'number' && Number.isSafeInteger(receivedBytes) && receivedBytes >= 0 && receivedBytes <= archiveLimit
    && (totalBytes === null || typeof totalBytes === 'number' && Number.isSafeInteger(totalBytes)
      && totalBytes > 0 && totalBytes <= archiveLimit && receivedBytes <= totalBytes)
    && (phase === 'downloading' || receivedBytes === 0 && totalBytes === null);
}
function isText(value: unknown): value is string {
  return typeof value === 'string' && value.trim().length > 0;
}
function isPermissions(value: unknown): value is string[] {
  return Array.isArray(value) && value.length <= 24 && value.every(isText) && new Set(value).size === value.length;
}
function isPackage(value: unknown): value is ExtensionPackage {
  return isRecord(value) && isText(value.id) && isText(value.name) && isText(value.version) && isPermissions(value.permissions)
    && (value.source === 'verified' && isText(value.publisher) || value.source === 'unverified' && value.publisher === undefined);
}
function negotiatePage(value: unknown, identity: unknown, permissions: string[]): ExtensionPage | undefined {
  if (!isRecord(value) || value.version !== 1 || Object.keys(value).length !== 4) return;
  const { required, optional, rows } = value;
  const capabilities = (items: unknown): items is string[] => Array.isArray(items) && items.length <= 8 &&
    items.every(item => typeof item === 'string' && /^[A-Za-z][A-Za-z0-9_.-]{0,79}$/.test(item));
  if (!capabilities(required) || !capabilities(optional) || !required.includes('list') ||
      required.some(name => name !== 'list' && name !== 'filter')) return;
  const all = [...required, ...optional];
  if (new Set(all).size !== all.length || !Array.isArray(rows) || !rows.length || rows.length > 24) return;
  const label = (text: unknown, limit: number): text is string => isText(text) &&
    [...text].length <= limit && !/[\p{C}\p{Zl}\p{Zp}]/u.test(text);
  const result: ExtensionPage = { filter: all.includes('filter'), rows: [] };
  // Interactive features are optional in v1. Missing host identity leaves a static page.
  if (typeof identity === 'string' && /^[a-f0-9]{64}$/.test(identity)) {
    const features = pageFeatures.filter(name => optional.includes(name) && permissions.includes(name)
      && (name !== 'ui.menu' || result.filter));
    if (features.length) result.access = { identity, features };
  }
  for (const row of rows) {
    if (!isRecord(row) || Object.keys(row).length !== 2 || !label(row.title, 64) || !label(row.detail, 160)) return;
    result.rows.push({ title: row.title, detail: row.detail });
  }
  return result;
}

function isInstalledPackage(value: unknown): value is Omit<InstalledPackage, 'page'> & { page?: unknown; pageIdentity?: unknown } {
  return isRecord(value) && isPackage(value.package) && (value.previous === null || isText(value.previous));
}
function parseInstalledPackages(value: unknown): InstalledPackage[] {
  if (!Array.isArray(value) || value.length > 128 || !value.every(isInstalledPackage)
    || new Set(value.map(item => item.package.id)).size !== value.length)
    throw invalidPackageReply();
  return value.map(({ package: item, previous, page, pageIdentity }) => {
    const negotiated = item.permissions.includes('ui.page') && negotiatePage(page, pageIdentity, item.permissions);
    return negotiated ? { package: item, previous, page: negotiated } : { package: item, previous };
  });
}
function isPackagePreview(value: unknown): value is PackagePreview {
  if (!isRecord(value) || !isPackage(value.package)) return false;
  const { ticket, current, downgrade, addedPermissions } = value;
  const { permissions } = value.package;
  return typeof ticket === 'string' && /^[a-f0-9]{32}$/.test(ticket)
    && (current === null || isText(current)) && typeof downgrade === 'boolean' && (!downgrade || current !== null)
    && isPermissions(addedPermissions) && addedPermissions.every(permission => permissions.includes(permission));
}
function parsePackagePreview(value: unknown): PackagePreview | null {
  if (value === null || isPackagePreview(value)) return value;
  throw invalidPackageReply();
}

export function createExtensionsClient(host: CefTransport) {
  // Local operations queue behind official package work and may run initial store cleanup.
  const packages = (name: string, params = {}, options?: RequestOptions, timeout = 150000) =>
    request(host, `extensions.packages.${name}`, params, options, timeout);
  const packageList = async (name: string, params = {}, options?: RequestOptions) =>
    parseInstalledPackages(await packages(name, params, options));
  type WallpaperOperation = 'download' | 'remove' | 'loaded' | 'failed';
  function webwallgl(operation: 'import'): Promise<DynamicWallpaperState | null>;
  function webwallgl(operation: WallpaperOperation): Promise<DynamicWallpaperState>;
  async function webwallgl(operation: WallpaperOperation | 'import') {
    const timeout = operation === 'import' ? 24*60*60*1000 : operation === 'download' ? 120000 : 25000;
    const value = await request(host, `extensions.webwallgl.${operation}`, {}, undefined, timeout);
    return operation === 'import' && value === null ? null : parseDynamicState(value);
  }
  return Object.freeze({
    list: async (options?: RequestOptions) => parseSnapshot(await request(host, 'extensions.list', {}, options)),
    setEnabled: async (id: string, enabled: boolean, approval?: string) =>
      parseSnapshot(await request(host, 'extensions.setEnabled', { id, enabled, ...(approval === undefined ? {} : { approval }) })),
    retry: async (id: string) => parseSnapshot(await request(host, 'extensions.retry', { id })),
    configureMusicSource: async (id: string, approval: string) => {
      const result = await request(host, 'extensions.musicSource.configure', { id, approval }, undefined, 10 * 60_000);
      if (result !== true && result !== null) throw new NativeError(502, 'Invalid music source credential response');
      return result;
    },
    checkWallpaperUpdate: async (options?: RequestOptions) =>
      (await request(host, 'extensions.webwallgl.check', {}, options, 35000)) === true,
    webwallgl,
    packages: Object.freeze({
      list: (options?: RequestOptions) => packageList('list', {}, options),
      prepare: async () => parsePackagePreview(await packages('prepare', {}, undefined, 24*60*60*1000)),
      cancel: (ticket: string) => packageList('cancel', { ticket }),
      install: (ticket: string) => packageList('install', { ticket }),
      rollback: (id: string) => packageList('rollback', { id }),
      remove: (id: string, keepData: boolean) => packageList('remove', { id, keepData }),
    }),
  });
}
