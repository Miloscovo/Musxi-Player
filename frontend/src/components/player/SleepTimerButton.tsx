import { useEffect, useState } from 'react';
import { formatUserError } from '../../lib/formatUserError';
import type { SleepTimerState } from '../../native/library';
import { usePlayerMeta } from '../../stores/playerStore';
import { sleepTimerStore, useSleepTimer, type SleepTimerParams } from '../../stores/sleepTimerStore';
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
  const { timer, supported, busy } = useSleepTimer();
  const trackKey = usePlayerMeta(meta => `${meta.state?.trackId || ''}:${meta.state?.playing ? '1' : '0'}`);

  useEffect(() => {
    if (!open && timer?.mode !== 'minutes' && timer?.mode !== 'end_of_track') return;
    const interval = window.setInterval(() => {
      void sleepTimerStore.refresh();
    }, open ? 5000 : 15000);
    return () => window.clearInterval(interval);
  }, [open, timer?.mode]);

  useEffect(() => {
    if (timer?.mode !== 'end_of_track') return;
    const controller = new AbortController();
    void sleepTimerStore.refresh(controller.signal);
    return () => controller.abort();
  }, [trackKey, timer?.mode]);

  if (!supported) return null;

  const active = timer !== null && timer.mode !== 'off';
  const badge = timer ? formatRemaining(timer) : '';

  const apply = async (params: SleepTimerParams, message: string) => {
    if (busy) return;
    try {
      const result = await sleepTimerStore.setTimer(params);
      if (result.status === 'busy') return;
      if (result.status === 'unsupported') {
        onNotice?.('当前版本不支持定时关闭');
        return;
      }
      setOpen(false);
      onNotice?.(message);
    } catch (error) {
      onNotice?.(formatUserError(error, '设置定时关闭失败', 96));
    }
  };

  return (
    <Popover open={open} onOpenChange={next => { setOpen(next); if (next) void sleepTimerStore.refresh(); }}>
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
