import * as React from 'react';
import { cn } from '@/lib/utils';

export interface EmptyStateProps extends React.ComponentPropsWithoutRef<'div'> {
  title: string;
  description?: string;
  icon?: React.ReactNode;
  action?: React.ReactNode;
}

const EmptyState = React.forwardRef<HTMLDivElement, EmptyStateProps>(function EmptyState(
  { title, description, icon, action, className, role = 'status', ...props },
  ref,
) {
  return (
    <div
      ref={ref}
      role={role}
      data-slot="empty-state"
      className={cn(
        'tw:flex tw:flex-col tw:items-center tw:justify-center tw:gap-2 tw:rounded-[var(--radius-lg)] tw:border tw:border-[var(--border-subtle)] tw:bg-[var(--surface-input)] tw:px-6 tw:py-10 tw:text-center',
        className,
      )}
      {...props}
    >
      {icon ? (
        <span
          data-slot="empty-state-icon"
          aria-hidden="true"
          className="tw:text-[var(--ink-muted)]"
        >
          {icon}
        </span>
      ) : null}
      <div
        data-slot="empty-state-title"
        className="tw:text-sm tw:font-semibold tw:text-[var(--ink-primary)]"
      >
        {title}
      </div>
      {description ? (
        <p
          data-slot="empty-state-description"
          className="tw:m-0 tw:max-w-[36ch] tw:text-xs tw:leading-relaxed tw:text-[var(--ink-muted)]"
        >
          {description}
        </p>
      ) : null}
      {action ? (
        <div data-slot="empty-state-action" className="tw:mt-2">
          {action}
        </div>
      ) : null}
    </div>
  );
});

export { EmptyState };
