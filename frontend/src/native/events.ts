import { NativeError, parsePlayerState, type PlayerState } from './types.ts';
import type { CefTransport } from './transport.ts';
export type PlayerEventName = 'player.stateChanged' | 'player.trackChanged' | 'player.positionChanged' | 'player.volumeChanged';
export interface PlayerEvent { version: 1; event: PlayerEventName; state: PlayerState; revision?: number }
const names = new Set(['player.stateChanged', 'player.trackChanged', 'player.positionChanged', 'player.volumeChanged']);
export function subscribe(host: CefTransport, listener: (event: PlayerEvent) => void,
                          onError: (error: NativeError) => void): () => void {
  return stream(host, 'player.subscribe', {}, value => {
    if (!names.has(value.event)) throw new Error('Invalid event');
    return { version: 1, event: value.event, state: parsePlayerState(value.state) } as PlayerEvent;
  }, listener, onError);
}

export type ChangeDomain = 'library' | 'lyrics' | 'extensions';

// The initial watermark and every reconnect invalidate the reader's snapshot.
// A failed subscription switches callers back to their v1 polling schedule.
export function watchChanges(host: CefTransport, domain: ChangeDomain, invalidate: (connected: boolean) => void) {
  let stopped = false;
  let retry: ReturnType<typeof setTimeout> | undefined;
  let cancel: (() => void) | undefined;
  function connect() {
    cancel = stream(host, 'changes.subscribe', { domain }, value => {
      if (value.event !== domain + '.changed' || value.revision === undefined) throw new Error('Invalid change');
      return { revision: value.revision };
    }, () => invalidate(true), error => {
      if (stopped) return;
      retry = setTimeout(connect, [400, 403, 404].includes(error.code) ? 30000 : 1500);
      invalidate(false);
    });
  }
  connect();
  return () => { stopped = true; clearTimeout(retry); cancel?.(); };
}

// Serialize reads and remember invalidations received during a read. The timeout
// also starts v1 readers if a host never answers the initial subscription.
export function observeChanges(host: CefTransport, domain: ChangeDomain,
  read: (signal: AbortSignal, connected: boolean) => Promise<number | void>) {
  const controller = new AbortController();
  const { signal } = controller;
  let connected = false, reading = false, dirty = false;
  let timer: ReturnType<typeof setTimeout> | undefined = setTimeout(refresh, 120);
  async function refresh() {
    if (signal.aborted) return;
    clearTimeout(timer);
    if (reading) { dirty = true; return; }
    reading = true;
    let delay: number | void;
    try { delay = await read(signal, connected); }
    catch { delay = 1500; }
    reading = false;
    if (signal.aborted) return;
    if (dirty) { dirty = false; void refresh(); }
    else if (delay !== undefined) timer = setTimeout(refresh, delay);
  }
  const stop = watchChanges(host, domain, online => { connected = online; void refresh(); });
  return Object.assign(() => { controller.abort(); clearTimeout(timer); stop(); }, { refresh });
}

function stream<T extends { revision?: number }>(host: CefTransport, command: string, params: object,
  parse: (value: { event: string; state?: unknown; revision?: number }) => T,
  listener: (event: T) => void, onError: (error: NativeError) => void) {
  let closed = false;
  let revision: number | undefined;
  let id: number | undefined;
  let timer: ReturnType<typeof setTimeout> | undefined;
  const stop = () => {
    if (closed) return;
    closed = true; clearTimeout(timer);
    if (id !== undefined) { try { host.cefQueryCancel?.(id); } catch { /* Renderer teardown. */ } }
  };
  const fail = (code: number, message: string) => {
    if (closed) return; stop(); onError(new NativeError(code, message));
  };
  if (!host.cefQuery || !host.cefQueryCancel) { fail(503, '请在播放器预览窗口中打开此页面'); return stop; }
  timer = setTimeout(() => fail(408, 'Native subscription timed out'), 5000);
  try {
    id = host.cefQuery({ request: JSON.stringify({ version: 1, command, params }), persistent: true,
      onSuccess(text) {
        if (closed) return;
        let event: T;
        try {
          const value = JSON.parse(text);
          if (value.version !== 1) throw new Error('Invalid event');
          event = parse(value);
          if (value.revision !== undefined || revision !== undefined) {
            if (!Number.isSafeInteger(value.revision) || value.revision < 0) throw new Error('Invalid revision');
            if (revision !== undefined && value.revision <= revision) return;
            if (revision !== undefined && value.revision !== revision + 1) {
              fail(409, 'Native event gap');
              return;
            }
            revision = event.revision = value.revision;
          }
        } catch { fail(502, 'Invalid native event'); return; }
        clearTimeout(timer); listener(event);
      }, onFailure: fail
    });
    // Also handle a synchronously rejected test transport.
    if (closed && id !== undefined) host.cefQueryCancel(id);
  } catch { fail(503, 'Native subscription unavailable'); }
  return stop;
}
