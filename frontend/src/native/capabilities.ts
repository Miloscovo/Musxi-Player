import { request, type CefTransport } from './transport.ts';
import { NativeError } from './types.ts';

export interface HostCapabilities {
  readonly protocolVersion: number;
  readonly defaultPageSize: number;
  readonly pagedQueue: boolean;
  readonly trackSnapshot: boolean;
  readonly queueEntryIds: boolean;
  readonly sourceTrackId: boolean;
  readonly multiPlatform: boolean;
  readonly externalExtensions: boolean;
}

export const LEGACY_V1_CAPABILITIES: HostCapabilities = Object.freeze({
  protocolVersion: 1,
  defaultPageSize: 50,
  pagedQueue: false,
  trackSnapshot: false,
  queueEntryIds: false,
  sourceTrackId: false,
  multiPlatform: false,
  externalExtensions: false,
});

const MIN_PAGE_SIZE = 10;
const MAX_PAGE_SIZE = 500;

function parseFlag(value: unknown, fallback = false): boolean {
  return typeof value === 'boolean' ? value : fallback;
}

function parsePageSize(value: unknown): number {
  if (typeof value !== 'number' || !Number.isSafeInteger(value)) {
    return LEGACY_V1_CAPABILITIES.defaultPageSize;
  }
  return Math.min(MAX_PAGE_SIZE, Math.max(MIN_PAGE_SIZE, value));
}

function parseProtocolVersion(value: unknown): number {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < 1) {
    return LEGACY_V1_CAPABILITIES.protocolVersion;
  }
  return value;
}

export function parseHostCapabilities(value: unknown): HostCapabilities {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    return LEGACY_V1_CAPABILITIES;
  }
  const raw = value as Record<string, unknown>;
  return Object.freeze({
    protocolVersion: parseProtocolVersion(raw.protocolVersion),
    defaultPageSize: parsePageSize(raw.defaultPageSize),
    pagedQueue: parseFlag(raw.pagedQueue),
    trackSnapshot: parseFlag(raw.trackSnapshot),
    queueEntryIds: parseFlag(raw.queueEntryIds),
    sourceTrackId: parseFlag(raw.sourceTrackId),
    multiPlatform: parseFlag(raw.multiPlatform),
    externalExtensions: parseFlag(raw.externalExtensions),
  });
}

export interface CapabilityNegotiator {
  get(): Promise<HostCapabilities>;
  peek(): HostCapabilities | null;
  reset(): void;
}

export function createCapabilityNegotiator(host: CefTransport): CapabilityNegotiator {
  let cached: HostCapabilities | null = null;
  let inflight: Promise<HostCapabilities> | null = null;
  let generation = 0;

  function get(): Promise<HostCapabilities> {
    if (cached) return Promise.resolve(cached);
    if (!inflight) {
      const requestGeneration = generation;
      const pending = request(host, 'app.getCapabilities', {})
        .then(result => {
          const parsed = parseHostCapabilities(result);
          if (requestGeneration === generation) {
            cached = parsed;
            if (inflight === pending) inflight = null;
          }
          return parsed;
        })
        .catch(error => {
          if (error instanceof NativeError && (error.code === 404 || error.code === 400)) {
            if (requestGeneration === generation) {
              cached = LEGACY_V1_CAPABILITIES;
              if (inflight === pending) inflight = null;
            }
            return LEGACY_V1_CAPABILITIES;
          }
          if (requestGeneration === generation && inflight === pending) {
            inflight = null;
          }
          throw error;
        });
      inflight = pending;
    }
    return inflight;
  }

  return Object.freeze({
    get,
    peek: () => cached,
    reset() {
      generation += 1;
      cached = null;
      inflight = null;
    },
  });
}
