import { useCallback, useEffect, useRef, type ComponentProps } from 'react';
import { AnimatePresence, motion, useIsPresent } from 'motion/react';
import type { useLibrary } from '../../composables/useLibrary';
import LiquidGlassSurface from '../LiquidGlassSurface';
import QueueListContent from '../queue/QueueListContent';

export interface QueueDrawerProps {
  open: boolean;
  onClose: () => void;
  library: ReturnType<typeof useLibrary>;
  liquidGlass?: boolean;
}

const OTHER_OVERLAY_SELECTOR =
  '[role="dialog"], [role="alertdialog"], [data-slot="popover-content"]:not([data-queue-drawer]), [data-slot="context-menu-content"], [data-slot="select-content"]';

function DrawerBackdrop(props: ComponentProps<typeof motion.div>) {
  const present = useIsPresent();
  return <motion.div {...props} inert={!present} />;
}

function DrawerSurface(props: ComponentProps<typeof motion.aside>) {
  const present = useIsPresent();
  return <motion.aside {...props} inert={!present} />;
}

export default function QueueDrawer({
  open,
  onClose,
  library,
  liquidGlass,
}: QueueDrawerProps) {
  const drawerRef = useRef<HTMLElement>(null);

  const restoreFocusAndClose = useCallback(() => {
    const hadFocus = !!drawerRef.current?.contains(document.activeElement);
    onClose();
    if (hadFocus) {
      requestAnimationFrame(() => {
        document
          .querySelector<HTMLButtonElement>('.player [aria-label="播放列表"]')
          ?.focus({ preventScroll: true });
      });
    }
  }, [onClose]);

  useEffect(() => {
    if (!open) return;
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key !== 'Escape' || event.defaultPrevented) return;
      if (document.querySelector(OTHER_OVERLAY_SELECTOR)) return;
      event.preventDefault();
      event.stopPropagation();
      restoreFocusAndClose();
    };
    document.addEventListener('keydown', handleKeyDown);
    return () => document.removeEventListener('keydown', handleKeyDown);
  }, [open, restoreFocusAndClose]);

  const reducedMotion =
    typeof window !== 'undefined' &&
    window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  const transition = {
    duration: reducedMotion ? 0 : 0.2,
    ease: [0.22, 1, 0.36, 1] as const,
  };

  return (
    <AnimatePresence initial={false}>
      {open && (
        <DrawerBackdrop
          key="queue-drawer-backdrop"
          className="queue-drawer-backdrop"
          aria-hidden="true"
          initial={{ opacity: 0 }}
          animate={{ opacity: 1 }}
          exit={{ opacity: 0 }}
          transition={{ duration: reducedMotion ? 0 : 0.16 }}
          onMouseDown={event => event.preventDefault()}
          onClick={restoreFocusAndClose}
        />
      )}
      {open && (
        <DrawerSurface
          key="queue-drawer"
          ref={drawerRef}
          id="queue-drawer-panel"
          className="queue-panel queue-drawer"
          data-slot="popover-content"
          data-queue-drawer="true"
          aria-label="播放列表"
          initial={reducedMotion ? false : { opacity: 0, x: 18 }}
          animate={{ opacity: 1, x: 0 }}
          exit={reducedMotion ? { opacity: 0 } : { opacity: 0, x: 18 }}
          transition={transition}
        >
          {liquidGlass && <LiquidGlassSurface />}
          <QueueListContent
            library={library}
            open={open}
            onClose={restoreFocusAndClose}
          />
        </DrawerSurface>
      )}
    </AnimatePresence>
  );
}
