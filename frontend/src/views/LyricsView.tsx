import { useInlineSeek } from '../composables/useInlineSeek';
import { memo, useCallback, useEffect, useLayoutEffect, useRef, useState, type CSSProperties, type SyntheticEvent } from 'react';
import { animate, motion, useIsPresent } from 'motion/react';
import { useLyricsDisplay } from '../composables/useLyricsDisplay';
import { useLyricsBackground } from '../composables/useLyricsBackground';
import {
  LYRICS_CENTERED_FALLBACK_BREAKPOINT,
  resolveEffectiveLyricsLayout,
} from '../composables/lyricsLayout';
import { useLyricsLayout } from '../composables/useLyricsLayout';
import { useLowPowerMode } from '../composables/useLowPowerMode';
import { useDocumentLowPower, useWordLyrics } from '../composables/useWordLyrics';
import { playbackTimes } from '../composables/playbackTime';
import { usePlayerStyle } from '../composables/usePlayerStyle';
import { sampleAuroraPalette, type AuroraPalette } from '../composables/ambientAurora';
import { sampleCoverColor } from '../composables/vinylColor';
import LyricsMatchDialog from '../components/LyricsMatchDialog';
import WordSyncedLine from '../components/lyrics/WordSyncedLine';
import VinylCover from '../components/VinylCover';
import CoverImage from '../components/CoverImage';
import { Button } from '../components/ui/button';
import { useLyrics } from '../composables/useLyrics';
import { activeLyricLine, lyricScrollTransition, observeLyricDragRegions } from '../composables/lyrics';
import { useLyricsTranslation } from '../composables/lyricsTranslation';
import { translationHint } from '../composables/translationStatus';
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from '../components/ui/tooltip';
import type { LibraryState } from '../native/library';
import { usePlayerPosition, usePlayerPositionSelector } from '../stores/playerStore';

const origins: Record<string, string> = { 'lrc-file': '本地歌词文件', embedded: '内嵌歌词', online: '在线歌词', cache: '在线歌词', matched: '指定歌词' };

function createBlurredCoverDataUrl(image: HTMLImageElement): string {
  if (typeof document === 'undefined' || !image.naturalWidth || !image.naturalHeight) return '';
  try {
    const size = 128;
    const canvas = document.createElement('canvas');
    canvas.width = size;
    canvas.height = size;
    const ctx = canvas.getContext('2d');
    if (!ctx) return '';
    ctx.filter = 'blur(8px) saturate(1.36) brightness(0.78)';
    ctx.drawImage(image, 0, 0, size, size);
    return canvas.toDataURL('image/jpeg', 0.75);
  } catch {
    return '';
  }
}

const LyricsInlineSeek = memo(function LyricsInlineSeek({
  trackId,
  externalPositionMs,
  canSeek,
  durationMs,
  onSeek,
}: {
  trackId: string;
  externalPositionMs?: number;
  canSeek: boolean;
  durationMs: number;
  onSeek: (positionMs: number) => void | Promise<void>;
}) {
  const storePositionMs = usePlayerPosition(externalPositionMs === undefined);
  const currentPositionMs = externalPositionMs ?? storePositionMs;
  const { inlineSeekDraft, inlineSeekInput, updateDraft, cancelDraft } =
    useInlineSeek(trackId, canSeek, durationMs, onSeek, true);

  const displayedInlinePosition = inlineSeekDraft ?? currentPositionMs;
  const inlineTimes = playbackTimes(!!trackId && durationMs > 0, durationMs, displayedInlinePosition);
  const progressPercent = durationMs > 0 ? Math.min(100, Math.max(0, (displayedInlinePosition / durationMs) * 100)) : 0;

  return (
    <div className="lyrics-inline-seek">
      <span aria-label="已播放">{inlineTimes.elapsed}</span>
      <input
        ref={inlineSeekInput}
        className="lyrics-inline-range"
        type="range"
        min={0}
        max={Math.max(0, durationMs - 1)}
        value={Math.min(Math.max(0, displayedInlinePosition), Math.max(0, durationMs - 1))}
        disabled={!canSeek}
        aria-label="歌曲进度"
        style={{ '--progress': `${progressPercent}%` } as CSSProperties}
        onInput={event => updateDraft(Number(event.currentTarget.value))}
        onPointerCancel={cancelDraft}
        onBlur={cancelDraft}
        onChange={() => {}}
      />
      <span aria-label="总时长">{inlineTimes.total}</span>
    </div>
  );
});

function LyricsMatchModal({
  id,
  externalPositionMs,
  canSeek,
  onSeek,
  onClose,
  onSaved,
}: {
  id: string;
  externalPositionMs?: number;
  canSeek: boolean;
  onSeek: (positionMs: number) => void | Promise<void>;
  onClose: () => void;
  onSaved: () => void;
}) {
  const storePositionMs = usePlayerPosition(externalPositionMs === undefined);
  const positionMs = externalPositionMs ?? storePositionMs;
  return (
    <LyricsMatchDialog
      id={id}
      positionMs={positionMs}
      canSeek={canSeek}
      onSeek={onSeek}
      onClose={onClose}
      onSaved={onSaved}
    />
  );
}

export default function LyricsView({
  blocked = false,
  pageVisible = true,
  trackId,
  now,
  fallbackCover,
  positionMs,
  playing,
  wantsPlay = playing,
  canSeek,
  durationMs = 0,
  canControl = false,
  onTogglePlay,
  onPrev,
  onNext,
  onSeek,
  onClose,
  onEntered,
  bottomOffset,
  onExpandPlayer,
}: {
  blocked?: boolean;
  pageVisible?: boolean;
  trackId: string;
  now?: LibraryState['now'];
  positionMs?: number;
  playing: boolean;
  wantsPlay?: boolean;
  canSeek: boolean;
  durationMs?: number;
  canControl?: boolean;
  onTogglePlay?: () => void;
  onPrev?: () => void;
  onNext?: () => void;
  fallbackCover?: string;
  onSeek: (positionMs: number) => void | Promise<void>;
  onClose: () => void;
  onEntered: () => void;
  bottomOffset: number;
  onExpandPlayer: () => void;
}) {
  const present = useIsPresent();
  const [lowPowerMode] = useLowPowerMode();
  const lowPowerModeRef = useRef(lowPowerMode);
  lowPowerModeRef.current = lowPowerMode;
  const reduced = lowPowerMode || window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  useLayoutEffect(() => { if (present && reduced) onEntered(); }, [present, reduced, onEntered]);
  const { lyrics, loading, failed, retry, retryTranslation, translation, settleManual } = useLyrics(trackId, true);
  const hint = translationHint(lyrics, translation);
  // The reply to a manual check fades out after a few seconds (see .transient).
  useEffect(() => { if (!hint.transient) return; const timer = setTimeout(settleManual, 4000); return () => clearTimeout(timer); },
    [hint.transient, hint.text]);
  const [matching, setMatching] = useState(false);
  const [showTranslation, setShowTranslation] = useLyricsTranslation();
  const [wordLyricsEnabled] = useWordLyrics();
  const lowPower = useDocumentLowPower();
  const [display] = useLyricsDisplay();
  const [background] = useLyricsBackground();
  const [playerStyle] = usePlayerStyle();
  const [lyricsLayout, setLyricsLayout] = useLyricsLayout();
  const [viewportWidth, setViewportWidth] = useState(() =>
    typeof window !== 'undefined' ? window.innerWidth : 1280,
  );
  useEffect(() => {
    const onResize = () => setViewportWidth(window.innerWidth);
    window.addEventListener('resize', onResize, { passive: true });
    return () => window.removeEventListener('resize', onResize);
  }, []);
  const effectiveLayout = resolveEffectiveLyricsLayout(lyricsLayout, {
    viewportWidth,
    playerStyle,
  });
  const canToggleLayout =
    playerStyle !== 'none' && viewportWidth > LYRICS_CENTERED_FALLBACK_BREAKPOINT;

  const title = useRef<HTMLDivElement>(null);
  const [titleHeight, setTitleHeight] = useState(0);
  useLayoutEffect(() => {
    const element = title.current;
    if (!element) return;
    const measure = () => {
      const button = element.querySelector<HTMLElement>(':scope>button[data-variant=secondary]');
      const style = button && getComputedStyle(button);
      setTitleHeight(element.getBoundingClientRect().height - (button ? button.getBoundingClientRect().height + parseFloat(style!.marginTop) + parseFloat(style!.marginBottom) : 0));
    };
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(element);
    return () => observer.disconnect();
  }, []);
  const [coverColor, setCoverColor] = useState<{
    url: string;
    color: string;
    image: string;
    blurredImage: string;
    aurora: AuroraPalette | null;
  }>({ url: '', color: '', image: '', blurredImage: '', aurora: null });
  const coverElementRef = useRef<{ url: string; image: string; element: HTMLImageElement } | null>(null);
  const handleCoverColor = useCallback(
    (url: string, color: string, image: string, element?: HTMLImageElement) => {
      if (element) coverElementRef.current = { url, image, element };
      const suppressHeavy = lowPowerModeRef.current;
      setCoverColor({
        url,
        color,
        image,
        blurredImage: !suppressHeavy && element ? createBlurredCoverDataUrl(element) : '',
        aurora: !suppressHeavy && element ? sampleAuroraPalette(element) : null,
      });
    },
    [],
  );
  function sampleCover(event: SyntheticEvent<HTMLDivElement>) {
    if (event.target instanceof HTMLImageElement) {
      const url = now?.cover || '';
      const image = event.target.currentSrc;
      coverElementRef.current = { url, image, element: event.target };
      setCoverColor({
        url,
        color: sampleCoverColor(event.target),
        image,
        blurredImage: lowPowerMode ? '' : createBlurredCoverDataUrl(event.target),
        aurora: lowPowerMode ? null : sampleAuroraPalette(event.target),
      });
    }
  }
  useEffect(() => () => {
    coverElementRef.current = null;
  }, []);
  useEffect(() => {
    if (!now?.cover) {
      coverElementRef.current = null;
      return;
    }
    if (lowPowerMode) return;
    const cached = coverElementRef.current;
    const currentUrl = now.cover;
    if (!cached || cached.url !== currentUrl) return;
    if (
      !cached.element.isConnected ||
      !cached.element.complete ||
      cached.element.naturalWidth <= 0 ||
      cached.element.currentSrc !== cached.image
    ) {
      return;
    }
    const needBlur = background === 'cover' && !coverColor.blurredImage;
    const needAurora = background === 'aurora' && !coverColor.aurora;
    if (!needBlur && !needAurora) return;
    setCoverColor(previous => {
      if (previous.url !== currentUrl) return previous;
      const nextBlurred = needBlur ? createBlurredCoverDataUrl(cached.element) : previous.blurredImage;
      const nextAurora = needAurora ? sampleAuroraPalette(cached.element) : previous.aurora;
      if (nextBlurred === previous.blurredImage && nextAurora === previous.aurora) {
        return previous;
      }
      return {
        ...previous,
        blurredImage: nextBlurred,
        aurora: nextAurora,
      };
    });
  }, [lowPowerMode, background, now?.cover, coverColor.blurredImage, coverColor.aurora]);
  const coverMatch = !!now?.cover && coverColor.url === now.cover;
  const backgroundImage = !lowPowerMode && background === 'cover' && coverMatch ? (coverColor.blurredImage || coverColor.image) : '';
  const hasPreblurred = !lowPowerMode && background === 'cover' && coverMatch && !!coverColor.blurredImage;
  const coverDarkSurface = background === 'cover' && (coverMatch || (lowPowerMode && !!now?.cover));
  const auroraActive = background === 'aurora';
  const renderAuroraLayer = !lowPowerMode && auroraActive;
  const [docVisible, setDocVisible] = useState(() =>
    typeof document === 'undefined' ? true : document.visibilityState !== 'hidden',
  );
  useEffect(() => {
    const syncVisibility = () => setDocVisible(document.visibilityState !== 'hidden');
    document.addEventListener('visibilitychange', syncVisibility);
    return () => document.removeEventListener('visibilitychange', syncVisibility);
  }, []);
  const [hasFocus, setHasFocus] = useState(() =>
    typeof document === 'undefined' ? true : document.hasFocus(),
  );
  useEffect(() => {
    const onFocus = () => setHasFocus(true);
    const onBlur = () => setHasFocus(false);
    window.addEventListener('focus', onFocus);
    window.addEventListener('blur', onBlur);
    return () => {
      window.removeEventListener('focus', onFocus);
      window.removeEventListener('blur', onBlur);
    };
  }, []);
  const isVisible = pageVisible && docVisible;
  const wordAnimate = wordLyricsEnabled && !lowPower && !reduced && isVisible;
  const wasVisibleRef = useRef(isVisible);
  const animateStage = !lowPowerMode && playing && present && isVisible && hasFocus;
  const activeAurora = !lowPowerMode && auroraActive && now?.cover && coverColor.url === now.cover ? coverColor.aurora : null;
  useEffect(() => { setMatching(false); }, [trackId]);
  const sectionRef = useRef<HTMLElement>(null);
  const restoreFocusRef = useRef(false);
  const list = useRef<HTMLOListElement>(null);
  const closeButton = useRef<HTMLButtonElement>(null);
  const expandButton = useRef<HTMLButtonElement>(null);
  const handleClose = useCallback(() => {
    const activeEl = document.activeElement;
    if (activeEl instanceof HTMLElement && sectionRef.current?.contains(activeEl)) {
      restoreFocusRef.current = true;
      activeEl.blur();
    }
    onClose();
  }, [onClose]);
  useLayoutEffect(() => {
    if (present) return;
    const activeEl = document.activeElement;
    let shouldRestore = restoreFocusRef.current;
    if (activeEl instanceof HTMLElement && sectionRef.current?.contains(activeEl)) {
      activeEl.blur();
      shouldRestore = true;
    }
    restoreFocusRef.current = false;
    if (shouldRestore && (!document.activeElement || document.activeElement === document.body)) {
      const toggle = document.querySelector<HTMLButtonElement>('.player .lyrics-toggle');
      if (toggle && !toggle.closest('[inert]')) {
        toggle.focus({ preventScroll: true, focusVisible: false } as FocusOptions);
      }
    }
  }, [present]);
  const prevBottomOffsetRef = useRef(bottomOffset);
  useLayoutEffect(() => {
    const prev = prevBottomOffsetRef.current;
    prevBottomOffsetRef.current = bottomOffset;
    if (prev <= 0 && bottomOffset > 0) expandButton.current?.focus({ preventScroll: true });
  }, [bottomOffset]);
  const userScroll = useRef(0);
  const scrollAnimation = useRef<ReturnType<typeof animate> | null>(null);
  const synced = lyrics?.kind === 'synced';
  const lines = lyrics?.lines || [];
  const storeActive = usePlayerPositionSelector(
    pos => (synced ? activeLyricLine(lines, pos) : -1),
    positionMs === undefined && synced,
  );
  const active = positionMs !== undefined ? (synced ? activeLyricLine(lines, positionMs) : -1) : storeActive;
  const translated = synced && lines.some(line => line.translation);
  const dual = translated && showTranslation;
  useEffect(() => { closeButton.current?.focus({ focusVisible: false } as FocusOptions); }, []);
  useEffect(() => {
    if (!present) return;
    function keyboard(event: KeyboardEvent) {
      // Popovers and dialogs handle their own Escape first.
      if (event.key !== 'Escape' || event.defaultPrevented || document.querySelector('[role=dialog]')) return;
      event.preventDefault(); handleClose();
    }
    window.addEventListener('keydown', keyboard);
    return () => window.removeEventListener('keydown', keyboard);
  }, [handleClose, present]);
  useLayoutEffect(() => {
    userScroll.current = 0;
    if (list.current) list.current.scrollTop = 0;
  }, [trackId]);
  useLayoutEffect(() => {
    const container = list.current;
    const row = container?.children[Math.max(0, active)] as HTMLElement | undefined;
    const justShown = !wasVisibleRef.current && isVisible;
    wasVisibleRef.current = isVisible;
    if (!isVisible) {
      scrollAnimation.current?.stop();
      scrollAnimation.current = null;
      return;
    }
    if (!container || !row) return;
    const recentlyScrolled = () => Date.now() - userScroll.current < 3000;
    const centeredTop = () => row.offsetTop + (row.clientHeight - container.clientHeight) / 2;
    const start = container.scrollTop;
    let target = centeredTop();
    if (!recentlyScrolled()) {
      if (reduced || justShown || !hasFocus) container.scrollTop = target;
      else scrollAnimation.current = animate(0, 1, {
        ...lyricScrollTransition,
        onUpdate: progress => { container.scrollTop = start + (target - start) * progress; },
        onComplete: () => { scrollAnimation.current = null; },
      });
    }
    // Track the animated font and dock sizes without restarting the scroll on each frame.
    const resize = new ResizeObserver(() => {
      if (recentlyScrolled()) return;
      target = centeredTop();
      if (!scrollAnimation.current) container.scrollTop = target;
    });
    resize.observe(container, { box: 'border-box' });
    resize.observe(row, { box: 'border-box' });
    return () => {
      resize.disconnect();
      scrollAnimation.current?.stop(); scrollAnimation.current = null;
    };
  }, [active, lines, dual, display.alignment, display.fontSize, effectiveLayout, reduced, isVisible, hasFocus]);
  const markScrolled = () => { userScroll.current = Date.now(); scrollAnimation.current?.stop(); scrollAnimation.current = null; };
  const message = !trackId ? '尚未播放歌曲' : loading ? '正在加载歌词…' : failed ? '歌词加载失败，请检查网络后重试' :
    !lines.length ? (lyrics?.platform && lyrics.platform !== 'local' ? '这首歌在平台上暂无歌词' : '暂无歌词') : '';
  useLayoutEffect(() => {
    if (list.current) return observeLyricDragRegions(list.current);
  }, [lines, message]);

  return (
    <motion.section
      ref={sectionRef}
      className="lyrics-page"
      aria-label="歌词"
      inert={!present || blocked}
      initial={reduced ? false : { opacity: 0, y: 24 }}
      animate={{ opacity: 1, y: 0 }}
      exit={{ opacity: 0, y: reduced ? 0 : 24 }}
      transition={{ duration: reduced ? 0 : 0.22, ease: [0.22, 1, 0.36, 1] }}
      onAnimationComplete={() => { if (present) onEntered(); }}
      data-alignment={display.alignment}
      data-player-style={playerStyle}
      data-lyrics-layout={effectiveLayout}
      data-cover-background={coverDarkSurface ? 'true' : undefined}
      data-aurora-background={auroraActive ? 'true' : undefined}
      style={{
        '--lyrics-font-size': `${display.fontSize}px`,
        ...(display.colorMode === 'cover' && now?.cover && coverColor.url === now.cover && coverColor.color
          ? { '--vinyl-color': coverColor.color, '--lyrics-color': 'var(--lyric-vinyl)' } : {}),
        ...(activeAurora
          ? {
            '--aurora-primary': activeAurora.primary,
            '--aurora-secondary': activeAurora.secondary,
            '--aurora-tertiary': activeAurora.tertiary,
          }
          : {}),
      } as CSSProperties}
    >
      {backgroundImage && (
        <div className="lyrics-cover-background" aria-hidden="true">
          <img
            src={backgroundImage}
            className={hasPreblurred ? 'lyrics-cover-preblurred' : undefined}
            alt=""
          />
        </div>
      )}
      {renderAuroraLayer && (
        <div className="lyrics-aurora-background" data-playing={animateStage ? 'true' : 'false'} aria-hidden="true">
          <span className="lyrics-aurora-blob blob-1" />
          <span className="lyrics-aurora-blob blob-2" />
          <span className="lyrics-aurora-blob blob-3" />
        </div>
      )}
      <Button variant="unstyled" ref={closeButton} className="lyrics-close" aria-label="收起歌词页" title="收起" onClick={handleClose}>
        <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 9 6 6 6-6" /></svg>
      </Button>
      {canToggleLayout && (
        <div className="lyrics-mode-toggle" role="group" aria-label="沉浸歌词排版">
          {(['split', 'centered'] as const).map(mode => (
            <Button
              key={mode}
              variant="unstyled"
              className="lyrics-mode-btn"
              aria-pressed={lyricsLayout === mode}
              onClick={() => setLyricsLayout(mode)}
            >
              {mode === 'split' ? '双栏沉浸' : '居中纯享'}
            </Button>
          ))}
        </div>
      )}
      <div className="lyrics-track" style={{ '--compact-art-size': `${titleHeight}px` } as CSSProperties}>
        {playerStyle === 'vinyl' ? (
          <VinylCover
            url={now?.cover || ''}
            playing={animateStage}
            fallbackImage={fallbackCover}
            onColor={handleCoverColor}
          />
        ) : (
          <div className="lyrics-square-cover" hidden={playerStyle === 'none'} onLoadCapture={sampleCover}>
            <CoverImage url={now?.cover || ''} fallbackImage={fallbackCover} animateLoading />
          </div>
        )}
        <div ref={title} className="lyrics-title">
          <h2 title={now?.name}>{now?.name || '尚未选择歌曲'}</h2>
          <p>{now?.artist}</p>
          {lyrics && origins[lyrics.origin] && <span className="lyrics-origin">{origins[lyrics.origin]}</span>}
          {trackId.startsWith('local:') && (
            <Button variant="secondary" size="sm" onClick={() => setMatching(true)}>
              {lyrics?.kind === 'none' ? '搜索歌词' : '选择 / 替换歌词'}
            </Button>
          )}
          {(translated || hint.text || hint.action) && (
            <div className="lyrics-translation">
              {translated && (
                <Button variant="unstyled" className="lyrics-translation-toggle" role="switch" aria-checked={showTranslation}
                  onClick={() => setShowTranslation(!showTranslation)}>
                  <span aria-hidden="true" />显示翻译
                </Button>
              )}
              {hint.action === 'recheck' && (
                <TooltipProvider delayDuration={400}>
                  <Tooltip>
                    <TooltipTrigger asChild>
                      <Button variant="unstyled" className="lyrics-translation-recheck" aria-label="重新检查翻译" disabled={hint.pending}
                        data-pending={hint.pending || undefined} onClick={retryTranslation}>
                        <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M20 12a8 8 0 1 1-2.34-5.66" /><path d="M20 4v4.5h-4.5" /></svg>
                      </Button>
                    </TooltipTrigger>
                    <TooltipContent side="bottom" className="compact">重新检查翻译</TooltipContent>
                  </Tooltip>
                </TooltipProvider>
              )}
              {hint.text && <span className={`lyrics-translation-status${hint.transient ? ' transient' : ''}`} role="status">{hint.text}</span>}
              {hint.action === 'retry' && (
                <Button variant="unstyled" className="lyrics-translation-retry" disabled={hint.pending} onClick={retryTranslation}>
                  {lyrics?.translation === 'available' ? '重试' : '重试获取翻译'}
                </Button>
              )}
            </div>
          )}
        </div>
        {bottomOffset > 0 && effectiveLayout === 'split' && onTogglePlay && (
          <div className="lyrics-inline-controls">
            {durationMs > 0 && (
              <LyricsInlineSeek
                trackId={trackId}
                externalPositionMs={positionMs}
                canSeek={canSeek}
                durationMs={durationMs}
                onSeek={onSeek}
              />
            )}
            <div className="lyrics-inline-buttons">
              <Button variant="unstyled" className="lyrics-inline-icon" aria-label="上一首" disabled={!onPrev} onClick={onPrev}>
                <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M6.5 5.5v13" /><path d="M18.5 5.5v13L8 12z" /></svg>
              </Button>
              <Button variant="unstyled" className="lyrics-inline-play" aria-label={wantsPlay ? '暂停' : '播放'} disabled={!canControl} onClick={onTogglePlay}>
                {wantsPlay ? (
                  <svg viewBox="0 0 24 24" aria-hidden="true"><rect x="7" y="5" width="3.5" height="14" rx="1.2" /><rect x="13.5" y="5" width="3.5" height="14" rx="1.2" /></svg>
                ) : (
                  <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M8.5 5.5v13L19 12z" /></svg>
                )}
              </Button>
              <Button variant="unstyled" className="lyrics-inline-icon" aria-label="下一首" disabled={!onNext} onClick={onNext}>
                <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M17.5 5.5v13" /><path d="M5.5 5.5v13L16 12z" /></svg>
              </Button>
            </div>
          </div>
        )}
      </div>
      {message ? (
        <div className="lyrics-message" role="status">
          <p>{message}</p>
          {failed && <Button variant="ghost" onClick={retry}>重试</Button>}
        </div>
      ) : (
        <ol ref={list} className={`lyrics-lines${synced ? ' synced' : ''}${dual ? ' dual' : ''}`} data-single-line={lines.length === 1 ? 'true' : undefined} onWheel={markScrolled} onPointerDown={markScrolled} onKeyDown={markScrolled}>
          {lines.map((line, index) => (
            <li
              key={index}
              aria-current={index === active ? 'true' : undefined}
              data-distance={synced && active >= 0 ? Math.min(4, Math.abs(index - active)) : undefined}
              data-phase={synced && active >= 0 ? (index < active ? 'past' : index === active ? 'active' : 'future') : undefined}
            >
              {synced ? (
                <Button variant="unstyled" disabled={!canSeek} onClick={() => { userScroll.current = 0; onSeek(line.timeMs); }}>
                  {index === active && line.words?.length ? (
                    <WordSyncedLine
                      text={line.text}
                      words={line.words}
                      active
                      playing={playing}
                      animate={wordAnimate}
                      externalPositionMs={positionMs}
                    />
                  ) : (
                    line.text || '♪'
                  )}
                  {dual && line.translation && <small>{line.translation}</small>}
                </Button>
              ) : (
                <span>{line.text || ' '}</span>
              )}
            </li>
          ))}
        </ol>
      )}
      {bottomOffset > 0 && (
        <Button variant="unstyled" ref={expandButton} className="lyrics-player-expand" aria-label="展开播放栏" title="展开播放栏" aria-expanded={false} onClick={onExpandPlayer}>
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 15 6-6 6 6" /></svg>
        </Button>
      )}
      {matching && <LyricsMatchModal key={trackId} id={trackId} externalPositionMs={positionMs} canSeek={canSeek} onSeek={onSeek} onClose={() => setMatching(false)} onSaved={retry} />}
    </motion.section>
  );
}
