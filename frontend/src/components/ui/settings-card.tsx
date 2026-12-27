import * as React from 'react';
import { cn } from '@/lib/utils';

export interface SettingsCardProps
  extends Omit<React.ComponentPropsWithoutRef<'div'>, 'title'> {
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
  const hasTitle = title !== undefined && title !== null && title !== false;
  const hasDescription = description !== undefined && description !== null && description !== false;
  return (
    <div
      ref={ref}
      data-slot="settings-card"
      className={cn('settings-card', className)}
      {...props}
    >
      {(hasTitle || hasDescription) && (
        <div data-slot="settings-card-header" className="settings-card-header">
          {hasTitle && (
            <div id={titleId} data-slot="settings-card-title" className="settings-card-title">
              {title}
            </div>
          )}
          {hasDescription && (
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
