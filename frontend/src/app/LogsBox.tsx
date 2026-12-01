// The log viewer: the audit log or one application's log, live. Loading and following the newest line are
// in `logs/`.
import { useEffect, useMemo, useState } from 'react';
import { api } from '@/api/client';
import { API } from '@/api/endpoints';
import { AuditList, AuditListHeader } from '@/app/AuditList';
import {
  EMPTY_AUDIT_FILTERS,
  filterAuditRows,
  filterOptions,
  hasActiveFilters,
  isReversedRange,
  type AuditFilters,
} from '@/app/auditFormat';
import { Button } from '@/components/ui/Button';
import { Select } from '@/components/ui/Field';
import { useToast } from '@/components/ui/Toast';
import { AuditFilterBar } from './logs/AuditFilterBar';
import type { ApplicationSummary, LogSource } from './logs/types';
import { useFollowBottom } from './logs/useFollowBottom';
import { useLogFeed } from './logs/useLogFeed';

const FAILED_ATTEMPTS_BEFORE_BANNER = 10;

export function LogsBox({ role }: { role?: string }) {
  const toast = useToast();
  const canViewAudit = role === 'SYS_ADMIN' || role === 'ADMIN';
  const [apps, setApps] = useState<ApplicationSummary[]>([]);
  const [source, setSource] = useState<LogSource>(canViewAudit ? 'audit' : 'application');
  const [selectedAppId, setSelectedAppId] = useState<number | null>(null);
  const [filters, setFilters] = useState<AuditFilters>(EMPTY_AUDIT_FILTERS);
  // Bumped by "Reconnect now" to start over with a fresh client.
  const [connectionNonce, setConnectionNonce] = useState(0);

  // Audit Log is always global — every user, every app, chronologically.
  // The app list below is only used to populate the per-app Application
  // Log options in the dropdown; it never scopes the audit fetch.
  useEffect(() => {
    let cancelled = false;
    async function loadApps() {
      try {
        const list = await api.get<ApplicationSummary[]>(API.APPLICATIONS.LIST);
        if (cancelled) return;
        setApps(list);
        setSelectedAppId((prev) => (prev === null && list.length > 0 ? list[0].id : prev));
      } catch {
        // app list failure only limits the Application Log options —
        // Audit Log (if permitted) still works without it
      }
    }
    void loadApps();
    return () => {
      cancelled = true;
    };
  }, []);

  const { lines, auditRows, auditTotal, historyError, historyLoading, reconnectAttempt } = useLogFeed(
    source,
    selectedAppId,
    connectionNonce,
    () => setAutoFollow(true),
  );

  const showBanner = reconnectAttempt >= FAILED_ATTEMPTS_BEFORE_BANNER;
  // Say so as soon as the connection is retrying, not only after ten failed attempts.
  const reconnecting = reconnectAttempt >= 1 && !showBanner;

  const visibleAudit = useMemo(() => filterAuditRows(auditRows, filters), [auditRows, filters]);
  const options = useMemo(() => filterOptions(auditRows), [auditRows]);
  const { scrollRef, contentRef, autoFollow, setAutoFollow, handleScroll, scrollToBottom } = useFollowBottom(
    lines,
    visibleAudit,
    source,
  );

  const selectValue = source === 'audit' ? 'audit' : selectedAppId !== null ? `app-${selectedAppId}` : '';

  function handleSelectChange(value: string) {
    setFilters(EMPTY_AUDIT_FILTERS);
    if (value === 'audit') {
      setSource('audit');
    } else if (value.startsWith('app-')) {
      setSource('application');
      setSelectedAppId(Number(value.slice(4)));
    }
  }

  async function copyLines() {
    try {
      await navigator.clipboard.writeText(lines.join('\n'));
      toast.push('success', `Copied ${lines.length} log ${lines.length === 1 ? 'line' : 'lines'}.`);
    } catch {
      toast.push('error', "Couldn't copy to the clipboard. Select the text and copy it instead.");
    }
  }

  const setFilter = (patch: Partial<AuditFilters>) => setFilters((f) => ({ ...f, ...patch }));
  const filtering = hasActiveFilters(filters);

  return (
    <div>
      <div className="flex flex-wrap items-center justify-between gap-2 border-b border-rule px-4 py-3">
        <Select
          aria-label="Log source"
          value={selectValue}
          onChange={(e) => handleSelectChange(e.target.value)}
          className="!w-auto py-1.5 text-xs font-medium"
        >
          {canViewAudit && <option value="audit">Audit log</option>}
          {apps.map((app) => (
            <option key={app.id} value={`app-${app.id}`}>
              {app.name} — Application log
            </option>
          ))}
        </Select>
        <div className="flex items-center gap-3">
          {source === 'application' && (
            <Button size="sm" variant="secondary" onClick={() => void copyLines()} disabled={lines.length === 0}>
              Copy log
            </Button>
          )}
          <span
            role="status"
            className={`flex items-center gap-1.5 text-xs ${showBanner ? 'text-danger' : reconnecting ? 'text-warn' : 'text-muted'}`}
          >
            <span
              className={`h-1.5 w-1.5 rounded-full ${showBanner ? 'bg-danger' : reconnecting ? 'bg-warn' : 'bg-ok animate-pulse-soft'}`}
              aria-hidden="true"
            />
            {showBanner ? 'Disconnected' : reconnecting ? 'Reconnecting…' : 'Live'}
          </span>
        </div>
      </div>

      {source === 'audit' && (
        <AuditFilterBar
          filters={filters}
          options={options}
          shown={visibleAudit.length}
          loaded={auditRows.length}
          total={auditTotal}
          filtering={filtering}
          onChange={setFilter}
          onClear={() => setFilters(EMPTY_AUDIT_FILTERS)}
        />
      )}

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
          aria-label={source === 'audit' ? 'Audit log entries' : 'Application log output'}
          className={`h-[60vh] min-h-[20rem] overflow-y-auto ${source === 'audit' ? 'bg-panel' : 'bg-brand-950'}`}
        >
          {/* Measured by the ResizeObserver in `useFollowBottom` to keep following as content grows. */}
          <div ref={contentRef}>
            {source === 'audit' ? (
              <>
                <AuditListHeader />
                {visibleAudit.length > 0 ? (
                  <AuditList rows={visibleAudit} />
                ) : (
                  <p className="px-4 py-10 text-center text-sm text-muted">
                    {historyLoading
                      ? 'Loading entries…'
                      : isReversedRange(filters)
                        ? 'The From date is after the To date. Change one of them to see entries.'
                        : filtering
                          ? 'No entries match these filters.'
                          : 'No audit entries yet.'}
                  </p>
                )}
              </>
            ) : (
              <pre className="whitespace-pre-wrap break-all px-4 py-3 font-mono text-xs leading-relaxed text-brand-100">
                {lines.length > 0 ? lines.join('\n') : historyLoading ? 'Loading log…' : 'No log lines yet.'}
              </pre>
            )}
          </div>
        </div>

        {!autoFollow && (
          <button
            onClick={() => {
              setAutoFollow(true);
              scrollToBottom();
            }}
            className="absolute bottom-3 left-1/2 inline-flex -translate-x-1/2 items-center gap-1.5 rounded-full bg-brand-600 px-3 py-1.5 text-xs font-medium text-white shadow-popover transition-theme hover:bg-brand-700"
          >
            <svg
              width="12"
              height="12"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              strokeWidth="2.5"
              strokeLinecap="round"
              strokeLinejoin="round"
              aria-hidden="true"
            >
              <path d="M12 5v14M6 13l6 6 6-6" />
            </svg>
            Jump to latest
          </button>
        )}
      </div>

      {showBanner && (
        <div
          role="alert"
          className="flex items-center justify-between gap-3 border-t border-warn/30 bg-warn-bg px-4 py-2 text-xs text-warn"
        >
          <span>WebSocket disconnected — still retrying every 30s.</span>
          <Button size="sm" variant="secondary" onClick={() => setConnectionNonce((n) => n + 1)}>
            Reconnect now
          </Button>
        </div>
      )}
    </div>
  );
}
