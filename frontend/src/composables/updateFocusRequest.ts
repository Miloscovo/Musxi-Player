export interface UpdateFocusEffectParams {
  focusRequest: number;
  completedRef: { current: number };
  unsupported: boolean;
  hasState: boolean;
  isDownloading: boolean;
  progressDismissed: boolean;
  clearDeferred: () => void;
  findTarget: () => { scrollIntoView: (options?: ScrollIntoViewOptions) => void } | null;
  onConsume?: (requestId: number) => void;
  scheduleFrame?: (cb: FrameRequestCallback) => number;
  cancelFrame?: (id: number) => void;
}

export function scheduleUpdateFocusEffect(params: UpdateFocusEffectParams): (() => void) | undefined {
  const {
    focusRequest,
    completedRef,
    unsupported,
    hasState,
    isDownloading,
    progressDismissed,
    clearDeferred,
    findTarget,
    onConsume,
    scheduleFrame = requestAnimationFrame,
    cancelFrame = cancelAnimationFrame,
  } = params;

  if (focusRequest <= 0 || focusRequest <= completedRef.current) return undefined;

  if (unsupported || (hasState && !isDownloading)) {
    completedRef.current = focusRequest;
    onConsume?.(focusRequest);
    return undefined;
  }

  if (!hasState) return undefined;

  if (progressDismissed) {
    clearDeferred();
    return undefined;
  }

  let cancelled = false;
  let innerFrame = 0;
  const outerFrame = scheduleFrame(() => {
    if (cancelled) return;
    innerFrame = scheduleFrame(() => {
      if (cancelled) return;
      const target = findTarget();
      if (!target) return;
      target.scrollIntoView({ block: 'nearest' });
      completedRef.current = focusRequest;
      onConsume?.(focusRequest);
    });
  });

  return () => {
    cancelled = true;
    cancelFrame(outerFrame);
    cancelFrame(innerFrame);
  };
}

export function createUpdateFocusRouteTracker() {
  let consumed = 0;
  let onUpdatesRoute = false;
  let seenOnUpdates = 0;

  return {
    pendingRequest(showUpdates: number): number {
      return showUpdates > consumed ? showUpdates : 0;
    },
    consume(requestId: number) {
      if (requestId > consumed) consumed = requestId;
    },
    syncRoute(isUpdatesRoute: boolean, showUpdates: number) {
      if (onUpdatesRoute && !isUpdatesRoute && seenOnUpdates > consumed) {
        consumed = seenOnUpdates;
      }
      onUpdatesRoute = isUpdatesRoute;
      if (isUpdatesRoute && showUpdates > seenOnUpdates) {
        seenOnUpdates = showUpdates;
      }
    },
  };
}
