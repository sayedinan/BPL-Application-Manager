import { Button } from '@/components/ui/Button';
import { useUiText } from '@/lib/uiTextContext';

export function DisconnectedBanner({ onReconnect }: { onReconnect: () => void }) {
  const text = useUiText();
  return (
    <div
      role="alert"
      className="flex items-center justify-between gap-3 border-t border-warn/30 bg-warn-bg px-4 py-2 text-xs text-warn"
    >
      <span>WebSocket disconnected — still retrying every 30s.</span>
      <Button size="sm" variant="secondary" onClick={onReconnect}>
        {text('logFeed.button.reconnect')}
      </Button>
    </div>
  );
}
