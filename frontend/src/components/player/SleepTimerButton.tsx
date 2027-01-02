import { useCallback, useEffect, useState } from 'react';
import { native } from '../../native/client';
import type { SleepTimerState } from '../../native/library';
import PlayerControl from '../PlayerControl';
import { Button } from '../ui/button';
import { Popover, PopoverContent, PopoverTrigger } from '../ui/popover';

const PRESET_MINUTES = [15, 30, 45, 60] as const;

function formatRemaining(timer: SleepTimerState): string {
  if (timer.mode === 'end_of_track') return '本曲';
  if (timer.mode === 'minutes') {
    const mins = Math.max(1, Math.ceil(timer.remainingMs / 60000));
    return `${mins}m`;
  }
  return '';
}

export default function SleepTimerButton({
  popoverSide = 'top',
  onNotice,
}: {
  popoverSide?: 'top' | 'bottom';
  onNotice?: (text: string) => void;
}) {
  const [open, setOpen] = useState(false);
  const [timer, setTimer] = useState<SleepTimerState | null>(null);
  const [supported, setSupported] = useState(true);
  const [busy, setBusy] = useState(false);

  const loadTimer = useCallback(async (signal?: AbortSignal) => {
    try {
      const next = await native.library.getSleepTimer(signal);
      if (signal?.aborted) return;
      if (next === null) {
        setSupported(false);
        return;
      }
      setSupported(true);
      setTimer(next);
    } catch {
      // Ignore transient poll errors.
    }
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    void loadTimer(controller.signal);
    return () => controller.abort();
  }, [loadTimer]);

  useEffect(() => {
    if (!open && timer?.mode !== 'minutes') return;
    const interval = window.setInterval(() => {
      void loadTimer();
    }, open ? 5000 : 15000);
    return () => window.clearInterval(interval);
  }, [open, timer?.mode, loadTimer]);

  if (!supported) return null;

  const active = timer !== null && timer.mode !== 'off';
  const badge = timer ? formatRemaining(timer) : '';

  const apply = async (
    params: { mode: 'off' } | { mode: 'end_of_track' } | { mode: 'minutes'; minutes: number },
    message: string,
  ) => {
    if (busy) return;
    setBusy(true);
    try {
      const next = await native.library.setSleepTimer(params);
      if (next === null) {
        setSupported(false);
        return;
      }
      setTimer(next);
      setOpen(false);
      onNotice?.(message);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Popover open={open} onOpenChange={next => { setOpen(next); if (next) void loadTimer(); }}>
      <PopoverTrigger asChild>
        <PlayerControl
          variant="unstyled"
          className="sleep-timer-toggle"
          aria-label="定时关闭"
          aria-pressed={active}
          title={active ? `定时关闭：${timer?.mode === 'end_of_track' ? '播完当前曲停止' : `${badge} 后停止`}` : '定时关闭'}
        >
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="M20.5 14.3A8.5 8.5 0 0 1 9.7 3.5a8.5 8.5 0 1 0 10.8 10.8Z" />
          </svg>
          {active && badge && <span className="sleep-timer-badge" aria-hidden="true">{badge}</span>}
        </PlayerControl>
      </PopoverTrigger>
      <PopoverContent side={popoverSide} sideOffset={14} className="player-action-menu sleep-timer-popover" aria-label="定时关闭选项">
        <div className="sleep-timer-header">定时关闭</div>
        {PRESET_MINUTES.map(minutes => (
          <Button
            key={minutes}
            variant="unstyled"
            className="sleep-timer-option"
            disabled={busy}
            aria-pressed={timer?.mode === 'minutes' && Math.round(timer.remainingMs / 60000) === minutes}
            onClick={() => void apply({ mode: 'minutes', minutes }, `已设置 ${minutes} 分钟后暂停播放`)}
          >
            <span>{minutes} 分钟</span>
          </Button>
        ))}
        <Button
          variant="unstyled"
          className="sleep-timer-option"
          disabled={busy}
          aria-pressed={timer?.mode === 'end_of_track'}
          onClick={() => void apply({ mode: 'end_of_track' }, '将在本曲播放结束后暂停')}
        >
          <span>播完当前曲停止</span>
          {timer?.mode === 'end_of_track' && <span className="playback-chain-check" aria-hidden="true">✓</span>}
        </Button>
        {active && (
          <>
            <div className="playback-chain-divider" aria-hidden="true" />
            <Button
              variant="unstyled"
              className="sleep-timer-option"
              disabled={busy}
              onClick={() => void apply({ mode: 'off' }, '已取消定时关闭')}
            >
              <span>取消定时</span>
            </Button>
          </>
        )}
      </PopoverContent>
    </Popover>
  );
}
