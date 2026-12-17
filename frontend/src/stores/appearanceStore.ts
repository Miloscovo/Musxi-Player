import { resolveTheme, type AppearanceTone } from '../composables/appearance.ts';
import { readVisualSettings, reduceVisual, writeVisualSettings, type VisualAction, type VisualSettings, type VisualState } from '../composables/appearancePreview.ts';
import type { Theme } from '../native/window.ts';

export type AppearanceTargetMode = 'main' | 'overlay' | 'tray';
export type Tone = AppearanceTone;

export interface AppearanceDocumentSnapshot {
  theme: Theme;
  tone: Tone;
  transparency: number;
  playerTransparent: boolean;
}

export interface AppearanceStoreState extends VisualState {
  active: VisualSettings;
  systemDark: boolean;
  resolvedTheme: Theme;
}

function toTrayTheme(theme: Theme): 'light' | 'dark' {
  return theme === 'dark' || theme === 'glass' ? 'dark' : 'light';
}

export function applyAppearanceToDocument(
  doc: Document,
  snapshot: AppearanceDocumentSnapshot,
  mode: AppearanceTargetMode,
): void {
  const root = doc.documentElement;
  const glass = snapshot.theme === 'glass' || snapshot.theme === 'glass-light';
  const backgroundOpacity = String(glass ? 1 - snapshot.transparency / 100 : 1);

  if (mode === 'tray') {
    root.dataset.theme = toTrayTheme(snapshot.theme);
    root.dataset.tone = snapshot.tone;
    root.style.setProperty('--background-opacity', '1');
    return;
  }

  root.dataset.theme = snapshot.theme;
  root.dataset.tone = snapshot.tone;
  root.style.setProperty('--background-opacity', backgroundOpacity);

  if (mode === 'main') {
    const playerOpacity = String(snapshot.playerTransparent && glass ? 1 - snapshot.transparency / 100 : 1);
    root.style.setProperty('--player-background-opacity', playerOpacity);
  }
}

export function readAppearanceSnapshot(
  storage: Pick<Storage, 'getItem'>,
  systemDark: boolean,
): { settings: VisualSettings; snapshot: AppearanceDocumentSnapshot } {
  const settings = readVisualSettings(storage);
  const theme = resolveTheme(settings.appearance, systemDark);
  return {
    settings,
    snapshot: {
      theme,
      tone: settings.appearance.tone,
      transparency: settings.transparency,
      playerTransparent: settings.playerTransparent,
    },
  };
}

export function createAppearanceStore(
  storage: Pick<Storage, 'getItem' | 'setItem'>,
  initialSystemDark = false,
) {
  let visual: VisualState = { saved: readVisualSettings(storage), preview: null };
  let systemDark = initialSystemDark;
  const listeners = new Set<() => void>();

  function buildSnapshot(): AppearanceStoreState {
    const active = visual.preview ?? visual.saved;
    return {
      saved: visual.saved,
      preview: visual.preview,
      active,
      systemDark,
      resolvedTheme: resolveTheme(active.appearance, systemDark),
    };
  }

  let current = buildSnapshot();

  function emit() {
    current = buildSnapshot();
    for (const listener of listeners) listener();
  }

  function persistIfSaved(): boolean {
    if (visual.preview) return true;
    try {
      writeVisualSettings(storage, visual.saved, systemDark);
      return true;
    } catch {
      return false;
    }
  }

  return {
    getState: () => current,
    subscribe(listener: () => void) {
      listeners.add(listener);
      return () => {
        listeners.delete(listener);
      };
    },
    dispatch(action: VisualAction): boolean {
      const hadPreview = visual.preview !== null;
      visual = reduceVisual(visual, action);
      if (action.type === 'cancel') {
        if (hadPreview) {
          // Align saved snapshot with any cross-window changes made while previewing without overwriting storage.
          visual = { saved: readVisualSettings(storage), preview: null };
        }
        emit();
        return true;
      }
      const persisted = persistIfSaved();
      emit();
      return persisted;
    },
    setSystemDark(nextDark: boolean): boolean {
      if (nextDark === systemDark) return true;
      systemDark = nextDark;
      const persisted = persistIfSaved();
      emit();
      return persisted;
    },
    syncFromStorage(): void {
      if (visual.preview) return;
      visual = { saved: readVisualSettings(storage), preview: null };
      emit();
    },
  };
}

export type AppearanceStore = ReturnType<typeof createAppearanceStore>;

export function subscribeCrossWindowAppearance(
  doc: Document,
  mode: AppearanceTargetMode,
  onChange?: (snapshot: AppearanceDocumentSnapshot, settings: VisualSettings) => void,
): () => void {
  const win = doc.defaultView ?? (globalThis as unknown as Window);
  const media = typeof win.matchMedia === 'function' ? win.matchMedia('(prefers-color-scheme: dark)') : null;

  const sync = () => {
    const { settings, snapshot } = readAppearanceSnapshot(win.localStorage, !!media?.matches);
    applyAppearanceToDocument(doc, snapshot, mode);
    onChange?.(snapshot, settings);
  };

  const onStorage = (event: StorageEvent) => {
    if (event.key !== null && !event.key.startsWith('musxi-')) return;
    sync();
  };

  sync();
  win.addEventListener('storage', onStorage);
  media?.addEventListener('change', sync);

  return () => {
    win.removeEventListener('storage', onStorage);
    media?.removeEventListener('change', sync);
  };
}
