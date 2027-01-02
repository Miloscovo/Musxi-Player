import { useEffect, useState, type CSSProperties, type FormEvent } from 'react';
import CoverImage from '../CoverImage';
import { Button } from '../ui/button';
import { useCoverImage } from '../../composables/useCoverImage';
import { sampleCoverColor } from '../../composables/vinylColor';

export interface PlaylistHeroHeaderProps {
  title: string;
  titleTabIndex?: number;
  cover: string;
  eyebrow: string;
  trackCount?: number;
  subtitle?: string;
  isFavoriteHeart?: boolean;
  showPlayPlaylist?: boolean;
  onPlayPlaylist?: () => void;
  playPlaylistDisabled?: boolean;
  showRescanLocal?: boolean;
  onRescanLocal?: () => void;
  rescanLocalDisabled?: boolean;
  rescanningLabel?: string;
  showLocateCurrent?: boolean;
  onLocateCurrent?: () => void;
  searchValue?: string;
  onSearchChange?: (value: string) => void;
  onSearchSubmit?: () => void;
  onSearchClear?: () => void;
  searchDisabled?: boolean;
}

export default function PlaylistHeroHeader({
  title,
  titleTabIndex,
  cover,
  eyebrow,
  trackCount,
  subtitle,
  isFavoriteHeart,
  showPlayPlaylist = false,
  onPlayPlaylist,
  playPlaylistDisabled = false,
  showRescanLocal = false,
  onRescanLocal,
  rescanLocalDisabled = false,
  rescanningLabel = '重新扫描',
  showLocateCurrent = false,
  onLocateCurrent,
  searchValue = '',
  onSearchChange,
  onSearchSubmit,
  onSearchClear,
  searchDisabled = false,
}: PlaylistHeroHeaderProps) {
  const { image } = useCoverImage(cover, 300);
  const [accent, setAccent] = useState('');

  useEffect(() => {
    setAccent('');
    if (!cover || !image) return;
    let active = true;
    const img = new Image();
    img.onload = () => {
      if (active) setAccent(sampleCoverColor(img));
    };
    img.onerror = () => {
      if (active) setAccent('');
    };
    img.src = image;
    return () => {
      active = false;
      img.onload = null;
      img.onerror = null;
    };
  }, [cover, image]);

  const metaParts: string[] = [];
  if (typeof trackCount === 'number' && Number.isFinite(trackCount) && trackCount >= 0) {
    metaParts.push(`${trackCount} 首歌曲`);
  }
  if (subtitle) metaParts.push(subtitle);

  const handleSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (searchDisabled) return;
    onSearchSubmit?.();
  };

  return (
    <>
      <section
        className="playlist-hero"
        data-has-cover={cover ? 'true' : 'false'}
        aria-label={title || undefined}
        style={accent ? ({ '--hero-accent': accent } as CSSProperties) : undefined}
      >
        <div className="playlist-hero-cover">
          {isFavoriteHeart && !cover ? (
            <div className="cover placeholder" aria-hidden="true">
              <svg
                className="playlist-heart"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="2"
                strokeLinecap="round"
                strokeLinejoin="round"
              >
                <path d="M20.8 4.6a5.5 5.5 0 0 0-7.8 0L12 5.7l-1.1-1.1a5.5 5.5 0 0 0-7.8 7.8L12 21l8.8-8.6a5.5 5.5 0 0 0 0-7.8Z" />
              </svg>
            </div>
          ) : (
            <CoverImage url={cover} size={300} fallbackImage={image || ''} animateLoading crossfade />
          )}
        </div>
        <div className="playlist-hero-body">
          <span className="playlist-hero-eyebrow">{eyebrow}</span>
          <h1 tabIndex={titleTabIndex} className="playlist-hero-title" title={title}>{title}</h1>
          {metaParts.length > 0 && (
            <p className="playlist-hero-meta">{metaParts.join(' · ')}</p>
          )}
          {(showPlayPlaylist || showRescanLocal || showLocateCurrent || onSearchChange) && (
            <div className="playlist-hero-actions header-actions">
              {showPlayPlaylist && (
                <Button
                  variant="unstyled"
                  className="playlist-play-button playlist-hero-primary"
                  aria-label="播放歌单"
                  title="播放歌单"
                  disabled={playPlaylistDisabled}
                  onClick={onPlayPlaylist}
                >
                  <svg viewBox="0 0 24 24" aria-hidden="true">
                    <path d="M8.5 5.5v13L19 12z" />
                  </svg>
                  <span>播放全部</span>
                </Button>
              )}
              {showLocateCurrent && (
                <Button
                  variant="unstyled"
                  className="playlist-play-button playlist-hero-secondary playlist-locate-btn"
                  aria-label="定位当前歌曲"
                  title="定位当前歌曲"
                  onClick={onLocateCurrent}
                >
                  <svg viewBox="0 0 24 24" aria-hidden="true">
                    <circle cx="12" cy="12" r="7" />
                    <circle cx="12" cy="12" r="2.2" fill="currentColor" stroke="none" />
                    <path d="M12 2.5v3M12 18.5v3M2.5 12h3M18.5 12h3" />
                  </svg>
                  <span>定位当前</span>
                </Button>
              )}
              {showRescanLocal && (
                <Button
                  variant="unstyled"
                  className="playlist-play-button playlist-hero-secondary"
                  disabled={rescanLocalDisabled}
                  aria-live="polite"
                  onClick={onRescanLocal}
                >
                  {rescanningLabel}
                </Button>
              )}
              {onSearchChange && (
                <form className="collection-search playlist-inline-search" onSubmit={handleSubmit}>
                  <Button
                    variant="unstyled"
                    type="submit"
                    disabled={searchDisabled}
                    aria-label="搜索"
                  >
                    <svg className="icon" viewBox="0 0 24 24" aria-hidden="true">
                      <circle
                        cx="10.8"
                        cy="10.8"
                        r="6.6"
                        fill="none"
                        stroke="currentColor"
                        strokeWidth="2"
                      />
                      <path
                        d="m16 16 5 5"
                        fill="none"
                        stroke="currentColor"
                        strokeWidth="2"
                        strokeLinecap="round"
                      />
                    </svg>
                  </Button>
                  <input
                    id="playlist-inline-search"
                    name="playlistSearch"
                    value={searchValue}
                    onChange={event => onSearchChange(event.currentTarget.value)}
                    maxLength={120}
                    placeholder="筛选此列表中的歌曲、歌手或专辑…"
                    aria-label="搜索歌曲、歌手或专辑"
                  />
                  {searchValue && (
                    <Button
                      variant="unstyled"
                      type="button"
                      className="search-clear"
                      aria-label="清除搜索内容"
                      title="清除搜索内容"
                      onClick={event => {
                        onSearchClear?.();
                        event.currentTarget.form?.querySelector('input')?.focus();
                      }}
                    >
                      <svg viewBox="0 0 24 24" aria-hidden="true">
                        <path
                          d="m6 6 12 12M18 6 6 18"
                          fill="none"
                          stroke="currentColor"
                          strokeWidth="2"
                          strokeLinecap="round"
                        />
                      </svg>
                    </Button>
                  )}
                </form>
              )}
            </div>
          )}
        </div>
      </section>
    </>
  );
}
