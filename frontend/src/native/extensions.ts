import { request, type CefTransport } from './transport.ts';
import { parseDynamicState } from './dynamicWallpaper.ts';
import { NativeError, type RequestOptions } from './types.ts';

export const wallpaperExtensionId = 'musxi.webwallgl';
const states = ['disabled', 'idle', 'starting', 'running', 'stopping', 'failed'] as const;
const packageStatuses = ['ok', 'warning', 'error'] as const;
export interface ExtensionEntry {
  id: string;
  name: string;
  version: string;
  point: string;
  source: 'builtin' | 'official';
  installed?: boolean;
  pendingVersion?: string;
  packageMessage?: string;
  packageStatus?: typeof packageStatuses[number];
  permissions: string[];
  canDisable: boolean;
  enabled: boolean;
  state: typeof states[number];
  reason?: { code: string; retryable: boolean };
}
export interface ExtensionSnapshot { revision: number; extensions: ExtensionEntry[] }
export interface ExtensionPackage { id: string; name: string; version: string; source: 'unverified'; permissions: string[] }
export interface InstalledPackage { package: ExtensionPackage; previous: string | null }
export interface PackagePreview {
  package: ExtensionPackage; ticket: string; current: string | null; downgrade: boolean; addedPermissions: string[];
}
function parseSnapshot(value: unknown): ExtensionSnapshot {
  const snapshot = value as ExtensionSnapshot;
  if (!snapshot || !Number.isSafeInteger(snapshot.revision) || snapshot.revision < 0 || !Array.isArray(snapshot.extensions)
    || !snapshot.extensions.every(entry => entry && typeof entry.id === 'string' && typeof entry.name === 'string'
      && typeof entry.version === 'string' && typeof entry.point === 'string' && (entry.source === 'builtin' || entry.source === 'official')
      && (entry.source !== 'official' || typeof entry.installed === 'boolean' && typeof entry.pendingVersion === 'string'
        && typeof entry.packageMessage === 'string' && (entry.packageStatus === undefined || packageStatuses.includes(entry.packageStatus)))
      && typeof entry.canDisable === 'boolean' && typeof entry.enabled === 'boolean' && states.includes(entry.state)
      && Array.isArray(entry.permissions) && entry.permissions.every(permission => typeof permission === 'string')
      && (entry.reason === undefined || entry.reason && typeof entry.reason.code === 'string' && typeof entry.reason.retryable === 'boolean'))
    || new Set(snapshot.extensions.map(entry => entry.id)).size !== snapshot.extensions.length)
    throw new NativeError(502, '无效扩展状态');
  return snapshot;
}

export function createExtensionsClient(host: CefTransport) {
  const packages = <T>(name: string, params = {}, options?: RequestOptions, timeout = 25000) =>
    request(host, `extensions.packages.${name}`, params, options, timeout) as Promise<T>;
  return Object.freeze({
    list: async (options?: RequestOptions) => parseSnapshot(await request(host, 'extensions.list', {}, options)),
    setEnabled: async (id: string, enabled: boolean) => parseSnapshot(await request(host, 'extensions.setEnabled', { id, enabled })),
    checkWallpaperUpdate: async (options?: RequestOptions) =>
      (await request(host, 'extensions.webwallgl.check', {}, options, 35000)) === true,
    webwallgl: async (operation: 'download' | 'remove' | 'loaded' | 'failed') =>
      // First-time installs run another child to verify and select the downloaded package.
      parseDynamicState(await request(host, `extensions.webwallgl.${operation}`, {}, undefined, operation === 'download' ? 120000 : 25000)),
    packages: Object.freeze({
      list: (options?: RequestOptions) => packages<InstalledPackage[]>('list', {}, options),
      prepare: () => packages<PackagePreview | null>('prepare', {}, undefined, 24*60*60*1000),
      cancel: (ticket: string) => packages<InstalledPackage[]>('cancel', { ticket }),
      install: (ticket: string) => packages<InstalledPackage[]>('install', { ticket }),
      rollback: (id: string) => packages<InstalledPackage[]>('rollback', { id }),
      remove: (id: string, keepData: boolean) => packages<InstalledPackage[]>('remove', { id, keepData }),
    }),
  });
}
