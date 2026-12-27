import { memo, useState, type CSSProperties, type SyntheticEvent } from 'react';
import CoverImage from './CoverImage';
import { sampleCoverColor } from '../composables/vinylColor';

const VinylCover = memo(function VinylCover({ url, playing, onColor, fallbackImage = '' }: { url: string; playing: boolean; onColor?: (url: string, color: string, image: string, element?: HTMLImageElement) => void; fallbackImage?: string }) {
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
    <div className="vinyl-disc"><CoverImage url={url} fallbackImage={fallbackImage} animateLoading /></div>
  </div>;
});

export default VinylCover;
