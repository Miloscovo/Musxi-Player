import * as React from 'react';
import { cn } from '@/lib/utils';

export interface SettingsCardProps extends React.ComponentPropsWithoutRef<'div'> {
  title?: React.ReactNode;
  description?: React.ReactNode;
  titleId?: string;
}

/**
 * Grouped L2 card container for settings sections.
 * NOTE: Renders title as <div> (never <h2>) because smoke.ts forbids <h2> inside
 * PlaybackSettings' .settings-content.
 */
const SettingsCard = React.forwardRef<HTMLDivElement, SettingsCardProps>(function SettingsCard(
  { title, description, titleId, className, children, ...props },
  ref,
) {
  return (
    <div
      ref={ref}
      data-slot="settings-card"
      className={cn('settings-card', className)}
      {...props}
    >
      {(title !== undefined || description !== undefined) && (
        <div data-slot="settings-card-header" className="settings-card-header">
          {title !== undefined && (
            <div id={titleId} data-slot="settings-card-title" className="settings-card-title">
              {title}
            </div>
          )}
          {description !== undefined && (
            <p data-slot="settings-card-description" className="settings-card-description">
              {description}
            </p>
          )}
        </div>
      )}
      <div data-slot="settings-card-body" className="settings-card-body">
        {children}
      </div>
    </div>
  );
});

export { SettingsCard };
