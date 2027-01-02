import { useId, type ReactNode } from 'react';
import { motion } from 'motion/react';
import { Button } from './button';
import { useLowPowerMode } from '../../composables/useLowPowerMode';

export interface SegmentedOption<T extends string> {
  readonly id: T;
  readonly label: ReactNode;
  readonly disabled?: boolean;
}

export interface SegmentedControlProps<T extends string> {
  options: ReadonlyArray<SegmentedOption<T>>;
  value: T;
  onChange: (value: T) => void;
  ariaLabel?: string;
  ariaLabelledBy?: string;
  className?: string;
  itemClassName?: string;
  indicatorClassName?: string;
  disabled?: boolean;
}

const SLIDE_SPRING = { type: 'spring' as const, stiffness: 520, damping: 38, mass: 0.78 };

export function SegmentedControl<T extends string>({
  options,
  value,
  onChange,
  ariaLabel,
  ariaLabelledBy,
  className = 'appearance-segments',
  itemClassName = 'appearance-segment',
  indicatorClassName = 'segment-indicator',
  disabled = false,
}: SegmentedControlProps<T>) {
  const layoutId = useId();
  const [lowPowerMode] = useLowPowerMode();
  const reduced =
    lowPowerMode ||
    (typeof window !== 'undefined' && window.matchMedia?.('(prefers-reduced-motion: reduce)').matches);

  return (
    <div
      className={className}
      role="group"
      aria-label={ariaLabel}
      aria-labelledby={ariaLabelledBy}
      data-sliding="true"
    >
      {options.map(option => {
        const selected = option.id === value;
        return (
          <Button
            key={option.id}
            variant="unstyled"
            className={itemClassName}
            disabled={disabled || option.disabled}
            aria-pressed={selected}
            onClick={() => onChange(option.id)}
          >
            {selected && (
              <motion.span
                layoutId={layoutId}
                className={indicatorClassName}
                aria-hidden="true"
                transition={reduced ? { duration: 0 } : SLIDE_SPRING}
              />
            )}
            <span className="segment-label">{option.label}</span>
          </Button>
        );
      })}
    </div>
  );
}
