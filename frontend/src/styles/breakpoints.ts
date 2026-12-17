export const DESKTOP_BREAKPOINTS = {
  compact: 680,
  narrow: 860,
  standard: 1100,
} as const;

export type DesktopBreakpoint = 'compact' | 'narrow' | 'standard' | 'wide';

export const TRACK_ROW_COMPACT_BREAKPOINT = DESKTOP_BREAKPOINTS.standard;

export const TRACK_ROW_HEIGHT = {
  compact: 70,
  wide: 61,
} as const;

export function trackRowHeightForWidth(width: number): 70 | 61 {
  return width <= TRACK_ROW_COMPACT_BREAKPOINT
    ? TRACK_ROW_HEIGHT.compact
    : TRACK_ROW_HEIGHT.wide;
}

export function desktopBreakpointForWidth(width: number): DesktopBreakpoint {
  if (width <= DESKTOP_BREAKPOINTS.compact) return 'compact';
  if (width <= DESKTOP_BREAKPOINTS.narrow) return 'narrow';
  if (width <= DESKTOP_BREAKPOINTS.standard) return 'standard';
  return 'wide';
}
