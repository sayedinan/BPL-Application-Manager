// The audit log, live. Loading and following the newest entry are in this folder's hooks.
import { useMemo, useState } from 'react';
import { AuditList, AuditListHeader } from '@/app/AuditList';
import { useUiText } from '@/lib/uiTextContext';
import {
  EMPTY_AUDIT_FILTERS,
  filterAuditRows,
  filterOptions,
  hasActiveFilters,
  isReversedRange,
  type AuditFilters,
} from '@/app/auditFormat';
import { AuditFilterBar } from './AuditFilterBar';
import { DisconnectedBanner } from './DisconnectedBanner';
import { JumpToLatest } from './JumpToLatest';
import { FAILED_ATTEMPTS_BEFORE_BANNER, LiveStatus } from './LiveStatus';
import { useFollowBottom } from './useFollowBottom';
import { useLogFeed } from './useLogFeed';

export function AuditLogBox({ initialApp = '' }: { initialApp?: string }) {
  const text = useUiText();
  const [filters, setFilters] = useState<AuditFilters>({ ...EMPTY_AUDIT_FILTERS, app: initialApp });
  // Bumped by "Reconnect now" to start over with a fresh client.
  const [connectionNonce, setConnectionNonce] = useState(0);

  const { lines, auditRows, auditTotal, historyError, historyLoading, reconnectAttempt } = useLogFeed(
    'audit',
    null,
    connectionNonce,
    () => setAutoFollow(true),
  );

  const showBanner = reconnectAttempt >= FAILED_ATTEMPTS_BEFORE_BANNER;

  const visibleAudit = useMemo(() => filterAuditRows(auditRows, filters), [auditRows, filters]);
  const options = useMemo(
    () => filterOptions(auditRows, filters),
    [auditRows, filters],
  );
  const { scrollRef, contentRef, autoFollow, setAutoFollow, handleScroll, scrollToBottom } = useFollowBottom(
    lines,
    visibleAudit,
    'audit',
  );

  const setFilter = (patch: Partial<AuditFilters>) => setFilters((f) => ({ ...f, ...patch }));
  const filtering = hasActiveFilters(filters);

  return (
    <div>
      <div className="flex items-center justify-end border-b border-rule px-4 py-3">
        <LiveStatus reconnectAttempt={reconnectAttempt} />
      </div>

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
          aria-label={text('auditLog.list.label')}
          className="h-[60vh] min-h-[20rem] overflow-y-auto bg-panel"
        >
          {/* Measured by the ResizeObserver in `useFollowBottom` to keep following as content grows. */}
          <div ref={contentRef}>
            <AuditListHeader />
            {visibleAudit.length > 0 ? (
              <AuditList rows={visibleAudit} />
            ) : (
              <p className="px-4 py-10 text-center text-sm text-muted">
                {historyLoading
                  ? text('auditLog.loading')
                  : isReversedRange(filters)
                    ? `The ${text('auditLog.filter.from')} date is after the ${text('auditLog.filter.to')} date. Change one of them to see entries.`
                    : filtering
                      ? text('auditLog.noMatch')
                      : text('auditLog.none')}
              </p>
            )}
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

      {showBanner && <DisconnectedBanner onReconnect={() => setConnectionNonce((n) => n + 1)} />}
    </div>
  );
}
