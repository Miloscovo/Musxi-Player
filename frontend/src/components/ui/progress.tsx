import * as React from 'react';
import { cn } from '@/lib/utils';

export type ProgressTone = 'accent' | 'danger' | 'warning';

export interface ProgressProps extends React.ComponentPropsWithoutRef<'div'> {
  value?: number | null;
  max?: number;
  indeterminate?: boolean;
  tone?: ProgressTone;
  indicatorClassName?: string;
}

const TONE_FILL_CLASS: Record<ProgressTone, string> = {
  accent: 'tw:bg-[var(--accent-fill)]',
  danger: 'tw:bg-[var(--state-danger)]',
  warning: 'tw:bg-[var(--state-warning)]',
};

const Progress = React.forwardRef<HTMLDivElement, ProgressProps>(function Progress(
  {
    value,
    max = 100,
    indeterminate,
    tone = 'accent',
    className,
    indicatorClassName,
    ...props
  },
  ref,
) {
  const safeMax = Number.isFinite(max) && max > 0 ? max : 100;
  const isIndeterminate = indeterminate === true || (indeterminate !== false && value == null);
  const numericValue = typeof value === 'number' && Number.isFinite(value) ? value : 0;
  const clamped = Math.min(safeMax, Math.max(0, numericValue));
  const percent = (clamped / safeMax) * 100;

  return (
    <div
      ref={ref}
      data-slot="progress"
      data-tone={tone}
      data-state={isIndeterminate ? 'indeterminate' : 'determinate'}
      role="progressbar"
      aria-valuemin={0}
      aria-valuemax={safeMax}
      aria-valuenow={isIndeterminate ? undefined : clamped}
      className={cn(
        'tw:relative tw:h-2 tw:w-full tw:overflow-hidden tw:rounded-full tw:bg-[var(--border-subtle,var(--line))]',
        className,
      )}
      {...props}
    >
      <div
        data-slot="progress-indicator"
        data-state={isIndeterminate ? 'indeterminate' : 'determinate'}
        className={cn(
          'tw:h-full tw:rounded-full tw:transition-[width] tw:duration-[var(--dur-normal,200ms)] tw:ease-[var(--ease-standard)]',
          TONE_FILL_CLASS[tone],
          indicatorClassName,
        )}
        style={isIndeterminate ? undefined : { width: `${Number(percent.toFixed(4))}%` }}
      />
    </div>
  );
});

export { Progress };
