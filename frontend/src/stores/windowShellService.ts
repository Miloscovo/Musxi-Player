import { native } from '../native/client.ts';
import type { Theme, WindowState } from '../native/window.ts';
import { formatUserError } from '../lib/formatUserError.ts';

export interface WindowApi {
  getState: () => Promise<WindowState>;
  minimize: () => Promise<WindowState>;
  maximize: () => Promise<WindowState>;
  minimizeToTray: () => Promise<WindowState>;
  setCompact: (compact: boolean, height: number) => Promise<WindowState>;
  close: () => Promise<WindowState>;
  setTheme: (theme: Theme) => Promise<WindowState>;
}

export interface WindowShellSnapshot {
  state: WindowState;
  error: string;
}

export function createWindowShellService(api: WindowApi = native.window) {
  let snapshot: WindowShellSnapshot = {
    state: { enabled: false, maximized: false },
    error: '',
  };
  let themeSyncSeq = 0;
  const listeners = new Set<() => void>();

  function update(next: WindowShellSnapshot) {
    snapshot = next;
    for (const listener of listeners) listener();
  }

  async function run(action: () => Promise<WindowState>, fallback = '窗口操作失败'): Promise<boolean> {
    try {
      const nextState = await action();
      update({ state: nextState, error: '' });
      return true;
    } catch (e) {
      update({ state: snapshot.state, error: formatUserError(e, fallback) });
      return false;
    }
  }

  async function syncTheme(theme: Theme): Promise<boolean> {
    const seq = ++themeSyncSeq;
    try {
      const nextState = await api.setTheme(theme);
      if (seq !== themeSyncSeq) return false;
      update({ state: nextState, error: '' });
      return true;
    } catch (e) {
      if (seq !== themeSyncSeq) return false;
      update({ state: snapshot.state, error: formatUserError(e, '窗口操作失败') });
      return false;
    }
  }

  return {
    getState: () => snapshot,
    subscribe(listener: () => void) {
      listeners.add(listener);
      return () => {
        listeners.delete(listener);
      };
    },
    setError(message: string) {
      update({ state: snapshot.state, error: message });
    },
    syncTheme,
    refresh: () => run(() => api.getState()),
    minimize: () => run(() => api.minimize()),
    maximize: () => run(() => api.maximize()),
    minimizeToTray: () => run(() => api.minimizeToTray()),
    setCompact: (compact: boolean, height: number) => run(() => api.setCompact(compact, height)),
    close: () => run(() => api.close()),
  };
}

export type WindowShellService = ReturnType<typeof createWindowShellService>;
