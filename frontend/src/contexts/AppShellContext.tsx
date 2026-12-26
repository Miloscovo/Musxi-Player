import { createContext, useContext, type ReactNode } from 'react';
import type { Appearance } from '../composables/appearance';
import type { AppUpdates } from '../composables/useAppUpdates';
import type { DynamicWallpaperController } from '../composables/useDynamicWallpaper';
import type { useFullscreenAppOverlay } from '../composables/useFullscreenAppOverlay';
import type { useLibrary } from '../composables/useLibrary';
import type { ShortcutsController } from '../composables/useShortcuts';
import type { WallpaperController } from '../composables/useWallpaper';
import type { Theme } from '../native/window';

export interface AppShellContextValue {
  theme: Theme;
  appearance?: Appearance;
  onAppearance?: (next: Appearance) => void;
  transparency: number;
  onTransparency?: (value: number) => void;
  updates?: AppUpdates;
  onOpenUpdates?: () => void;
  compact?: boolean;
  lyricsOpen?: boolean;
  shortcuts: ShortcutsController;
  overlay: ReturnType<typeof useFullscreenAppOverlay>;
  wallpaper?: WallpaperController;
  wallpaperEnabled?: boolean;
  onWallpaperEnabled?: (value: boolean) => void;
  playerTransparent?: boolean;
  onPlayerTransparent?: (value: boolean) => void;
  liquidGlass?: boolean;
  onLiquidGlass?: (value: boolean) => void;
  dynamicWallpaper: DynamicWallpaperController;
  library: ReturnType<typeof useLibrary>;
}

const AppShellContext = createContext<AppShellContextValue | null>(null);

export function AppShellProvider({
  value,
  children,
}: {
  value: AppShellContextValue;
  children: ReactNode;
}) {
  return <AppShellContext.Provider value={value}>{children}</AppShellContext.Provider>;
}

export function useAppShellContext(): AppShellContextValue | null {
  return useContext(AppShellContext);
}
