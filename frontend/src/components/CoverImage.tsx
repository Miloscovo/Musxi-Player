import { useEffect, useRef, useState } from 'react';
import { useCoverImage } from '../composables/useCoverImage';
import type { CoverSize } from '../native/library';

function PlaceholderNote() {
  return (
    <svg className="cover-placeholder-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M9 18V5l12-2v13" />
      <circle cx="6" cy="18" r="3" />
      <circle cx="18" cy="16" r="3" />
    </svg>
  );
}

function prefersInstantCoverSwap(): boolean {
  if (typeof document === 'undefined' || typeof window === 'undefined') return true;
  if (document.documentElement.dataset.lowPower === 'true') return true;
  return window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false;
}

export default function CoverImage({
  url,
  alt = '',
  animateLoading = false,
  size = 1200,
  fallbackImage = '',
  crossfade = false,
}: {
  url: string;
  alt?: string;
  animateLoading?: boolean;
  size?: CoverSize;
  fallbackImage?: string;
  crossfade?: boolean;
}) {
  const { image, loading } = useCoverImage(url, size);
  const currentSrc = image || fallbackImage;
  const animated = animateLoading && loading;
  const [prevSrc, setPrevSrc] = useState('');
  const [entering, setEntering] = useState(false);
  const lastSrcRef = useRef(currentSrc);
  const timerRef = useRef<number | undefined>(undefined);

  useEffect(() => {
    const previous = lastSrcRef.current;
    if (previous === currentSrc) return;
    lastSrcRef.current = currentSrc;
    if (timerRef.current !== undefined) {
      window.clearTimeout(timerRef.current);
      timerRef.current = undefined;
    }
    if (!crossfade || !previous || !currentSrc || prefersInstantCoverSwap()) {
      setPrevSrc('');
      setEntering(false);
      return;
    }
    setPrevSrc(previous);
    setEntering(true);
    timerRef.current = window.setTimeout(() => {
      timerRef.current = undefined;
      setPrevSrc('');
      setEntering(false);
    }, 300);
    return () => {
      if (timerRef.current !== undefined) {
        window.clearTimeout(timerRef.current);
        timerRef.current = undefined;
      }
    };
  }, [currentSrc, crossfade]);

  if (!currentSrc) {
    return (
      <span className={`cover placeholder${animated ? ' cover-loading' : ''}`} aria-hidden="true">
        {animated ? null : <PlaceholderNote />}
      </span>
    );
  }

  if (crossfade && prevSrc && entering) {
    return (
      <span className="cover cover-crossfade">
        <img className="cover cover-crossfade-prev" src={prevSrc} alt="" aria-hidden="true" />
        <img className="cover cover-crossfade-next" src={currentSrc} alt={alt} />
      </span>
    );
  }

  return <img className="cover" src={currentSrc} alt={alt} />;
}
