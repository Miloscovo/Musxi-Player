import { native } from './client.ts';

export interface SmokeBootstrapOptions {
  search?: string;
  verify?: () => Promise<void>;
  closeWindow?: () => Promise<unknown>;
  onError?: (message: string) => void;
}

let smokeStarted = false;

export function maybeStartSmokeTest(
  ready: boolean,
  options: SmokeBootstrapOptions = {},
): boolean {
  if (!ready || smokeStarted) return false;
  const search = options.search ?? (typeof location !== 'undefined' ? location.search : '');
  if (!new URLSearchParams(search).has('smoke')) return false;
  smokeStarted = true;
  const run = options.verify
    ? options.verify()
    : import('./smoke').then(({ verifyWebPage }) => verifyWebPage());
  void run.catch(e => {
    const message = String(e);
    options.onError?.(message);
    console.error('CEF smoke failed:', e instanceof Error ? e.stack : message);
    // Test failures must exit instead of looking like a startup hang.
    void (options.closeWindow ? options.closeWindow() : native.window.close());
  });
  return true;
}

export function resetSmokeBootstrapForTest() {
  smokeStarted = false;
}
