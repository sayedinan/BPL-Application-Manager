import { Badge } from '@/components/ui/Badge';
import { LoadingBlock } from '@/components/ui/Spinner';
import { Row, Section } from '@/health/HealthSection';
import { UptimeBar } from '@/health/UptimeBar';
import { formatDuration, formatWhen } from './format';
import type { AppStats } from './types';

/** Availability bars, total time online and offline, and the latest changes. */
export function UptimeHistorySection({ applicationId, stats }: { applicationId: number; stats: AppStats | null }) {
  return (
    <Section title="Uptime history">
      {stats ? (
        <>
          <UptimeBar applicationId={applicationId} />
          <dl className="mt-4 border-t border-rule pt-3">
            <Row label="Total uptime">{formatDuration(stats.totalUptimeSeconds)}</Row>
            <Row label="Total downtime">{formatDuration(stats.totalDowntimeSeconds)}</Row>
            <Row label="Last ran">{stats.lastRanAt ? formatWhen(stats.lastRanAt) : 'Never'}</Row>
            <Row label={stats.currentlyOnline ? 'Online since' : 'Offline since'}>
              {formatWhen(stats.currentStreakStartedAt)}
            </Row>
            <Row label="Last went online">{formatWhen(stats.lastWentOnlineAt)}</Row>
            <Row label="Last went offline">{formatWhen(stats.lastWentOfflineAt)}</Row>
          </dl>
          {stats.recentTransitions.length > 0 && (
            <div className="mt-4 border-t border-rule pt-3">
              <p className="mb-2 text-sm font-semibold text-ink">Recent changes</p>
              <ul className="space-y-1.5">
                {stats.recentTransitions.map((t) => (
                  <li key={`${t.at}-${t.online}`} className="flex items-center justify-between gap-2 text-xs">
                    <Badge tone={t.online ? 'online' : 'offline'}>{t.online ? 'Online' : 'Offline'}</Badge>
                    <span className="text-muted">{formatWhen(t.at)}</span>
                  </li>
                ))}
              </ul>
            </div>
          )}
        </>
      ) : (
        <LoadingBlock label="Loading history…" className="justify-start py-1" />
      )}
    </Section>
  );
}
