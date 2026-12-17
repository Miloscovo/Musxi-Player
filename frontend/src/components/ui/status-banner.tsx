import * as React from 'react';
import { cn } from '@/lib/utils';

export type StatusBannerVariant = 'info' | 'warning' | 'danger' | 'empty';

export interface StatusBannerProps extends React.ComponentPropsWithoutRef<'div'> {
  variant?: StatusBannerVariant;
  title: string;
  description?: string;
  action?: React.ReactNode;
  icon?: React.ReactNode;
}

const VARIANT_CONTAINER_CLASS: Record<StatusBannerVariant, string> = {
  info: 'tw:border-[var(--state-info)]/30 tw:bg-[var(--surface-elevated)] tw:text-[var(--ink-primary)]',
  warning: 'tw:border-[var(--state-warning)]/35 tw:bg-[var(--surface-elevated)] tw:text-[var(--ink-primary)]',
  danger: 'tw:border-[var(--state-danger)]/40 tw:bg-[var(--surface-elevated)] tw:text-[var(--ink-primary)]',
  empty: 'tw:border-[var(--border-subtle)] tw:bg-[var(--surface-input)] tw:text-[var(--ink-primary)]',
};

const VARIANT_ICON_CLASS: Record<StatusBannerVariant, string> = {
  info: 'tw:text-[var(--state-info)]',
  warning: 'tw:text-[var(--state-warning)]',
  danger: 'tw:text-[var(--state-danger)]',
  empty: 'tw:text-[var(--ink-muted)]',
};

function DefaultVariantIcon({ variant }: { variant: StatusBannerVariant }) {
  if (variant === 'danger') {
    return (
      <svg viewBox="0 0 20 20" fill="none" aria-hidden="true" className="tw:size-5">
        <circle cx="10" cy="10" r="8" stroke="currentColor" strokeWidth="1.5" />
        <path
          d="M10 6v4.5m0 3h.01"
          stroke="currentColor"
          strokeWidth="1.75"
          strokeLinecap="round"
        />
      </svg>
    );
  }
  if (variant === 'warning') {
    return (
      <svg viewBox="0 0 20 20" fill="none" aria-hidden="true" className="tw:size-5">
        <path
          d="M10 3 18 16.5H2L10 3Z"
          stroke="currentColor"
          strokeWidth="1.5"
          strokeLinejoin="round"
        />
        <path
          d="M10 8v3.5m0 2.5h.01"
          stroke="currentColor"
          strokeWidth="1.75"
          strokeLinecap="round"
        />
      </svg>
    );
  }
  if (variant === 'empty') {
    return (
      <svg viewBox="0 0 20 20" fill="none" aria-hidden="true" className="tw:size-5">
        <rect x="3" y="4" width="14" height="12" rx="2" stroke="currentColor" strokeWidth="1.5" />
        <path
          d="M3 11h4l1.5 2h3L13 11h4"
          stroke="currentColor"
          strokeWidth="1.5"
          strokeLinejoin="round"
        />
      </svg>
    );
  }
  return (
    <svg viewBox="0 0 20 20" fill="none" aria-hidden="true" className="tw:size-5">
      <circle cx="10" cy="10" r="8" stroke="currentColor" strokeWidth="1.5" />
      <path
        d="M10 9v5m0-7.5h.01"
        stroke="currentColor"
        strokeWidth="1.75"
        strokeLinecap="round"
      />
    </svg>
  );
}

const StatusBanner = React.forwardRef<HTMLDivElement, StatusBannerProps>(function StatusBanner(
  { variant = 'info', title, description, action, icon, role, className, ...props },
  ref,
) {
  const resolvedRole = role ?? (variant === 'danger' ? 'alert' : 'status');

  return (
    <div
      ref={ref}
      role={resolvedRole}
      data-slot="status-banner"
      data-variant={variant}
      className={cn(
        'tw:flex tw:items-start tw:gap-3 tw:rounded-[var(--radius-md)] tw:border tw:px-3.5 tw:py-3 tw:text-sm',
        VARIANT_CONTAINER_CLASS[variant],
        className,
      )}
      {...props}
    >
      <span
        data-slot="status-banner-icon"
        aria-hidden="true"
        className={cn('tw:mt-0.5 tw:shrink-0', VARIANT_ICON_CLASS[variant])}
      >
        {icon ?? <DefaultVariantIcon variant={variant} />}
      </span>
      <div className="tw:min-w-0 tw:flex-1 tw:flex tw:flex-col tw:gap-1">
        <div
          data-slot="status-banner-title"
          className="tw:font-semibold tw:leading-snug tw:text-[var(--ink-primary)]"
        >
          {title}
        </div>
        {description ? (
          <p
            data-slot="status-banner-description"
            className="tw:m-0 tw:text-xs tw:leading-relaxed tw:text-[var(--ink-muted)]"
          >
            {description}
          </p>
        ) : null}
      </div>
      {action ? (
        <div data-slot="status-banner-action" className="tw:shrink-0 tw:self-center">
          {action}
        </div>
      ) : null}
    </div>
  );
});

export { StatusBanner };
