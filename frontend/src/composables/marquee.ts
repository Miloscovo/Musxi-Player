export interface MarqueeMetrics {
  readonly overflow: boolean;
  readonly distancePx: number;
  readonly durationSec: number;
}

/**
 * Pure marquee geometry helper:
 * - Zero animation when text fits inside its container.
 * - Speed ~38 px/s clamped to [4.5s, 14s] for calm readability.
 */
export function computeMarqueeMetrics(
  scrollWidth: number,
  clientWidth: number,
  gapPx = 0,
): MarqueeMetrics {
  if (!Number.isFinite(scrollWidth) || !Number.isFinite(clientWidth) || clientWidth <= 0) {
    return { overflow: false, distancePx: 0, durationSec: 0 };
  }
  const raw = Math.ceil(scrollWidth - clientWidth + gapPx);
  if (raw <= 2) {
    return { overflow: false, distancePx: 0, durationSec: 0 };
  }
  const durationSec = Math.min(14, Math.max(4.5, Math.round((raw / 38 + 1.8) * 10) / 10));
  return { overflow: true, distancePx: raw, durationSec };
}
