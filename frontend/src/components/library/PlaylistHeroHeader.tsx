import { useEffect, useState, type CSSProperties } from 'react';
import CoverImage from '../CoverImage';
import { useCoverImage } from '../../composables/useCoverImage';
import { sampleCoverColor } from '../../composables/vinylColor';

export interface PlaylistHeroHeaderProps {
  title: string;
  cover: string;
  eyebrow: string;
  trackCount?: number;
  subtitle?: string;
  isFavoriteHeart?: boolean;
}

export default function PlaylistHeroHeader({
  title,
  cover,
  eyebrow,
  trackCount,
  subtitle,
  isFavoriteHeart,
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

  return (
    <section
      className="playlist-hero"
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
          <CoverImage url={cover} size={300} animateLoading />
        )}
      </div>
      <div className="playlist-hero-body">
        <span className="playlist-hero-eyebrow">{eyebrow}</span>
        <h2 className="playlist-hero-title" title={title}>{title}</h2>
        {metaParts.length > 0 && (
          <p className="playlist-hero-meta">{metaParts.join(' · ')}</p>
        )}
      </div>
    </section>
  );
}
