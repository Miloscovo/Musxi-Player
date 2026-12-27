import * as React from 'react';
import { cn } from '@/lib/utils';

export interface CheckboxProps
  extends Omit<React.ComponentPropsWithoutRef<'input'>, 'type'> {
  onCheckedChange?: (checked: boolean) => void;
}

const Checkbox = React.forwardRef<HTMLInputElement, CheckboxProps>(function Checkbox(
  { className, checked, onCheckedChange, onChange, disabled = false, ...props },
  ref,
) {
  const handleChange: React.ChangeEventHandler<HTMLInputElement> = (event) => {
    onChange?.(event);
    if (!disabled && !event.defaultPrevented) {
      onCheckedChange?.(event.currentTarget.checked);
    }
  };

  return (
    <input
      ref={ref}
      type="checkbox"
      data-slot="checkbox"
      data-state={checked === undefined ? undefined : checked ? 'checked' : 'unchecked'}
      checked={checked}
      disabled={disabled}
      onChange={handleChange}
      className={cn(
        'tw:size-4 tw:shrink-0 tw:cursor-pointer tw:rounded-[var(--radius-sm,4px)] tw:border tw:border-[var(--border-subtle)] tw:accent-[var(--accent-fill)] tw:outline-none tw:focus-visible:ring-[3px] tw:focus-visible:ring-ring/50 tw:disabled:cursor-not-allowed tw:disabled:opacity-50',
        className,
      )}
      {...props}
    />
  );
});

export { Checkbox };
