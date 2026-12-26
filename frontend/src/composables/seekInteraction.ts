export function normalizeSeekMs(value: number, maxMs: number): number {
  const safeMax = Number.isFinite(maxMs) ? Math.max(0, Math.round(maxMs)) : 0;
  const safeVal = Number.isFinite(value) ? Math.round(value) : 0;
  return Math.min(safeMax, Math.max(0, safeVal));
}

export interface SeekKeyEvent {
  key: string;
  code?: string;
  keyCode?: number;
  ctrlKey?: boolean;
  altKey?: boolean;
  metaKey?: boolean;
  shiftKey?: boolean;
  defaultPrevented?: boolean;
  isComposing?: boolean;
  repeat?: boolean;
}

export function resolveSeekKeyTarget(key: string, currentMs: number, maxMs: number): number | null {
  switch (key) {
    case 'ArrowLeft':
    case 'ArrowDown':
      return normalizeSeekMs(currentMs - 5000, maxMs);
    case 'ArrowRight':
    case 'ArrowUp':
      return normalizeSeekMs(currentMs + 5000, maxMs);
    case 'Home':
      return 0;
    case 'End':
      return normalizeSeekMs(maxMs, maxMs);
    default:
      return null;
  }
}

interface PendingNativeKeyStep {
  direction: 1 | -1;
  baselineMs: number;
  inputValue: number | null;
  token: number;
}

export function createSeekDragGuard() {
  let activeTrackId: string | null = null;
  let invalidated = false;
  let nativeKeyStep: PendingNativeKeyStep | null = null;
  let nativeKeyToken = 0;
  let nativeKeyTimer: ReturnType<typeof setTimeout> | undefined;

  function clearNativeKeyStep() {
    nativeKeyStep = null;
    if (nativeKeyTimer !== undefined) {
      clearTimeout(nativeKeyTimer);
      nativeKeyTimer = undefined;
    }
  }

  return {
    beginDrag(trackId: string) {
      clearNativeKeyStep();
      activeTrackId = trackId;
      invalidated = false;
    },
    beginNativeKeyStep(direction: 1 | -1, baselineMs: number, maxMs: number) {
      clearNativeKeyStep();
      const safeMax = Number.isFinite(maxMs) ? Math.max(0, Math.round(maxMs)) : 0;
      const safeBaseline = normalizeSeekMs(baselineMs, safeMax);
      if ((direction === 1 && safeBaseline >= safeMax) || (direction === -1 && safeBaseline <= 0)) {
        return;
      }
      const token = ++nativeKeyToken;
      nativeKeyStep = { direction, baselineMs: safeBaseline, inputValue: null, token };
      nativeKeyTimer = setTimeout(() => {
        if (nativeKeyStep?.token === token) clearNativeKeyStep();
      }, 0);
      (nativeKeyTimer as { unref?: () => void } | undefined)?.unref?.();
    },
    clearNativeKeyStep,
    onTrackChange(nextTrackId: string): boolean {
      clearNativeKeyStep();
      if (activeTrackId !== null && activeTrackId !== nextTrackId) {
        activeTrackId = null;
        invalidated = true;
        return true;
      }
      return false;
    },
    canAcceptInput(currentTrackId: string, valueMs?: number): boolean {
      if (nativeKeyStep !== null && valueMs !== undefined) {
        const matchesDirection = (nativeKeyStep.direction === 1 && valueMs > nativeKeyStep.baselineMs)
          || (nativeKeyStep.direction === -1 && valueMs < nativeKeyStep.baselineMs);
        if (matchesDirection) {
          nativeKeyStep.inputValue = valueMs;
          return true;
        }
      }
      if (invalidated) return false;
      if (activeTrackId !== null && activeTrackId !== currentTrackId) {
        activeTrackId = null;
        invalidated = true;
        return false;
      }
      return true;
    },
    consumeCommit(currentTrackId: string, valueMs?: number): boolean {
      if (nativeKeyStep !== null) {
        const matchesNativeKey = nativeKeyStep.inputValue !== null
          && valueMs !== undefined
          && valueMs === nativeKeyStep.inputValue;
        clearNativeKeyStep();
        if (matchesNativeKey) {
          return true;
        }
      }
      if (invalidated) {
        invalidated = false;
        activeTrackId = null;
        return false;
      }
      if (activeTrackId !== null && activeTrackId !== currentTrackId) {
        invalidated = false;
        activeTrackId = null;
        return false;
      }
      activeTrackId = null;
      invalidated = false;
      return true;
    },
    cancelDrag(): boolean {
      clearNativeKeyStep();
      const hadActiveDrag = activeTrackId !== null;
      if (activeTrackId !== null || invalidated) {
        activeTrackId = null;
        invalidated = true;
      }
      return hadActiveDrag;
    },
  };
}

export interface SeekBarControllerDeps {
  getTrackId: () => string;
  getMaxMs: () => number;
  getDisplayedMs: () => number;
  canSeek: () => boolean;
  cancelWheel: () => void;
  setDraft: (ms: number | null) => void;
  bumpSeq: () => void;
  commit: (ms: number) => void;
  isAppShortcut?: (event: SeekKeyEvent) => boolean;
}

export function createSeekBarController(deps: SeekBarControllerDeps) {
  const guard = createSeekDragGuard();

  return {
    handlePointerDown() {
      if (deps.getMaxMs() > 0) {
        guard.beginDrag(deps.getTrackId());
      }
    },
    handleTrackChange(nextTrackId: string): boolean {
      const invalidatedActiveDrag = guard.onTrackChange(nextTrackId);
      deps.cancelWheel();
      deps.bumpSeq();
      deps.setDraft(null);
      return invalidatedActiveDrag;
    },
    handlePointerCancel(): boolean {
      const cancelledActiveDrag = guard.cancelDrag();
      deps.bumpSeq();
      deps.setDraft(null);
      return cancelledActiveDrag;
    },
    handleKeyDown(event: SeekKeyEvent): boolean {
      if (!deps.canSeek() || event.defaultPrevented || event.isComposing) return false;
      if (event.ctrlKey || event.altKey || event.metaKey || event.shiftKey) return false;
      if (deps.isAppShortcut?.(event)) return false;
      if (event.key === 'PageUp' || event.key === 'PageDown') {
        const maxMs = deps.getMaxMs();
        const baselineMs = normalizeSeekMs(deps.getDisplayedMs(), maxMs);
        deps.cancelWheel();
        guard.beginNativeKeyStep(event.key === 'PageUp' ? 1 : -1, baselineMs, maxMs);
        return false;
      }
      const next = resolveSeekKeyTarget(event.key, deps.getDisplayedMs(), deps.getMaxMs());
      if (next === null) return false;
      guard.clearNativeKeyStep();
      deps.cancelWheel();
      deps.setDraft(next);
      deps.commit(next);
      return true;
    },
    handleInput(rawValue: number) {
      const normalized = normalizeSeekMs(rawValue, deps.getMaxMs());
      if (!guard.canAcceptInput(deps.getTrackId(), normalized)) return;
      deps.bumpSeq();
      deps.setDraft(normalized);
    },
    handleNativeChange(rawValue: number) {
      const normalized = normalizeSeekMs(rawValue, deps.getMaxMs());
      if (!guard.consumeCommit(deps.getTrackId(), normalized)) return;
      deps.commit(normalized);
    },
  };
}
