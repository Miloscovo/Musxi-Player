export interface WheelRangeOptions {
  invert?: boolean;
  container?: EventTarget | null;
  onCancel?: () => void;
  cancelRef?: { current: (() => void) | null };
}

// Keep a burst's target until the command completes, rather than accumulating from stale player events.
export function bindWheelRange(
  input: HTMLInputElement,
  commit: (value: number) => Promise<unknown>,
  draft: (value: number | null) => void,
  position: () => number | null,
  step: number,
  tolerance: number,
  options?: WheelRangeOptions,
) {
  let target: number | null = null;
  let timer: ReturnType<typeof setTimeout> | undefined;
  let frame = 0;
  let displayed = Number(input.value), from = displayed, started = 0;
  let completed = false;
  let revision = 0;
  const invert = !!options?.invert;
  const wheelTarget = options?.container ?? input;
  function cancel(notify = true) {
    const active = target !== null;
    clearTimeout(timer); cancelAnimationFrame(frame); frame = 0; target = null; ++revision;
    if (active) draft(null);
    if (notify) options?.onCancel?.();
  }
  const handleUserCancel = () => cancel(true);
  if (options?.cancelRef) options.cancelRef.current = handleUserCancel;
  function animate(now: number) {
    const progress = Math.min(1, (now - started) / 160);
    displayed = from + (target! - from) * (1 - (1 - progress) ** 3);
    draft(displayed);
    const actual = position();
    // Hand off only after native state catches up; failed commands must not leave a frozen preview.
    if (progress === 1 && completed && ((actual !== null && Math.abs(actual - target!) < tolerance) || now - started > 2000)) cancel(false);
    else frame = requestAnimationFrame(animate);
  }
  function wheel(event: Event) {
    const wheelEvent = event as WheelEvent;
    if (input.disabled || !wheelEvent.deltaY || wheelEvent.ctrlKey || wheelEvent.metaKey) return;
    wheelEvent.preventDefault();
    if (target === null) displayed = Number(input.value);
    from = displayed; started = performance.now(); completed = false;
    const rawDir = wheelEvent.deltaY > 0 ? 1 : -1;
    const dir = invert ? -rawDir : rawDir;
    const rawTarget = Math.max(Number(input.min), Math.min(Number(input.max),
      (target ?? Number(input.value)) + dir * step));
    target = Number.isInteger(step) ? Math.round(rawTarget) : rawTarget;
    cancelAnimationFrame(frame); frame = requestAnimationFrame(animate);
    const current = ++revision;
    clearTimeout(timer);
    timer = setTimeout(async () => {
      if (target === null || revision !== current) return;
      const value = Number.isInteger(step) ? Math.round(target) : target;
      try { await commit(value); }
      finally { if (revision === current) completed = true; }
    }, 80);
  }
  const controls = input.parentElement ?? input;
  wheelTarget.addEventListener('wheel', wheel, { passive: false });
  controls.addEventListener('pointerdown', handleUserCancel);
  controls.addEventListener('click', handleUserCancel);
  input.addEventListener('change', handleUserCancel);
  return () => {
    cancel(true);
    if (options?.cancelRef && options.cancelRef.current === handleUserCancel) {
      options.cancelRef.current = null;
    }
    wheelTarget.removeEventListener('wheel', wheel);
    controls.removeEventListener('pointerdown', handleUserCancel);
    controls.removeEventListener('click', handleUserCancel);
    input.removeEventListener('change', handleUserCancel);
  };
}
