import { memo, useState, type CSSProperties, type SyntheticEvent } from 'react';
import CoverImage from './CoverImage';
import { sampleCoverColor } from '../composables/vinylColor';

const VinylCover = memo(function VinylCover({
  url,
  playing,
  onColor,
  fallbackImage = '',
  showTonearm = false,
  crossfade = false,
}: {
  url: string;
  playing: boolean;
  onColor?: (url: string, color: string, image: string, element?: HTMLImageElement) => void;
  fallbackImage?: string;
  showTonearm?: boolean;
  crossfade?: boolean;
}) {
  const [sample, setSample] = useState({ url: '', color: '' });
  function sampleCover(event: SyntheticEvent<HTMLImageElement | HTMLDivElement>) {
    const image = event.target;
    if (!(image instanceof HTMLImageElement)) return;
    const color = sampleCoverColor(image);
    setSample({ url, color }); onColor?.(url, color, image.currentSrc, image);
  }
  const color = url && sample.url === url ? sample.color : '';
  return <div className="vinyl-cover" data-playing={playing} onLoadCapture={sampleCover}
    style={color ? { '--vinyl-color': color } as CSSProperties : undefined}>
    <div className="vinyl-disc"><CoverImage url={url} fallbackImage={fallbackImage} animateLoading crossfade={crossfade} /></div>
    {showTonearm && (
      <svg className="vinyl-tonearm" viewBox="0 0 80 120" aria-hidden="true">
        <circle className="vinyl-tonearm-pivot" cx="56" cy="20" r="10" />
        <circle className="vinyl-tonearm-pin" cx="56" cy="20" r="3.5" />
        <path className="vinyl-tonearm-arm" d="M56 20 L48 64 L34 94" />
        <rect className="vinyl-tonearm-head" x="28" y="90" width="9" height="16" rx="2.5" transform="rotate(24 32.5 98)" />
      </svg>
    )}
  </div>;
});

export default VinylCover;
