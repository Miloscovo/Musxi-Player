import * as React from 'react';
import { cn } from '@/lib/utils';

export interface SkeletonProps extends React.ComponentPropsWithoutRef<'div'> {}

const Skeleton = React.forwardRef<HTMLDivElement, SkeletonProps>(function Skeleton(
  { className, ...props },
  ref,
) {
  return (
    <div
      ref={ref}
      aria-hidden="true"
      data-slot="skeleton"
      className={cn('ui-skeleton', className)}
      {...props}
    />
  );
});

export { Skeleton };
