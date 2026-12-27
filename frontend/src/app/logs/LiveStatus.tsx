import { useUiText } from '@/lib/uiTextContext';

export const FAILED_ATTEMPTS_BEFORE_BANNER = 10;

export function LiveStatus({ reconnectAttempt }: { reconnectAttempt: number }) {
  const text = useUiText();
  const showBanner = reconnectAttempt >= FAILED_ATTEMPTS_BEFORE_BANNER;
  // Say so as soon as the connection is retrying, not only after ten failed attempts.
  const reconnecting = reconnectAttempt >= 1 && !showBanner;
  return (
    <span
      role="status"
      className={`flex items-center gap-1.5 text-xs ${showBanner ? 'text-danger' : reconnecting ? 'text-warn' : 'text-muted'}`}
    >
      <span
        className={`h-1.5 w-1.5 rounded-full ${showBanner ? 'bg-danger' : reconnecting ? 'bg-warn' : 'bg-ok animate-pulse-soft'}`}
        aria-hidden="true"
      />
      {showBanner ? text('logFeed.disconnected') : reconnecting ? text('logFeed.reconnecting') : text('logFeed.live')}
    </span>
  );
}
