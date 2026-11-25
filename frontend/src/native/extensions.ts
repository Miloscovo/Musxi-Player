import { request, type CefTransport } from './transport.ts';
import { NativeError, type RequestOptions } from './types.ts';

export const wallpaperExtensionId = 'musxi.webwallgl';
const states = ['disabled', 'idle', 'starting', 'running', 'stopping', 'failed'] as const;
export interface ExtensionEntry {
  id: string;
  name: string;
  version: string;
  point: string;
  source: 'builtin';
  permissions: string[];
  canDisable: boolean;
  enabled: boolean;
  state: typeof states[number];
  reason?: { code: string; retryable: boolean };
}
export interface ExtensionSnapshot { revision: number; extensions: ExtensionEntry[] }

function parseSnapshot(value: unknown): ExtensionSnapshot {
  const snapshot = value as ExtensionSnapshot;
  if (!snapshot || !Number.isSafeInteger(snapshot.revision) || snapshot.revision < 0 || !Array.isArray(snapshot.extensions)
    || !snapshot.extensions.every(entry => entry && typeof entry.id === 'string' && typeof entry.name === 'string'
      && typeof entry.version === 'string' && typeof entry.point === 'string' && entry.source === 'builtin'
      && typeof entry.canDisable === 'boolean' && typeof entry.enabled === 'boolean' && states.includes(entry.state)
      && Array.isArray(entry.permissions) && entry.permissions.every(permission => typeof permission === 'string')
      && (entry.reason === undefined || entry.reason && typeof entry.reason.code === 'string' && typeof entry.reason.retryable === 'boolean'))
    || new Set(snapshot.extensions.map(entry => entry.id)).size !== snapshot.extensions.length)
    throw new NativeError(502, '无效扩展状态');
  return snapshot;
}

export function createExtensionsClient(host: CefTransport) {
  return Object.freeze({
    list: async (options?: RequestOptions) => parseSnapshot(await request(host, 'extensions.list', {}, options)),
    setEnabled: async (id: string, enabled: boolean) => parseSnapshot(await request(host, 'extensions.setEnabled', { id, enabled })),
  });
}
