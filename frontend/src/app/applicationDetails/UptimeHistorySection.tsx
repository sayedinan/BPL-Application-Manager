import { OnlineBadge } from '@/components/ui/OnlineBadge';
import { LoadingBlock } from '@/components/ui/Spinner';
import { Row, Section } from '@/health/HealthSection';
import { UptimeBar } from '@/health/UptimeBar';
import { useUiText } from '@/lib/uiTextContext';
import { formatDuration, formatWhen } from './format';
import type { AppStats } from './types';

/** Availability bars, total time online and offline, and the latest changes. */
export function UptimeHistorySection({ applicationId, stats }: { applicationId: number; stats: AppStats | null }) {
  const text = useUiText();
  return (
    <Section title={text('application.history.title')}>
      {stats ? (
        <>
          <UptimeBar applicationId={applicationId} />
          <dl className="mt-4 border-t border-rule pt-3">
            <Row label={text('application.history.totalUptime')}>{formatDuration(stats.totalUptimeSeconds)}</Row>
            <Row label={text('application.history.totalDowntime')}>{formatDuration(stats.totalDowntimeSeconds)}</Row>
            <Row label={text('application.history.lastRan')}>
              {stats.lastRanAt ? formatWhen(stats.lastRanAt) : text('application.history.never')}
            </Row>
            <Row
              label={text(
                stats.currentlyOnline ? 'application.history.onlineSince' : 'application.history.offlineSince',
              )}
            >
              {formatWhen(stats.currentStreakStartedAt)}
            </Row>
            <Row label={text('application.history.lastOnline')}>{formatWhen(stats.lastWentOnlineAt)}</Row>
            <Row label={text('application.history.lastOffline')}>{formatWhen(stats.lastWentOfflineAt)}</Row>
          </dl>
          {stats.recentTransitions.length > 0 && (
            <div className="mt-4 border-t border-rule pt-3">
              <p className="mb-2 text-sm font-semibold text-ink">{text('application.history.recentChanges')}</p>
              <ul className="space-y-1.5">
                {stats.recentTransitions.map((t) => (
                  <li key={`${t.at}-${t.online}`} className="flex items-center justify-between gap-2 text-xs">
                    <OnlineBadge online={t.online} />
                    <span className="text-muted">{formatWhen(t.at)}</span>
                  </li>
                ))}
              </ul>
            </div>
          )}
        </>
      ) : (
        <LoadingBlock label={text('application.history.loading')} className="justify-start py-1" />
      )}
    </Section>
  );
}
