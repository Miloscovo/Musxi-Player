import * as React from 'react';
import { cn } from '@/lib/utils';

export interface SwitchProps
  extends Omit<React.ComponentPropsWithoutRef<'button'>, 'role' | 'type' | 'aria-checked'> {
  checked: boolean;
  onCheckedChange?: (checked: boolean) => void;
}

const Switch = React.forwardRef<HTMLButtonElement, SwitchProps>(function Switch(
  { checked, onCheckedChange, disabled = false, className, onClick, ...props },
  ref,
) {
  const state = checked ? 'checked' : 'unchecked';

  const handleClick: React.MouseEventHandler<HTMLButtonElement> = (event) => {
    onClick?.(event);
    if (disabled || event.defaultPrevented) return;
    onCheckedChange?.(!checked);
  };

  return (
    <button
      ref={ref}
      type="button"
      role="switch"
      aria-checked={checked}
      data-slot="switch"
      data-state={state}
      disabled={disabled}
      onClick={handleClick}
      className={cn(
        'tw:relative tw:inline-flex tw:h-6 tw:w-[42px] tw:shrink-0 tw:items-center tw:rounded-full tw:border-0 tw:p-[3px] tw:cursor-pointer tw:transition-colors tw:duration-[var(--dur-fast,120ms)] tw:ease-[var(--ease-standard)] tw:outline-none tw:focus-visible:ring-[3px] tw:focus-visible:ring-ring/50 tw:disabled:cursor-not-allowed tw:disabled:opacity-50',
        checked
          ? 'tw:bg-[var(--switch-accent,var(--accent-fill))]'
          : 'tw:bg-[var(--border-subtle,var(--line))]',
        className,
      )}
      {...props}
    >
      <span
        data-slot="switch-thumb"
        data-state={state}
        aria-hidden="true"
        className={cn(
          'tw:pointer-events-none tw:block tw:size-[18px] tw:rounded-full tw:bg-white tw:shadow-[0_1px_3px_rgba(0,0,0,0.28)] tw:transition-transform tw:duration-[var(--dur-fast,120ms)] tw:ease-[var(--ease-standard)]',
          checked ? 'tw:translate-x-[18px]' : 'tw:translate-x-0',
        )}
      />
    </button>
  );
});

export { Switch };
