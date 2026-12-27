import type { CSSProperties, ReactNode } from 'react';
import AppearanceSettings from '../../components/AppearanceSettings';
import FullscreenAppOverlaySettings from '../../components/FullscreenAppOverlaySettings';
import LyricsSettings from '../../components/LyricsSettings';
import PlaybackSettings from '../../components/PlaybackSettings';
import ShortcutSettings from '../../components/ShortcutSettings';
import UpdateSettings from '../../components/UpdateSettings';
import { Button } from '../../components/ui/button';
import type { Appearance } from '../../composables/appearance';
import type { AppUpdates } from '../../composables/useAppUpdates';
import type { DynamicWallpaperController } from '../../composables/useDynamicWallpaper';
import type { useFullscreenAppOverlay } from '../../composables/useFullscreenAppOverlay';
import type { ShortcutsController } from '../../composables/useShortcuts';
import type { WallpaperController } from '../../composables/useWallpaper';
import { useAppShellContext } from '../../contexts/AppShellContext';
import type { Theme } from '../../native/window';

export type SettingsSection = 'appearance' | 'playback' | 'shortcuts' | 'lyrics' | 'updates';

const BASE_SETTINGS_SECTIONS = [
  { id: 'appearance', label: '外观', icon: 'M12 3a9 9 0 1 0 0 18h1a2 2 0 0 0 1.5-3.3l-.2-.2a1.5 1.5 0 0 1 1.1-2.5H18a3 3 0 0 0 3-3 9 9 0 0 0-9-9ZM8 8a.8.8 0 1 0 0-1.6.8.8 0 0 0 0 1.6Zm5-1a.8.8 0 1 0 0-1.6.8.8 0 0 0 0 1.6Zm4 4a.8.8 0 1 0 0-1.6.8.8 0 0 0 0 1.6ZM6 13a.8.8 0 1 0 0-1.6.8.8 0 0 0 0 1.6Z' },
  { id: 'playback', label: '播放', icon: 'M11 4 6 8H3v8h3l5 4V4Zm4 4a6 6 0 0 1 0 8m3-11a10 10 0 0 1 0 14' },
  { id: 'shortcuts', label: '快捷键', icon: 'M4 4h16a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2ZM6 8h.01M10 8h.01M14 8h.01M18 8h.01M6 12h.01M10 12h.01M14 12h.01M18 12h.01M7 16h10' },
  { id: 'lyrics', label: '歌词与组件', icon: 'M6 3h12a3 3 0 0 1 3 3v12a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3V6a3 3 0 0 1 3-3ZM7 12h2m4 0h4M7 16h6m3 0h1' },
] as const;

const UPDATES_SECTION = {
  id: 'updates',
  label: '关于与更新',
  icon: 'M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20ZM12 11v6m0-10h.01',
} as const;

export interface SettingsWorkspaceProps {
  settingsSection: SettingsSection;
  onSelectSection: (section: SettingsSection) => void;
  theme?: Theme;
  appearance?: Appearance;
  onAppearance?: (next: Appearance) => void;
  transparency?: number;
  onTransparency?: (value: number) => void;
  updates?: AppUpdates;
  showUpdates?: number;
  onConsumeShowUpdates?: (requestId: number) => void;
  shortcuts?: ShortcutsController;
  overlay?: ReturnType<typeof useFullscreenAppOverlay>;
  coverUrl?: string;
  wallpaper?: WallpaperController;
  wallpaperEnabled?: boolean;
  onWallpaperEnabled?: (value: boolean) => void;
  playerTransparent?: boolean;
  onPlayerTransparent?: (value: boolean) => void;
  liquidGlass?: boolean;
  onLiquidGlass?: (value: boolean) => void;
  dynamicWallpaper?: DynamicWallpaperController;
  onJumpToOverlayShortcuts: () => void;
  onOpenDynamicWallpaper: () => void;
  renderPageBody: (children: ReactNode) => ReactNode;
}

export default function SettingsWorkspace(props: SettingsWorkspaceProps) {
  const ctx = useAppShellContext();
  const {
    settingsSection,
    onSelectSection,
    coverUrl,
    onJumpToOverlayShortcuts,
    onOpenDynamicWallpaper,
    renderPageBody,
  } = props;
  const theme = props.theme ?? ctx?.theme ?? 'light';
  const appearance = props.appearance ?? ctx?.appearance;
  const onAppearance = props.onAppearance ?? ctx?.onAppearance;
  const transparency = props.transparency ?? ctx?.transparency ?? 50;
  const onTransparency = props.onTransparency ?? ctx?.onTransparency;
  const updates = props.updates ?? ctx?.updates;
  const showUpdates = props.showUpdates;
  const shortcuts = props.shortcuts ?? ctx?.shortcuts;
  const overlay = props.overlay ?? ctx?.overlay;
  const wallpaper = props.wallpaper ?? ctx?.wallpaper;
  const wallpaperEnabled = props.wallpaperEnabled ?? ctx?.wallpaperEnabled;
  const onWallpaperEnabled = props.onWallpaperEnabled ?? ctx?.onWallpaperEnabled;
  const playerTransparent = props.playerTransparent ?? ctx?.playerTransparent;
  const onPlayerTransparent = props.onPlayerTransparent ?? ctx?.onPlayerTransparent;
  const liquidGlass = props.liquidGlass ?? ctx?.liquidGlass;
  const onLiquidGlass = props.onLiquidGlass ?? ctx?.onLiquidGlass;
  const dynamicWallpaper = props.dynamicWallpaper ?? ctx?.dynamicWallpaper;
  if (!shortcuts || !overlay || !dynamicWallpaper) {
    throw new Error('SettingsWorkspace requires AppShellProvider or explicit shortcuts/overlay/dynamicWallpaper props');
  }
  const showUpdatesSection = !!updates && !updates.unsupported;
  const sections = showUpdatesSection ? [...BASE_SETTINGS_SECTIONS, UPDATES_SECTION] : BASE_SETTINGS_SECTIONS;

  const content = settingsSection === 'updates' && updates ? (
    <UpdateSettings updates={updates} focusRequest={showUpdates} onConsumeFocusRequest={props.onConsumeShowUpdates}/>
  ) : settingsSection === 'shortcuts' ? (
    <ShortcutSettings shortcuts={shortcuts} overlayEnabled={overlay.state.enabled} />
  ) : settingsSection === 'lyrics' ? (
    <>
      <LyricsSettings coverUrl={coverUrl} />
      <FullscreenAppOverlaySettings overlay={overlay} onShortcutSettings={onJumpToOverlayShortcuts} />
    </>
  ) : settingsSection === 'playback' ? (
    <PlaybackSettings />
  ) : (
    <AppearanceSettings
      appearance={appearance ?? {
        mode: theme === 'dark' || theme === 'glass' ? 'dark' : 'light',
        transparent: theme === 'glass' || theme === 'glass-light',
        tone: 'green',
      }}
      onAppearance={onAppearance ?? (() => { })}
      transparency={transparency}
      onTransparency={onTransparency ?? (() => { })}
      wallpaper={wallpaper}
      wallpaperEnabled={wallpaperEnabled}
      onWallpaperEnabled={onWallpaperEnabled}
      playerTransparent={playerTransparent}
      onPlayerTransparent={onPlayerTransparent}
      liquidGlass={liquidGlass}
      onLiquidGlass={onLiquidGlass}
      dynamicWallpaperEnabled={dynamicWallpaper.settings.enabled}
      onDynamicWallpaper={onOpenDynamicWallpaper}
    />
  );

  return <>
    <div className="settings-nav-wrap">
      <nav
        className="library-sections settings-sections"
        aria-label="设置分类"
        style={{ '--settings-columns': 4 + Number(showUpdatesSection) } as CSSProperties}
      >
        {sections.map(section => (
          <Button
            key={section.id}
            variant="unstyled"
            className="library-section"
            aria-pressed={settingsSection === section.id}
            onClick={() => onSelectSection(section.id)}
          >
            <svg className="icon" viewBox="0 0 24 24" aria-hidden="true"><path d={section.icon} /></svg>
            {section.label}
          </Button>
        ))}
      </nav>
    </div>
    {renderPageBody(content)}
  </>;
}
