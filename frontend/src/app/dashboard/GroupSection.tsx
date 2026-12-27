import { ApplicationRow, ROW_GRID } from '@/app/ApplicationRow';
import { DayAxis } from '@/health/DayStrip';
import type { HealthLatest } from '@/health/types';
import { useUiText } from '@/lib/uiTextContext';
import type { Row } from './arrangeApplications';

interface GroupSectionProps {
  /** The group's name, shown as a heading. Empty for the applications without a group. */
  heading: string;
  /** False when no application has a group: then there is no heading. */
  showHeading: boolean;
  summary: { total: number; healthy: number; inMaintenance: number; tone: string };
  rows: Row[];
  /** Column headers are shown once, above the first group. */
  showColumnHeaders: boolean;
  healthById: Record<number, HealthLatest>;
  healthLoaded: boolean;
  pendingId: number | null;
  pendingAction: 'start' | 'stop' | null;
  cooldownId: number | null;
  onStart: (app: Row['app']) => void;
  onRequestStop: (app: Row['app']) => void;
}

/** One group of applications: its heading and the table of its rows. */
export function GroupSection({
  heading,
  showHeading: hasGroups,
  summary,
  rows,
  showColumnHeaders,
  healthById,
  healthLoaded,
  pendingId,
  pendingAction,
  cooldownId,
  onStart,
  onRequestStop,
}: GroupSectionProps): JSX.Element {
  const text = useUiText();
  return (
    <section aria-label={hasGroups ? heading : text('dashboard.list.label')}>
      {hasGroups && (
        <div className="mb-2 flex flex-wrap items-baseline gap-x-3">
          <h2 className="text-sm font-semibold text-ink">{heading}</h2>
          <span className={`tabular text-xs font-medium ${summary.tone}`}>
            {text('dashboard.group.healthy', { healthy: String(summary.healthy), total: String(summary.total) })}
          </span>
          {summary.inMaintenance > 0 && (
            <span className="tabular text-xs text-muted">
              {text('dashboard.group.maintenance', { count: String(summary.inMaintenance) })}
            </span>
          )}
        </div>
      )}
      <div className="overflow-hidden rounded-xl border border-rule bg-panel shadow-card dark:shadow-card-dark">
        {/* Column headers once, above the first group: repeating them per group is noise. */}
        {showColumnHeaders && (
          <div
            aria-hidden="true"
            className={`${ROW_GRID} hidden border-b border-rule bg-sunken px-4 py-2 text-xs font-semibold uppercase tracking-wider text-muted md:grid`}
          >
            <span>{text('dashboard.column.status')}</span>
            <span>{text('dashboard.column.application')}</span>
            <div>
              <span className="block">{text('dashboard.column.today')}</span>
              <DayAxis />
            </div>
            <span />
          </div>
        )}
        <ul className="divide-y divide-rule">
          {rows.map(({ app, state }) => (
            <ApplicationRow
              key={app.id}
              app={app}
              state={state}
              health={healthById[app.id]}
              healthLoaded={healthLoaded}
              pending={pendingId === app.id ? pendingAction : null}
              cooling={cooldownId === app.id}
              onStart={onStart}
              onRequestStop={onRequestStop}
            />
          ))}
        </ul>
      </div>
    </section>
  );
}
