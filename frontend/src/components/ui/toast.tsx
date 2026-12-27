import * as React from 'react';
import { cn } from '@/lib/utils';

export type ToastVariant = 'default' | 'destructive';

export interface ToastProps extends React.ComponentPropsWithoutRef<'div'> {
  variant?: ToastVariant;
}

const Toast = React.forwardRef<HTMLDivElement, ToastProps>(function Toast(
  { className, variant = 'default', role, ...props },
  ref,
) {
  return (
    <div
      ref={ref}
      data-slot="alert"
      data-toast=""
      data-variant={variant}
      role={role ?? (variant === 'destructive' ? 'alert' : 'status')}
      className={cn('message-alert', className)}
      {...props}
    />
  );
});

export interface ToastDescriptionProps extends React.ComponentPropsWithoutRef<'div'> {}

const ToastDescription = React.forwardRef<HTMLDivElement, ToastDescriptionProps>(
  function ToastDescription({ className, ...props }, ref) {
    return (
      <div
        ref={ref}
        data-slot="alert-description"
        data-toast-description=""
        className={cn('message-alert-description', className)}
        {...props}
      />
    );
  },
);

export { Toast, ToastDescription };
