import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type CSSProperties } from 'react';
import { AnimatePresence, motion } from 'motion/react';
import PlayerDock from './components/player/PlayerDock';
import FloatingNoticeStack from './components/shell/FloatingNoticeStack';
import QueueDrawer from './components/shell/QueueDrawer';
import WallpaperStage, { WallpaperPreviewBar } from './components/shell/WallpaperStage';
import WindowTitleBar from './components/shell/WindowTitleBar';
import { resolveEffectivePlayerLayout } from './composables/playerLayout';
import { sampleAuroraPalette, type AuroraPalette } from './composables/ambientAurora';
import { useAmbientBackground } from './composables/useAmbientBackground';
import { useAppUpdates } from './composables/useAppUpdates';
import { useCoverImage } from './composables/useCoverImage';
import { useDesktopLyrics } from './composables/useDesktopLyrics';
import { useDynamicWallpaper } from './composables/useDynamicWallpaper';
import { useFullscreenAppOverlay } from './composables/useFullscreenAppOverlay';
import { useLibrary } from './composables/useLibrary';
import { applyLowPowerToDocument } from './composables/lowPowerMode';
import { useLowPowerMode } from './composables/useLowPowerMode';
import { usePlayerLayout } from './composables/usePlayerLayout';
import { useShortcuts } from './composables/useShortcuts';
import { matchingTrack } from './composables/useTrackMetadata';
import { useWallpaper } from './composables/useWallpaper';
import { useWindow } from './composables/useWindow';
import { AppShellProvider } from './contexts/AppShellContext';
import { resolvePlaybackIdentity } from './native/adapter/identity';
import { playerStore, usePlayerMeta } from './stores/playerStore';
import { QUEUE_DRAWER_OVERLAY_BREAKPOINT } from './styles/breakpoints';
import LibraryView from './views/LibraryView';
import LyricsView from './views/LyricsView';

export default function App() {
  const shell = useWindow();
  const library = useLibrary();
  const wallpaper = useWallpaper(shell);
  const desktop = useDesktopLyrics();
  const updates = useAppUpdates();
  const overlay = useFullscreenAppOverlay();
  const shortcuts = useShortcuts(overlay.state.enabled);
  const [showUpdates, setShowUpdates] = useState(0);
  const { state, error, loading, connected } = usePlayerMeta(meta => ({
    state: meta.state,
    error: meta.error,
    loading: meta.loading,
    connected: meta.connected,
  }));
  const playbackIdentity = resolvePlaybackIdentity(state, library.state);
  const trackId = playbackIdentity.sourceTrackId;
  const currentTrack = matchingTrack(playbackIdentity, library.state);
  // Decode the current cover before the lyrics page mounts.
  useCoverImage(currentTrack?.cover || '');
  const { image: smallCover } = useCoverImage(currentTrack?.cover || '', 300);

  const [lyricsOpen, setLyricsOpen] = useState(false);
  const [lyricsPlayerCollapsed, setLyricsPlayerCollapsed] = useState(false);
  const [queueOpen, setQueueOpen] = useState(false);
  const queueMedia = useMemo(() => window.matchMedia(`(max-width: ${QUEUE_DRAWER_OVERLAY_BREAKPOINT}px)`), []);
  const [narrowQueue, setNarrowQueue] = useState(queueMedia.matches);
  useLayoutEffect(() => {
    const sync = () => setNarrowQueue(queueMedia.matches);
    queueMedia.addEventListener('change', sync);
    sync();
    return () => queueMedia.removeEventListener('change', sync);
  }, [queueMedia]);
  const [playerLayoutPreference] = usePlayerLayout();
  useEffect(() => { if (!lyricsOpen) setLyricsPlayerCollapsed(false); }, [lyricsOpen]);
  const [lyricsCovered, setLyricsCovered] = useState(false);
  const queueOverlay = narrowQueue || lyricsOpen || lyricsCovered;
  const transparentLyrics = shell.appearance.transparent;
  const lyricsEntered = useCallback(() => setLyricsCovered(true), []);
  const [compactTransition, setCompactTransition] = useState<boolean | null>(null);
  const compactLockRef = useRef(false);
  const compactTargetRef = useRef<boolean | null>(null);
  const compactBusy = compactTransition !== null;
  const compact = !!shell.state.compact && compactTransition !== false;
  useEffect(() => { if (compact) setQueueOpen(false); }, [compact]);
  const effectivePlayerLayout = resolveEffectivePlayerLayout(playerLayoutPreference, { compact, lyricsOpen });
  const drawerOpen = queueOpen && !compact;
  const blockBackground = drawerOpen && queueOverlay;
  const [lowPowerMode] = useLowPowerMode();
  useLayoutEffect(() => {
    applyLowPowerToDocument(document, lowPowerMode);
  }, [lowPowerMode]);
  const dynamicWallpaper = useDynamicWallpaper(compact, lowPowerMode);
  const playerCollapsed = lyricsOpen && !compact && lyricsPlayerCollapsed;
  const railLabel = lyricsOpen && !compact ? '收起播放栏' : (compact ? '展开主界面' : '收起主界面');
  useEffect(() => { if ((lyricsOpen || compact) && shortcuts.recording) void shortcuts.cancel(); }, [lyricsOpen, compact, shortcuts.recording, shortcuts.cancel]);
  const playerElement = useRef<HTMLElement>(null);
  const playerRail = useRef<HTMLButtonElement>(null);
  const expandLyricsPlayer = useCallback(() => {
    setLyricsPlayerCollapsed(false);
    requestAnimationFrame(() => {
      if (playerElement.current?.matches('[data-lyrics-mode]:not([data-lyrics-collapsed])') &&
          !document.querySelector('.queue-drawer:not([inert])')) {
        const focusTarget = playerRail.current ?? playerElement.current?.querySelector<HTMLButtonElement>('.lyrics-dock-collapse');
        focusTarget?.focus({ preventScroll: true });
      }
    });
  }, []);
  const [playerHeight, setPlayerHeight] = useState(102);
  const noticeLayer = useRef<HTMLDivElement>(null);
  const [previewSpace, setPreviewSpace] = useState(0);
  const [noticeHeight, setNoticeHeight] = useState(0);
  const previewOpen = shell.preview || !!dynamicWallpaper.preview;
  useLayoutEffect(() => {
    const layer = noticeLayer.current;
    const root = layer?.parentElement;
    if (!layer || !root) return;
    const preview = root.querySelector<HTMLElement>('.player-floating-actions');
    const measure = () => {
      setPreviewSpace(preview && effectivePlayerLayout === 'floating' ? preview.offsetHeight + 12 : 0);
      setNoticeHeight(layer.offsetHeight);
    };
    const observer = new ResizeObserver(measure);
    observer.observe(layer);
    if (preview) observer.observe(preview);
    measure();
    return () => observer.disconnect();
  }, [effectivePlayerLayout, previewOpen]);
  useLayoutEffect(() => {
    const player = playerElement.current;
    if (!player) return;
    const measure = () => setPlayerHeight(player.getBoundingClientRect().height);
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(player);
    return () => observer.disconnect();
  }, []);
  async function setCompact(value: boolean) {
    if (compactLockRef.current || compactBusy || wallpaper.busy || dynamicWallpaper.busy) return false;
    compactLockRef.current = true;
    compactTargetRef.current = value;
    setCompactTransition(value);
    try {
      if (value) { setQueueOpen(false); wallpaper.cancel(); dynamicWallpaper.cancel(); }
      return await shell.setCompact(value, Math.max(Math.ceil(playerElement.current?.getBoundingClientRect().height ?? 102), 102) + 16);
    } finally {
      compactTargetRef.current = null;
      compactLockRef.current = false;
      setCompactTransition(null);
    }
  }
  const closeLyrics = useCallback(() => setLyricsOpen(false), []);
  async function toggleLyrics() {
    if (compactBusy || compactLockRef.current) return;
    if (compact && !(await setCompact(false))) return;
    if (!transparentLyrics) setLyricsCovered(false);
    if (!lyricsOpen) setLyricsPlayerCollapsed(true);
    setLyricsOpen(!lyricsOpen);
  }
  const reducedMotion = lowPowerMode || window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  const [actionNotice, setActionNotice] = useState({ text: '', token: '0' });
  const showActionNotice = (text: string) => setActionNotice(previous => ({ text, token: String(Number(previous.token) + 1) }));

  const wantsPlay = state?.phase === 'failed' ? false : (state?.requestedPlaying ?? state?.playing ?? false);
  const status = state?.phase === 'failed'
    ? (state.error?.startsWith('WASAPI 独占模式：') ? state.error
      : /default output|output device/i.test(state.error || '') ? '输出设备已变化，重新播放将使用当前设备' : '播放失败，请重试')
    : state?.pending ? (state.phase === 'seeking' ? '正在跳转…' : '正在加载…')
      : !state ? '正在连接播放器' : !state.opened ? '等待一首好歌' : state.playing ? '正在播放' : '已暂停';

  const operation = library.state?.operation;
  const notice = library.state?.notice || '';
  const playbackMessage = state?.phase === 'failed' ? status : '';
  const messages = useMemo(() => ({
    library: { text: library.error, error: true },
    operation: { text: operation?.status === 'failed' ? operation.error : '', error: true, token: operation?.id },
    notice: { text: notice },
    action: actionNotice,
    player: { text: error, error: true },
    playback: { text: playbackMessage, error: state?.phase === 'failed' },
    window: { text: shell.error || desktop.error || overlay.error || shortcuts.error, error: true },
    extension: { text: dynamicWallpaper.extensionNotice, error: true },
    extensionUpdate: dynamicWallpaper.updateNotice,
    wallpaper: { text: dynamicWallpaper.error || wallpaper.error, error: true },
    connection: { text: connected ? '' : '正在连接…' },
    updates: updates.message,
  }), [updates.message, library.error, operation?.status, operation?.error, operation?.id, notice, error, playbackMessage, state?.phase, shell.error, desktop.error, overlay.error, shortcuts.error, wallpaper.error, dynamicWallpaper.error, dynamicWallpaper.extensionNotice, dynamicWallpaper.updateNotice, connected, actionNotice]);

  const handleMute = useCallback(() => { void shortcuts.execute('mute'); }, [shortcuts.execute]);
  const handleResume = useCallback(() => { void playerStore.resume(); }, []);
  const handleOpenUpdates = useCallback(() => { setShowUpdates(n => n + 1); }, []);
  const shellCtx = useMemo(() => ({
    theme: shell.theme,
    appearance: shell.appearance,
    onAppearance: shell.setAppearance,
    transparency: shell.transparency,
    onTransparency: shell.setTransparency,
    updates,
    onOpenUpdates: handleOpenUpdates,
    compact,
    lyricsOpen,
    shortcuts,
    overlay,
    wallpaper,
    wallpaperEnabled: shell.wallpaperEnabled,
    onWallpaperEnabled: shell.setWallpaperEnabled,
    playerTransparent: shell.playerTransparent,
    onPlayerTransparent: shell.setPlayerTransparent,
    liquidGlass: shell.liquidGlass,
    onLiquidGlass: shell.setLiquidGlass,
    dynamicWallpaper,
    library,
  }), [
    shell.theme,
    shell.appearance,
    shell.setAppearance,
    shell.transparency,
    shell.setTransparency,
    updates,
    handleOpenUpdates,
    compact,
    lyricsOpen,
    shortcuts,
    overlay,
    wallpaper,
    shell.wallpaperEnabled,
    shell.setWallpaperEnabled,
    shell.playerTransparent,
    shell.setPlayerTransparent,
    shell.liquidGlass,
    shell.setLiquidGlass,
    dynamicWallpaper,
    library,
  ]);
  const showWallpaper = !!wallpaper.image && (!compact || shell.playerTransparent);
  const dynamicShowing = !lowPowerMode && dynamicWallpaper.showing && !compact;
  const effectiveLiquidGlass = !lowPowerMode && shell.liquidGlass;
  const [ambientBackground] = useAmbientBackground();
  const showAmbientAurora = !lowPowerMode && ambientBackground && !showWallpaper && !dynamicShowing && !compact;
  const [ambientPalette, setAmbientPalette] = useState<AuroraPalette | null>(null);
  useEffect(() => {
    if (!showAmbientAurora || !smallCover) {
      setAmbientPalette(null);
      return;
    }
    let active = true;
    const img = new Image();
    img.onload = () => {
      if (active) setAmbientPalette(sampleAuroraPalette(img));
    };
    img.onerror = () => {
      if (active) setAmbientPalette(null);
    };
    img.src = smallCover;
    return () => {
      active = false;
      img.onload = null;
      img.onerror = null;
    };
  }, [showAmbientAurora, smallCover]);
  const handleToggleQueue = useCallback(() => {
    if (compactTargetRef.current === true) return;
    if (compact && (compactTargetRef.current !== false || wallpaper.busy || dynamicWallpaper.busy)) return;
    setQueueOpen(open => !open);
  }, [compact, wallpaper.busy, dynamicWallpaper.busy]);
  const handleCloseQueue = useCallback(() => { setQueueOpen(false); }, []);
  const handleLyricsTogglePlay = useCallback(() => {
    if (wantsPlay) void playerStore.pause();
    else void playerStore.resume();
  }, [wantsPlay]);
  const handleLyricsPrev = useCallback(() => { void library.skip(-1); }, [library]);
  const handleLyricsNext = useCallback(() => { void library.skip(1); }, [library]);
  return <main className={`app-shell${compact ? ' compact-player' : ''}${showWallpaper ? ' has-wallpaper' : ''}${dynamicShowing ? ' has-dynamic-wallpaper' : ''}${showAmbientAurora ? ' has-ambient-aurora' : ''}`} data-player-layout={effectivePlayerLayout}
    style={{
      '--preview-space': `${previewSpace}px`,
      '--notice-height': `${noticeHeight}px`,
      '--lyrics-cover-height': playerCollapsed ? `${playerHeight}px` : undefined,
    } as CSSProperties}
    onContextMenu={event => {
      if ((event.target as Element).closest('button')) event.preventDefault();
    }}>
    <WallpaperStage showWallpaper={showWallpaper} showAmbientAurora={showAmbientAurora} ambientPalette={ambientPalette}
      ambientPlaying={!lowPowerMode && !!state?.playing && dynamicWallpaper.visible && !lyricsCovered}
      wallpaper={wallpaper} dynamicWallpaper={dynamicWallpaper} compact={compact} lowPowerMode={lowPowerMode} />
    <WindowTitleBar shell={shell} compact={compact} />
    <AppShellProvider value={shellCtx}>
      <div className="app-body" hidden={compact} data-queue-overlay={queueOverlay || undefined}>
        <motion.div className="library-layer" inert={lyricsOpen || lyricsCovered || blockBackground} data-covered={lyricsCovered && (transparentLyrics || lyricsOpen) || undefined} initial={false}
          animate={{ opacity: transparentLyrics && (lyricsOpen || lyricsCovered) ? 0 : 1 }} transition={{ duration: reducedMotion ? 0 : 0.08 }}
          onAnimationComplete={() => { if (transparentLyrics && lyricsOpen) setLyricsCovered(true); }}>
          <LibraryView playback={state} onResume={handleResume} showUpdates={showUpdates} />
        </motion.div>
        <AnimatePresence onExitComplete={() => { if (!lyricsOpen) setLyricsCovered(false); }}>
          {lyricsOpen && (!transparentLyrics || lyricsCovered) && <LyricsView key="lyrics" blocked={blockBackground} pageVisible={dynamicWallpaper.visible} trackId={trackId} now={currentTrack} fallbackCover={smallCover}
            playing={!!state?.playing && dynamicWallpaper.visible} wantsPlay={wantsPlay}
            canSeek={connected && !!state?.opened && !!state.durationMs} durationMs={state?.durationMs ?? 0}
            canControl={connected && !!state?.opened} onTogglePlay={handleLyricsTogglePlay} onPrev={handleLyricsPrev} onNext={handleLyricsNext}
            onSeek={positionMs => void playerStore.seek(positionMs)} onClose={closeLyrics} onEntered={lyricsEntered}
            bottomOffset={playerCollapsed ? playerHeight : 0} onExpandPlayer={expandLyricsPlayer} />}
        </AnimatePresence>
        <QueueDrawer open={drawerOpen} overlay={queueOverlay} onClose={handleCloseQueue} library={library} liquidGlass={effectiveLiquidGlass} />
      </div>
    </AppShellProvider>
    <PlayerDock playerElement={playerElement} playerRail={playerRail} shellEnabled={shell.state.enabled} liquidGlass={effectiveLiquidGlass} compact={compact} compactBusy={compactBusy}
      lyricsOpen={lyricsOpen} playerCollapsed={playerCollapsed} railLabel={railLabel} loading={loading} connected={connected} state={state} trackId={trackId} currentTrack={currentTrack}
      wantsPlay={wantsPlay} status={status} library={library} desktop={desktop} onSetCompact={setCompact} onNotice={showActionNotice} onMute={handleMute}
      playerLayout={effectivePlayerLayout} queueOpen={drawerOpen} onToggleQueue={handleToggleQueue}
      onToggleRail={() => { if (lyricsOpen && !compact) setLyricsPlayerCollapsed(value => !value); else void setCompact(!compact); }}
      onToggleLyrics={toggleLyrics}>
      <WallpaperPreviewBar shellPreview={shell.preview} wallpaper={wallpaper} dynamicWallpaper={dynamicWallpaper} />
    </PlayerDock>
    <div
      ref={noticeLayer}
      className="floating-notice-layer"
      style={{ '--dock-height': `${effectivePlayerLayout === 'topbar' ? 0 : playerHeight}px` } as CSSProperties}
    >
      <FloatingNoticeStack messages={messages} />
    </div>
  </main>;
}
