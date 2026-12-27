import { useLayoutEffect, useRef, useState } from 'react';

export function useInlineSeek(
  trackId: string,
  canSeek: boolean,
  durationMs: number,
  onSeek: (positionMs: number) => void | Promise<void>,
  visible = true,
) {
  const [inlineSeekDraft, setDraft] = useState<number | null>(null);
  const inlineSeekInput = useRef<HTMLInputElement>(null);
  const revision = useRef(0);
  const onSeekRef = useRef(onSeek);
  onSeekRef.current = onSeek;

  function updateDraft(value: number | null) {
    ++revision.current;
    setDraft(value);
  }

  useLayoutEffect(() => {
    const input = inlineSeekInput.current;
    setDraft(null);
    if (!input || !visible || !canSeek) return;
    const commit = async () => {
      const target = Number(input.value);
      const request = ++revision.current;
      setDraft(target);
      try {
        await onSeekRef.current(target);
      } finally {
        // A newer drag or a different track owns the displayed position now.
        if (request === revision.current) setDraft(null);
      }
    };
    input.addEventListener('change', commit);
    return () => {
      ++revision.current;
      input.removeEventListener('change', commit);
    };
  }, [trackId, canSeek, durationMs, visible]);

  return { inlineSeekDraft, inlineSeekInput, updateDraft, cancelDraft: () => updateDraft(null) };
}
