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

export default function CoverImage({ url, alt = '', animateLoading = false, size = 1200, fallbackImage = '' }: { url: string; alt?: string; animateLoading?: boolean; size?: CoverSize; fallbackImage?: string }) {
  const { image, loading } = useCoverImage(url, size);
  const animated = animateLoading && loading;
  return image || fallbackImage ? <img className="cover" src={image || fallbackImage} alt={alt} /> : <span className={`cover placeholder${animated ? ' cover-loading' : ''}`} aria-hidden="true">{animated ? null : <PlaceholderNote />}</span>;
}
