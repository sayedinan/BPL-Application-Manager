import { Row, Section } from '@/health/HealthSection';
import { formatDate, formatWhen } from './format';
import type { ApplicationSummary, AppStats } from './types';

interface StatusSectionProps {
  app: ApplicationSummary;
  stats: AppStats | null;
  /** How long it has been running, or null if offline or the start time is unusable. */
  runningTime: string | null;
}

export function StatusSection({ app, stats, runningTime }: StatusSectionProps): JSX.Element {
  return (
    <Section title="Status">
      <dl>
        <Row label="State">{app.online ? 'Online' : 'Offline'}</Row>
        <Row label="Started">{formatWhen(app.startedAt)}</Row>
        {runningTime && <Row label="Running for">{runningTime}</Row>}
        {stats && <Row label="Added">{formatDate(stats.createdAt)}</Row>}
      </dl>
    </Section>
  );
}
