import MessageAlerts, { type Message } from '../MessageAlerts';

export interface FloatingNoticeStackProps {
  messages: Record<string, Message>;
}

export default function FloatingNoticeStack({ messages }: FloatingNoticeStackProps) {
  return <MessageAlerts messages={messages} />;
}
