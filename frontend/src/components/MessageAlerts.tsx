import { useEffect, useRef, useState } from 'react';
import { Button } from './ui/button';
import { Toast, ToastDescription } from './ui/toast';

export type MessageAction = { label: string; onClick: () => void };
export type Message = { text: string; error?: boolean; token?: string; action?: MessageAction };
type VisibleMessage = Message & { id: number };

function TimedAlert({ message, onExpire }: { message: VisibleMessage; onExpire: (id: number) => void }) {
  const toastRef = useRef<HTMLDivElement>(null);
  const remainingRef = useRef(message.action ? 6000 : 3000);
  const startRef = useRef(0);
  const timerRef = useRef<number | undefined>(undefined);
  const pausedRef = useRef(false);

  const startTimer = () => {
    if (timerRef.current !== undefined) window.clearTimeout(timerRef.current);
    startRef.current = performance.now();
    timerRef.current = window.setTimeout(() => {
      timerRef.current = undefined;
      onExpire(message.id);
    }, Math.max(0, remainingRef.current));
  };

  useEffect(() => {
    if (toastRef.current?.matches(':hover')) {
      pausedRef.current = true;
    } else {
      pausedRef.current = false;
      startTimer();
    }
    return () => {
      if (timerRef.current !== undefined) {
        window.clearTimeout(timerRef.current);
        timerRef.current = undefined;
      }
    };
  }, [message.id, onExpire]);

  function handleMouseEnter() {
    if (pausedRef.current) return;
    pausedRef.current = true;
    if (timerRef.current !== undefined) {
      window.clearTimeout(timerRef.current);
      timerRef.current = undefined;
      remainingRef.current = Math.max(0, remainingRef.current - (performance.now() - startRef.current));
    }
  }

  function handleMouseLeave() {
    if (!pausedRef.current) return;
    pausedRef.current = false;
    startTimer();
  }

  return <Toast
    ref={toastRef}
    variant={message.error ? 'destructive' : 'default'}
    role={message.error ? 'alert' : 'status'}
    onMouseEnter={handleMouseEnter}
    onMouseLeave={handleMouseLeave}
  >
    <ToastDescription className="message-alert-body">
      <span>{message.text}</span>
      {message.action && (
        <Button
          variant="unstyled"
          type="button"
          className="message-alert-action"
          onClick={() => {
            message.action?.onClick();
            onExpire(message.id);
          }}
        >
          {message.action.label}
        </Button>
      )}
    </ToastDescription>
  </Toast>;
}

export default function MessageAlerts({ messages }: { messages: Record<string, Message> }) {
  const previous = useRef<Record<string, Message>>({});
  const nextId = useRef(0);
  const [visible, setVisible] = useState<VisibleMessage[]>([]);
  const expire = useRef((id: number) => setVisible(items => items.filter(item => item.id !== id))).current;
  useEffect(() => {
    const changed = Object.entries(messages).filter(([source, message]) => message.text &&
      (message.text !== previous.current[source]?.text || message.token !== previous.current[source]?.token));
    previous.current = messages;
    if (!changed.length) return;
    const added = changed.map(([, message]) => ({ ...message, id: ++nextId.current }));
    setVisible(items => [...items, ...added].filter((item, index, all) =>
      !all.slice(index + 1).some(other => other.text === item.text)).slice(-3));
  }, [messages]);
  return <div className="message-alerts" aria-label="消息提示">
    {visible.map(message => <TimedAlert key={message.id} message={message} onExpire={expire} />)}
  </div>;
}
