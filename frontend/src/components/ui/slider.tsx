import * as React from 'react';
import { cn } from '@/lib/utils';

type SliderStyle = React.CSSProperties & { '--level'?: string };

export interface SliderProps extends Omit<React.ComponentPropsWithoutRef<'input'>, 'type'> {
  unstyled?: boolean;
}

function toFiniteNumber(value: unknown, fallback: number): number {
  if (typeof value === 'number') return Number.isFinite(value) ? value : fallback;
  if (typeof value === 'string' && value.trim() !== '') {
    const parsed = Number(value);
    return Number.isFinite(parsed) ? parsed : fallback;
  }
  return fallback;
}

export function computeSliderLevelPercent(
  value: unknown,
  min: unknown = 0,
  max: unknown = 100,
): number {
  const minNum = toFiniteNumber(min, 0);
  const maxNum = toFiniteNumber(max, 100);
  const valNum = toFiniteNumber(value, minNum);
  if (maxNum <= minNum) return 0;
  const ratio = ((valNum - minNum) / (maxNum - minNum)) * 100;
  return Math.min(100, Math.max(0, ratio));
}

const Slider = React.forwardRef<HTMLInputElement, SliderProps>(function Slider(
  { className, style, min = 0, max = 100, value, defaultValue, unstyled = false, ...props },
  ref,
) {
  const currentValue = value !== undefined ? value : defaultValue !== undefined ? defaultValue : min;
  const percent = computeSliderLevelPercent(currentValue, min, max);
  const computedLevel = `${Number(percent.toFixed(4))}%`;
  const existingStyle = style as SliderStyle | undefined;
  const mergedStyle: SliderStyle = {
    '--level': existingStyle?.['--level'] ?? computedLevel,
    ...existingStyle,
  };

  return (
    <input
      ref={ref}
      type="range"
      data-slot="slider"
      min={min}
      max={max}
      value={value}
      defaultValue={defaultValue}
      style={mergedStyle}
      className={
        unstyled
          ? cn(className)
          : cn(
              'appearance-slider tw:block tw:w-full tw:cursor-pointer tw:outline-none tw:focus-visible:ring-[3px] tw:focus-visible:ring-ring/50 tw:disabled:cursor-not-allowed tw:disabled:opacity-50',
              className,
            )
      }
      {...props}
    />
  );
});

export { Slider };
