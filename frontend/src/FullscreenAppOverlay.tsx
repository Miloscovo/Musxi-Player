import { memo, useEffect, useLayoutEffect, useMemo, useRef, useState, type CSSProperties, type ReactNode } from 'react';
import { animate, AnimatePresence, motion, useIsPresent } from 'motion/react';
import { reportDesktopPage } from './native/desktopSmoke';
import FloatingLyricsControls from './DesktopLyrics';
import CoverImage from './components/CoverImage';
import LiquidGlassSurface from './components/LiquidGlassSurface';
import VinylCover from './components/VinylCover';
import WordSyncedLine, { type WordPositionSource } from './components/lyrics/WordSyncedLine';
import { Button } from './components/ui/button';
import { readVisualSettings } from './composables/appearancePreview';
import { useKeyboardNavigationMode } from './composables/useKeyboardNavigationMode';
import { applyLowPowerToDocument } from './composables/lowPowerMode';
import { useLowPowerMode } from './composables/useLowPowerMode';
import { subscribeCrossWindowAppearance } from './stores/appearanceStore';
import { fullscreenAppLyricsStyleKey, readFullscreenAppLyricsStyle, type FullscreenAppLyricsStyle } from './composables/fullscreenAppLyricsStyle';
import { fullscreenAppTrackTransparencyKey, readFullscreenAppTrackTransparency } from './composables/fullscreenAppTrackTransparency';
import { activeLyricLine, lyricScrollTransition } from './composables/lyrics';
import { playbackTimes } from './composables/playbackTime';
import { useDesktopTrack } from './composables/useDesktopTrack';
import { useFullscreenAppOverlay } from './composables/useFullscreenAppOverlay';
import { usePlayerState } from './composables/usePlayerState';
import { usePlayerStyle } from './composables/usePlayerStyle';
import { sampleCoverColor } from './composables/vinylColor';
import { readLyricsDisplay, lyricsDisplayKey } from './composables/lyricsDisplay';
import { readLyricsTranslation } from './composables/lyricsTranslation';
import { useDocumentLowPower, useWordLyrics } from './composables/useWordLyrics';
import { native } from './native/client';
import { useTrackMetadata } from './composables/useTrackMetadata';
import type { PlayerState } from './native/types';
import './fullscreen-app-overlay.css';

function useOverlayAppearance(kind: 'lyrics' | 'track') {
  const [display, setDisplay] = useState(() => readLyricsDisplay(localStorage));
  const [translation, setTranslation] = useState(() => readLyricsTranslation(localStorage));
  const [style, setStyle] = useState(() => readFullscreenAppLyricsStyle(localStorage));
  const [liquidGlass, setLiquidGlass] = useState(() => readVisualSettings(localStorage).liquidGlass);
  const [trackTransparency, setTrackTransparency] = useState(() => kind === 'track' ? readFullscreenAppTrackTransparency(localStorage) : 0);
  useEffect(() => {
    const stopAppearance = subscribeCrossWindowAppearance(document, 'overlay', (_snapshot, settings) => {
      setLiquidGlass(settings.liquidGlass);
    });
    const sync = () => {
      setDisplay(readLyricsDisplay(localStorage)); setTranslation(readLyricsTranslation(localStorage));
      setStyle(readFullscreenAppLyricsStyle(localStorage));
      if (kind === 'track') setTrackTransparency(readFullscreenAppTrackTransparency(localStorage));
    };
    sync(); window.addEventListener('storage', sync); window.addEventListener(lyricsDisplayKey, sync);
    window.addEventListener(fullscreenAppLyricsStyleKey, sync); window.addEventListener('musxi-lyrics-translation', sync);
    if (kind === 'track') window.addEventListener(fullscreenAppTrackTransparencyKey, sync);
    return () => {
      stopAppearance();
      window.removeEventListener('storage', sync); window.removeEventListener(lyricsDisplayKey, sync);
      window.removeEventListener(fullscreenAppLyricsStyleKey, sync); window.removeEventListener('musxi-lyrics-translation', sync);
      window.removeEventListener(fullscreenAppTrackTransparencyKey, sync);
    };
  }, [kind]);
  return { display, translation, style, trackTransparency, liquidGlass };
}

function OverlaySingleContent({ line, playing, wordAnimate, positionSource, translation, reduceMotion }: {
  line?: NonNullable<ReturnType<typeof useDesktopTrack>['lyrics']>['lines'][number];
  playing: boolean;
  wordAnimate: boolean;
  positionSource: WordPositionSource;
  translation: boolean;
  reduceMotion: boolean;
}) {
  const isPresent = useIsPresent();
  return <motion.div className="overlay-single-content" aria-hidden={!isPresent || undefined}
    initial={reduceMotion ? false : { opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} exit={reduceMotion ? undefined : { opacity: 0, y: -8 }}
    transition={{ duration: reduceMotion ? 0 : .3, ease: 'easeOut' }}>
    <span>{line?.words?.length ? (
      <WordSyncedLine
        text={line.text}
        words={line.words}
        active
        playing={playing}
        animate={wordAnimate}
        positionSource={positionSource}
        frozen={!isPresent}
      />
    ) : (line?.text || '♪')}</span>
    {translation && line?.translation && <small>{line.translation}</small>}
  </motion.div>;
}

function OverlayLyrics({ trackId, positionMs, playing, durationMs, connected, editing, display, translation, following, onManualScroll, style, mode, active: visible, lowPowerMode }: {
  trackId: string; positionMs: number; playing: boolean; durationMs: number; connected: boolean; editing: boolean;
  display: ReturnType<typeof readLyricsDisplay>; translation: boolean; following: boolean; onManualScroll: () => void;
  style: FullscreenAppLyricsStyle; mode: 'single' | 'multi'; active: boolean; lowPowerMode: boolean;
}) {
  const { lyrics, failed, cover } = useDesktopTrack(trackId, visible);
  const [sample, setSample] = useState({ url: '', color: '' });
  const color = display.colorMode === 'cover' && cover && sample.url === cover ? sample.color : '';
  const list = useRef<HTMLOListElement>(null);
  const scrollAnimation = useRef<ReturnType<typeof animate> | null>(null);
  const synced = lyrics?.kind === 'synced';
  const lines = lyrics?.lines;
  const hasTranslation = useMemo(() => !!lines?.some(line => line.translation), [lines]);
  const dual = synced && translation && hasTranslation;
  const active = synced && lines ? activeLyricLine(lines, positionMs) : -1;
  const [wordLyricsEnabled] = useWordLyrics();
  const lowPower = useDocumentLowPower();
  const reduceMotion = lowPowerMode || matchMedia('(prefers-reduced-motion: reduce)').matches;
  const wordAnimate = wordLyricsEnabled && !lowPower && !reduceMotion && visible;
  useLayoutEffect(() => { if (list.current) list.current.scrollTop = 0; }, [trackId]);
  useLayoutEffect(() => {
    const container = list.current; if (!container || !synced || !following || !visible || mode === 'single') return;
    const row = container.children[Math.max(0, active)] as HTMLElement | undefined; if (!row) return;
    let destination = -1;
    const center = () => {
      container.style.setProperty('--overlay-center-padding', `${Math.max(22, container.clientHeight / 2)}px`);
      const top = Math.max(0, row.offsetTop - (container.clientHeight - row.clientHeight) / 2);
      if (top === destination) return;
      destination = top;
      scrollAnimation.current?.stop(); scrollAnimation.current = null;
      if (Math.abs(container.scrollTop - top) < 1 || lowPowerMode || matchMedia('(prefers-reduced-motion: reduce)').matches) container.scrollTop = top;
      else scrollAnimation.current = animate(container.scrollTop, top, {
        ...lyricScrollTransition, onUpdate: value => { container.scrollTop = value; },
      });
    };
    center();
    const resize = new ResizeObserver(center); resize.observe(container, { box: 'border-box' });
    return () => { resize.disconnect(); scrollAnimation.current?.stop(); scrollAnimation.current = null; };
  }, [active, lines, synced, following, display.fontSize, display.alignment, translation, visible, mode, lowPowerMode]);
  // Hiding the widget suspends the player subscription. Keep the current track's
  // list mounted while reconnecting so manual browsing retains its scroll position.
  const status = !connected && !lyrics ? '正在连接播放器…' : !trackId ? '尚未播放歌曲' : failed ? '歌词暂不可用，正在重试…'
    : !lyrics ? '正在获取歌词…' : !lines?.length ? '暂无歌词' : '';
  const manualScroll = () => {
    if (!editing) return;
    scrollAnimation.current?.stop(); scrollAnimation.current = null; onManualScroll();
  };
  const posRef = useRef(positionMs);
  const playingRef = useRef(playing);
  const durationRef = useRef(durationMs);
  const anchoredAtRef = useRef(typeof performance !== 'undefined' ? performance.now() : Date.now());
  if (!Object.is(posRef.current, positionMs) || playingRef.current !== playing) {
    anchoredAtRef.current = typeof performance !== 'undefined' ? performance.now() : Date.now();
  }
  posRef.current = positionMs;
  playingRef.current = playing;
  durationRef.current = durationMs;
  const posListenersRef = useRef(new Set<(ms: number) => void>());
  const positionSource = useMemo<WordPositionSource>(() => ({
    get: () => posRef.current,
    getInterpolated: () => {
      if (!playingRef.current) return posRef.current;
      const now = typeof performance !== 'undefined' ? performance.now() : Date.now();
      const elapsed = Math.min(250, Math.max(0, now - anchoredAtRef.current));
      const next = posRef.current + elapsed;
      return durationRef.current > 0 ? Math.min(durationRef.current, next) : next;
    },
    subscribe: listener => {
      posListenersRef.current.add(listener);
      return () => { posListenersRef.current.delete(listener); };
    },
  }), []);
  useEffect(() => {
    for (const listener of posListenersRef.current) listener(positionMs);
  }, [positionMs]);
  const rows = useMemo(() => (mode === 'single' ? null : lines?.map((line, index) => <li key={index} aria-current={synced && index === active ? 'true' : undefined}>
    <span>{synced && index === active && line.words?.length ? (
      <WordSyncedLine text={line.text} words={line.words} active playing={playing} animate={wordAnimate} positionSource={positionSource} />
    ) : (line.text || '♪')}</span>{dual && line.translation && <small>{line.translation}</small>}
  </li>)), [mode, lines, synced, active, dual, playing, wordAnimate, positionSource]);
  return status ? <div className="overlay-message" role="status">{status}</div> :
    <div className="overlay-lyrics-viewport" data-style={style} data-mode={mode} style={{
      ...(color ? { '--vinyl-color': color, '--lyrics-color': 'var(--lyric-vinyl)' } : {}),
    } as CSSProperties}>
      {display.colorMode === 'cover' && cover && <div hidden aria-hidden="true" onLoadCapture={event => {
        if (event.target instanceof HTMLImageElement) setSample({ url: cover, color: sampleCoverColor(event.target) });
      }}><CoverImage url={cover} /></div>}
      <ol ref={list} className="overlay-lyrics-list" aria-label={mode === 'single' ? '当前句歌词' : synced ? '同步滚动歌词' : '歌曲歌词'}
        data-synced={synced} data-dual={dual} data-alignment={display.alignment}
        style={{ '--overlay-lyric-size': `${display.fontSize}px` } as CSSProperties}
        onWheel={manualScroll} onPointerDown={manualScroll}>
        {mode === 'single' ? <li aria-current="true" className="overlay-single-line">
          <AnimatePresence key={`${trackId}:${reduceMotion}`} initial={false}>
            <OverlaySingleContent
              key={active}
              line={lines?.[Math.max(0, active)]}
              playing={playing}
              wordAnimate={wordAnimate}
              positionSource={positionSource}
              translation={translation}
              reduceMotion={reduceMotion}
            />
          </AnimatePresence>
        </li> : rows}
      </ol></div>;
}

const OverlayTrackDetails = memo(function OverlayTrackDetails({ name, artist, cover, playing, connected, hasTrack }: {
  name: string; artist: string; cover: string; playing: boolean; connected: boolean; hasTrack: boolean;
}) {
  const [playerStyle] = usePlayerStyle();
  return <div className="overlay-track-details">
    {playerStyle === 'vinyl' ? <VinylCover url={cover} playing={playing} /> :
      playerStyle === 'square' ? <CoverImage url={cover} animateLoading /> : null}
    <div className="overlay-track-title"><h1 title={name}>{!connected ? '正在连接播放器…' : name || (hasTrack ? '正在读取歌曲…' : '尚未选择歌曲')}</h1>
      <p title={artist}>{artist || 'Musxi Player'}</p></div>
  </div>;
});

function OverlayTrack({ player, connected, active, lowPowerMode }: {
  player: PlayerState | null; connected: boolean; active: boolean; lowPowerMode: boolean;
}) {
  const id = player?.opened ? player.trackId : '';
  const now = useTrackMetadata(id, active);
  const times = playbackTimes(!!player?.opened, player?.durationMs ?? 0, player?.positionMs ?? 0);
  return <div className="overlay-track-content">
    <OverlayTrackDetails name={now?.name || ''} artist={now?.artist || ''} cover={now?.cover || ''}
      playing={!lowPowerMode && !!player?.playing} connected={connected} hasTrack={!!id} />
    <progress aria-label="歌曲播放进度" max={Math.max(1, player?.durationMs ?? 0)} value={player?.positionMs ?? 0} />
    <div className="overlay-track-times"><span>{times.elapsed}</span><span>{times.total}</span></div>
  </div>;
}

export default function FullscreenAppOverlay({ kind }: { kind: 'lyrics' | 'track' }) {
  useKeyboardNavigationMode();
  const card = useRef<HTMLElement>(null);
  useEffect(() => new URLSearchParams(location.search).has('desktopSmoke') ? reportDesktopPage() : undefined, []);
  useLayoutEffect(() => {
    if (kind !== 'track' || !card.current) return;
    const element = card.current; let lastHeight = 0, lastWidth = 0;
    const measure = () => {
      const width = element.getBoundingClientRect().width;
      if (width > 0 && width !== lastWidth) {
        lastWidth = width;
        element.style.setProperty('--fullscreen-app-track-scale', String(width / 360));
      }
      const height = Math.ceil(element.getBoundingClientRect().height);
      if (height === lastHeight) return;
      lastHeight = height;
      void native.fullscreenAppOverlay.reportTrackHeight(height).catch(() => { /* Older hosts keep their saved window size until restart. */ });
    };
    measure(); const resize = new ResizeObserver(measure); resize.observe(element);
    return () => resize.disconnect();
  }, [kind]);
  const overlay = useFullscreenAppOverlay();
  const editing = kind === 'lyrics' ? overlay.state.lyricsEditing : overlay.state.trackEditing;
  const active = overlay.state.enabled && overlay.state.visible && (kind === 'lyrics' ? overlay.state.lyricsVisible : overlay.state.trackVisible);
  const player = usePlayerState(active);
  const { display: pageDisplay, translation, style, trackTransparency, liquidGlass } = useOverlayAppearance(kind);
  const [lowPowerMode] = useLowPowerMode();
  useLayoutEffect(() => {
    applyLowPowerToDocument(document, lowPowerMode);
  }, [lowPowerMode]);
  const display = { ...pageDisplay, fontSize: overlay.state.lyricsFontSize || pageDisplay.fontSize };
  const [following, setFollowing] = useState(true);
  const trackId = player.state?.opened ? player.state.trackId : '';
  useEffect(() => setFollowing(true), [trackId, editing]);
  const control = (label: string, action: () => Promise<void>, children: ReactNode = label) =>
    <Button variant="unstyled" title={label} aria-label={label} disabled={overlay.busy} onClick={() => void action()}>{children}</Button>;
  return <main ref={card} className="fullscreen-app-overlay" data-widget={kind} data-editing={editing} aria-label={kind === 'lyrics' ? '歌词悬浮组件' : '歌曲信息组件'}
    style={kind === 'track' ? { '--fullscreen-app-track-opacity': 1 - trackTransparency / 100 } as CSSProperties : undefined}>
    {kind === 'track' && liquidGlass && !lowPowerMode && <LiquidGlassSurface refract={false}/>}
    {editing && <header className="overlay-widget-header">
      <span aria-hidden="true" />
      <div>
        {control('完成编辑', () => overlay.setEditing(false), '完成')}
        {control(kind === 'lyrics' ? '关闭歌词组件' : '关闭歌曲信息组件', () => kind === 'lyrics' ? overlay.setLyricsVisible(false) : overlay.setTrackVisible(false), '关闭')}
      </div>
    </header>}
    {kind === 'lyrics' ? <OverlayLyrics trackId={trackId} positionMs={player.state?.positionMs ?? 0} playing={!!player.state?.playing} durationMs={player.state?.durationMs ?? 0} connected={player.connected}
      mode={overlay.state.lyricsMode} editing={editing} display={display} translation={translation} style={style} active={active} following={following} lowPowerMode={lowPowerMode} onManualScroll={() => setFollowing(false)} />
      : <OverlayTrack active={active} player={player.state} connected={player.connected} lowPowerMode={lowPowerMode} />}
    {kind === 'lyrics' && <FloatingLyricsControls playing={player.state?.requestedPlaying ?? player.state?.playing ?? false} pause={player.pause} resume={player.resume} />}
    {(overlay.error || player.error) && <p className="overlay-error" role="alert">{overlay.error || player.error}</p>}
  </main>;
}
