import { useEffect, useRef, useState, type CSSProperties } from 'react';
import { computeMarqueeMetrics } from '../../composables/marquee';

export interface MarqueeTextProps {
  text: string;
  className?: string;
  title?: string;
  as?: 'span' | 'h2' | 'p';
  id?: string;
}

/**
 * Quiet ellipsis text when idle (zero OSR repaints).
 * Only scrolls with a soft feathered mask on hover/focus when the text actually overflows.
 */
export function MarqueeText({
  text,
  className = '',
  title,
  as: Tag = 'span',
  id,
}: MarqueeTextProps) {
  const containerRef = useRef<HTMLElement>(null);
  const innerRef = useRef<HTMLSpanElement>(null);
  const [metrics, setMetrics] = useState({ overflow: false, distancePx: 0, durationSec: 0 });

  useEffect(() => {
    const outer = containerRef.current;
    const inner = innerRef.current;
    if (!outer || !inner) return;
    const measure = () => {
      const next = computeMarqueeMetrics(inner.scrollWidth, outer.clientWidth);
      setMetrics(prev =>
        prev.overflow === next.overflow &&
        prev.distancePx === next.distancePx &&
        prev.durationSec === next.durationSec
          ? prev
          : next,
      );
    };
    measure();
    if (typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(measure);
    observer.observe(outer);
    observer.observe(inner);
    return () => observer.disconnect();
  }, [text]);

  const style = metrics.overflow
    ? ({
        '--marquee-distance': `${metrics.distancePx}px`,
        '--marquee-duration': `${metrics.durationSec}s`,
      } as CSSProperties)
    : undefined;

  return (
    <Tag
      id={id}
      ref={containerRef as never}
      className={`marquee-text${className ? ` ${className}` : ''}`}
      data-overflow={metrics.overflow ? 'true' : undefined}
      title={title}
      style={style}
    >
      <span ref={innerRef} className="marquee-text-inner">{text}</span>
    </Tag>
  );
}
