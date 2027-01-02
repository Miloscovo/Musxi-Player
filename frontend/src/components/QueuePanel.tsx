import { useState, type ComponentProps } from 'react';
import { AnimatePresence, motion, useIsPresent } from 'motion/react';
import type { useLibrary } from '../composables/useLibrary';
import { useLowPowerMode } from '../composables/useLowPowerMode';
import PlayerControl from './PlayerControl';
import type { MessageAction } from './MessageAlerts';
import QueueListContent from './queue/QueueListContent';
import { Popover, PopoverContent, PopoverTrigger } from './ui/popover';

function QueueSurface(props: ComponentProps<typeof motion.div>) {
  const present = useIsPresent();
  return <motion.div {...props} inert={!present} />;
}

export interface QueuePanelProps {
  library: ReturnType<typeof useLibrary>;
  drawerOpen?: boolean;
  onToggleDrawer?: () => void;
  popoverSide?: 'top' | 'bottom';
  onNotice?: (notice: string | { text: string; action?: MessageAction }) => void;
}

export default function QueuePanel({
  library,
  drawerOpen,
  onToggleDrawer,
  popoverSide = 'top',
  onNotice,
}: QueuePanelProps) {
  const [open, setOpen] = useState(false);
  const [lowPowerMode] = useLowPowerMode();

  const triggerIcon = (
    <svg viewBox="0 0 24 24" aria-hidden="true">
      <path d="M4 5h12M4 10h12M4 15h7M17 14v7l5-3.5z" />
    </svg>
  );

  // Full App shell mounts a right-side QueueDrawer; keep Popover for standalone fixtures/smoke tests.
  if (onToggleDrawer) {
    return (
      <PlayerControl
        variant="unstyled"
        className="preview-control queue-control"
        aria-label="播放列表"
        aria-expanded={!!drawerOpen}
        aria-controls={drawerOpen ? 'queue-drawer-panel' : undefined}
        data-active={drawerOpen || undefined}
        title="播放列表"
        onClick={onToggleDrawer}
      >
        {triggerIcon}
      </PlayerControl>
    );
  }

  return (
    <Popover open={open} onOpenChange={setOpen}>
      <PopoverTrigger asChild>
        <PlayerControl
          variant="unstyled"
          className="preview-control queue-control"
          aria-label="播放列表"
          title="播放列表"
        >
          {triggerIcon}
        </PlayerControl>
      </PopoverTrigger>
      <AnimatePresence initial={false}>
        {open && (
          <PopoverContent
            forceMount
            asChild
            side={popoverSide}
            align="end"
            sideOffset={popoverSide === 'bottom' ? 16 : 48}
            className="queue-fade"
            aria-label="播放列表"
            onOpenAutoFocus={event => event.preventDefault()}
          >
            <QueueSurface
              initial={{ opacity: 0 }}
              animate={{ opacity: 1 }}
              exit={{ opacity: 0 }}
              transition={{
                duration:
                  lowPowerMode ||
                  (typeof window !== 'undefined' &&
                    window.matchMedia('(prefers-reduced-motion: reduce)').matches)
                    ? 0
                    : 0.15,
              }}
            >
              <QueueListContent library={library} open={open} onNotice={onNotice} />
            </QueueSurface>
          </PopoverContent>
        )}
      </AnimatePresence>
    </Popover>
  );
}
