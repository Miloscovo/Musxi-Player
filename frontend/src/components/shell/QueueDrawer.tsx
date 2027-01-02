import { useCallback, useEffect, useLayoutEffect, useRef, type ComponentProps } from 'react';
import { AnimatePresence, motion, useIsPresent } from 'motion/react';
import type { useLibrary } from '../../composables/useLibrary';
import { useLowPowerMode } from '../../composables/useLowPowerMode';
import LiquidGlassSurface from '../LiquidGlassSurface';
import type { MessageAction } from '../MessageAlerts';
import QueueListContent from '../queue/QueueListContent';

export interface QueueDrawerProps {
  open: boolean;
  overlay?: boolean;
  onClose: () => void;
  library: ReturnType<typeof useLibrary>;
  liquidGlass?: boolean;
  onNotice?: (notice: string | { text: string; action?: MessageAction }) => void;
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
  overlay,
  onClose,
  library,
  liquidGlass,
  onNotice,
}: QueueDrawerProps) {
  const drawerRef = useRef<HTMLElement>(null);
  const restoreFocus = useRef(false);

  useLayoutEffect(() => {
    const drawer = drawerRef.current;
    if (open) {
      restoreFocus.current = false;
      if (overlay && drawer && !drawer.contains(document.activeElement) && !document.querySelector(OTHER_OVERLAY_SELECTOR)) {
        drawer.querySelector<HTMLButtonElement>('.queue-close')?.focus({ preventScroll: true });
      }
      return;
    }
    if (!restoreFocus.current) return;
    restoreFocus.current = false;
    for (const selector of ['.player .queue-control', '.lyrics-player-expand', '.lyrics-close']) {
      const target = document.querySelector<HTMLButtonElement>(selector);
      if (!target || target.disabled || target.closest('[inert]')) continue;
      const visible = typeof target.checkVisibility === 'function'
        ? target.checkVisibility({ visibilityProperty: true })
        : target.getClientRects().length > 0 && getComputedStyle(target).visibility === 'visible';
      if (visible) {
        target.focus({ preventScroll: true });
        break;
      }
    }
  }, [open, overlay]);

  const restoreFocusAndClose = useCallback(() => {
    restoreFocus.current = !!overlay || !!drawerRef.current?.contains(document.activeElement);
    onClose();
  }, [onClose, overlay]);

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

  const [lowPowerMode] = useLowPowerMode();
  const reducedMotion =
    lowPowerMode ||
    (typeof window !== 'undefined' &&
      window.matchMedia('(prefers-reduced-motion: reduce)').matches);
  useEffect(() => {
    if (reducedMotion && drawerRef.current) delete drawerRef.current.dataset.animating;
  }, [reducedMotion]);
  const transition = {
    duration: reducedMotion ? 0 : 0.22,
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
          initial={reducedMotion ? false : { opacity: 0, x: 28 }}
          animate={{ opacity: 1, x: 0 }}
          exit={reducedMotion ? { opacity: 0 } : { opacity: 0, x: 28 }}
          transition={transition}
          onAnimationStart={() => {
            if (!reducedMotion && drawerRef.current) drawerRef.current.dataset.animating = 'true';
          }}
          onAnimationComplete={() => {
            if (drawerRef.current) delete drawerRef.current.dataset.animating;
          }}
        >
          {liquidGlass && <LiquidGlassSurface />}
          <QueueListContent
            library={library}
            open={open}
            onClose={restoreFocusAndClose}
            onNotice={onNotice}
          />
        </DrawerSurface>
      )}
    </AnimatePresence>
  );
}
