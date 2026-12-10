// One application's live log, shown on its page. Loading and following the newest line are in `logs/`.
import { useState } from 'react';
import { Button } from '@/components/ui/Button';
import { useToast } from '@/components/ui/Toast';
import { DisconnectedBanner } from '../logs/DisconnectedBanner';
import { JumpToLatest } from '../logs/JumpToLatest';
import { FAILED_ATTEMPTS_BEFORE_BANNER, LiveStatus } from '../logs/LiveStatus';
import { useFollowBottom } from '../logs/useFollowBottom';
import { useLogFeed } from '../logs/useLogFeed';

// Stable, so useFollowBottom does not re-run its scroll effect on every render.
const NO_AUDIT_ROWS: never[] = [];

export function AppLogs({ applicationId }: { applicationId: number }) {
  const toast = useToast();
  // Bumped by "Reconnect now" to start over with a fresh client.
  const [connectionNonce, setConnectionNonce] = useState(0);

  const { lines, historyError, historyLoading, reconnectAttempt } = useLogFeed(
    'application',
    applicationId,
    connectionNonce,
    () => setAutoFollow(true),
  );
  const { scrollRef, contentRef, autoFollow, setAutoFollow, handleScroll, scrollToBottom } = useFollowBottom(
    lines,
    NO_AUDIT_ROWS,
    'application',
  );

  async function copyLines() {
    try {
      await navigator.clipboard.writeText(lines.join('\n'));
      toast.push('success', `Copied ${lines.length} log ${lines.length === 1 ? 'line' : 'lines'}.`);
    } catch {
      toast.push('error', "Couldn't copy to the clipboard. Select the text and copy it instead.");
    }
  }

  return (
    <div>
      <div className="flex flex-wrap items-center justify-between gap-2 border-b border-rule px-4 py-3">
        <Button size="sm" variant="secondary" onClick={() => void copyLines()} disabled={lines.length === 0}>
          Copy log
        </Button>
        <LiveStatus reconnectAttempt={reconnectAttempt} />
      </div>

      {historyError && (
        <p role="alert" className="border-b border-danger/30 bg-danger-bg px-4 py-2 text-sm text-danger">
          {historyError}
        </p>
      )}

      <div className="relative">
        <div
          ref={scrollRef}
          onScroll={handleScroll}
          tabIndex={0}
          aria-label="Application log output"
          className="h-[60vh] min-h-[20rem] overflow-y-auto bg-brand-950"
        >
          {/* Measured by the ResizeObserver in `useFollowBottom` to keep following as content grows. */}
          <div ref={contentRef}>
            <pre className="whitespace-pre-wrap break-all px-4 py-3 font-mono text-xs leading-relaxed text-brand-100">
              {lines.length > 0 ? lines.join('\n') : historyLoading ? 'Loading log…' : 'No log lines yet.'}
            </pre>
          </div>
        </div>

        {!autoFollow && (
          <JumpToLatest
            onClick={() => {
              setAutoFollow(true);
              scrollToBottom();
            }}
          />
        )}
      </div>

      {reconnectAttempt >= FAILED_ATTEMPTS_BEFORE_BANNER && (
        <DisconnectedBanner onReconnect={() => setConnectionNonce((n) => n + 1)} />
      )}
    </div>
  );
}
