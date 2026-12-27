import { Row, Section } from '@/health/HealthSection';
import { useUiText } from '@/lib/uiTextContext';
import { formatDate, formatWhen } from './format';
import type { ApplicationSummary, AppStats } from './types';

interface StatusSectionProps {
  app: ApplicationSummary;
  stats: AppStats | null;
  /** How long it has been running, or null if offline or the start time is unusable. */
  runningTime: string | null;
}

export function StatusSection({ app, stats, runningTime }: StatusSectionProps): JSX.Element {
  const text = useUiText();
  return (
    <Section title={text('application.status.title')}>
      <dl>
        <Row label={text('application.status.state')}>{text(app.online ? 'status.online' : 'status.offline')}</Row>
        <Row label={text('application.status.started')}>{formatWhen(app.startedAt)}</Row>
        {runningTime && <Row label={text('application.status.runningFor')}>{runningTime}</Row>}
        {stats && <Row label={text('application.status.added')}>{formatDate(stats.createdAt)}</Row>}
      </dl>
    </Section>
  );
}
