import * as React from 'react';
import { cn } from '@/lib/utils';

export interface InputProps extends React.ComponentPropsWithoutRef<'input'> {}

const Input = React.forwardRef<HTMLInputElement, InputProps>(function Input(
  { className, type = 'text', ...props },
  ref,
) {
  return (
    <input
      ref={ref}
      type={type}
      data-slot="input"
      className={cn(
        'tw:min-w-0 tw:rounded-[var(--radius-md)] tw:border tw:border-[var(--border-subtle)] tw:bg-[var(--surface-input)] tw:px-3 tw:py-2 tw:text-sm tw:text-[var(--ink-primary)] tw:placeholder:text-[var(--ink-muted)] tw:outline-none tw:transition-colors tw:duration-[var(--dur-fast,120ms)] tw:ease-[var(--ease-standard)] tw:focus-visible:border-[var(--accent-fill)] tw:focus-visible:ring-[3px] tw:focus-visible:ring-ring/50 tw:aria-invalid:border-[var(--state-danger)] tw:aria-invalid:ring-[var(--state-danger)]/20 tw:disabled:cursor-not-allowed tw:disabled:opacity-50',
        className,
      )}
      {...props}
    />
  );
});

export { Input };
