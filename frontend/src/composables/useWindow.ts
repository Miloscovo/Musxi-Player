import { useCallback, useLayoutEffect, useRef, useSyncExternalStore } from 'react';
import type { Appearance } from './appearance.ts';
import type { VisualAction } from './appearancePreview.ts';
import { applyAppearanceToDocument, createAppearanceStore } from '../stores/appearanceStore.ts';
import { createWindowShellService } from '../stores/windowShellService.ts';

export function useWindow() {
  const appearanceStoreRef = useRef<ReturnType<typeof createAppearanceStore> | null>(null);
  if (!appearanceStoreRef.current) {
    appearanceStoreRef.current = createAppearanceStore(
      localStorage,
      window.matchMedia('(prefers-color-scheme: dark)').matches,
    );
  }
  const shellRef = useRef<ReturnType<typeof createWindowShellService> | null>(null);
  if (!shellRef.current) {
    shellRef.current = createWindowShellService();
  }

  const appearanceStore = appearanceStoreRef.current;
  const shell = shellRef.current;

  const appearanceState = useSyncExternalStore(appearanceStore.subscribe, appearanceStore.getState);
  const shellState = useSyncExternalStore(shell.subscribe, shell.getState);

  const { appearance, transparency, wallpaperEnabled, playerTransparent, liquidGlass } = appearanceState.active;
  const theme = appearanceState.resolvedTheme;

  const dispatchVisual = useCallback((action: VisualAction) => {
    if (!appearanceStore.dispatch(action)) {
      shell.setError('无法保存外观设置，请检查存储空间');
    }
  }, [appearanceStore, shell]);

  useLayoutEffect(() => {
    const media = window.matchMedia('(prefers-color-scheme: dark)');
    const changed = () => {
      if (!appearanceStore.setSystemDark(media.matches)) {
        shell.setError('无法保存外观设置，请检查存储空间');
      }
    };
    const onStorage = (event: StorageEvent) => {
      if (event.key !== null && !event.key.startsWith('musxi-')) return;
      appearanceStore.syncFromStorage();
    };
    changed();
    media.addEventListener('change', changed);
    window.addEventListener('storage', onStorage);
    return () => {
      media.removeEventListener('change', changed);
      window.removeEventListener('storage', onStorage);
    };
  }, [appearanceStore, shell]);

  useLayoutEffect(() => {
    applyAppearanceToDocument(
      document,
      { theme, tone: appearance.tone, transparency, playerTransparent },
      'main',
    );
  }, [theme, appearance.tone, transparency, playerTransparent]);

  useLayoutEffect(() => {
    void shell.syncTheme(theme);
  }, [theme, shell]);

  return {
    state: shellState.state,
    error: shellState.error,
    refresh: shell.refresh,
    theme,
    appearance,
    setAppearance: (value: Appearance) => dispatchVisual({ type: 'appearance', value }),
    transparency,
    setTransparency: (value: number) => dispatchVisual({ type: 'transparency', value }),
    wallpaperEnabled,
    playerTransparent,
    liquidGlass,
    preview: !!appearanceState.preview,
    setLiquidGlass: (value: boolean) => dispatchVisual({ type: 'glass', value }),
    setWallpaperEnabled: (value: boolean) => dispatchVisual({ type: 'wallpaper', value }),
    setPlayerTransparent: (value: boolean) => dispatchVisual({ type: 'player', value }),
    beginPreview: () => dispatchVisual({ type: 'begin' }),
    cancelPreview: () => dispatchVisual({ type: 'cancel' }),
    applyPreview: () => dispatchVisual({ type: 'apply' }),
    resetWallpaper: () => dispatchVisual({ type: 'resetWallpaper' }),
    minimize: shell.minimize,
    maximize: shell.maximize,
    minimizeToTray: shell.minimizeToTray,
    setCompact: shell.setCompact,
    close: shell.close,
  };
}
