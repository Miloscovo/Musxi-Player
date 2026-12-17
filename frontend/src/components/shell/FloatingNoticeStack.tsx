import MessageAlerts, { type Message } from '../MessageAlerts';
import UpdateNotice from '../UpdateNotice';
import type { AppUpdates } from '../../composables/useAppUpdates';

export interface FloatingNoticeStackProps {
  compact: boolean;
  lyricsOpen: boolean;
  updates: AppUpdates;
  onUpdateDetails: () => void;
  messages: Record<string, Message>;
}

export default function FloatingNoticeStack({
  compact,
  lyricsOpen,
  updates,
  onUpdateDetails,
  messages,
}: FloatingNoticeStackProps) {
  return <>
    {!compact && !lyricsOpen && <UpdateNotice updates={updates} onDetails={onUpdateDetails} />}
    <MessageAlerts messages={messages} />
  </>;
}
