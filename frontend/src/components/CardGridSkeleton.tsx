import { useLayoutEffect, useRef, useState } from 'react';
import { Skeleton } from './ui/skeleton';

type Props = {
  count?: number;
  label: string;
  layout?: 'discovery-songs' | 'discovery-playlists';
};

export default function CardGridSkeleton({ count, label, layout }: Props) {
  const grid = useRef<HTMLDivElement>(null);
  const [columns, setColumns] = useState(1);
  useLayoutEffect(() => {
    const element = grid.current;
    if (count !== undefined || !element) return;
    const measure = () => setColumns(getComputedStyle(element).gridTemplateColumns.split(' ').length);
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(element);
    return () => observer.disconnect();
  }, [count]);
  const cardClass = layout === 'discovery-songs' ? 'discovery-song' : 'playlist';
  return <div ref={grid} className={['playlist-grid', layout].filter(Boolean).join(' ')} role="status" aria-label={label}>
    {Array.from({ length: count ?? 6 * columns }, (_, index) => <div key={index} className={cardClass + ' playlist-skeleton'} aria-hidden="true">
      <Skeleton className="cover"/>
      <div className="playlist-info">
        <Skeleton className="skeleton-line"/>
        <Skeleton className="skeleton-line short"/>
      </div>
    </div>)}
  </div>;
}
