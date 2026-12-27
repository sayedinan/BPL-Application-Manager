import { Link } from 'react-router-dom';
import { StatusGlyph } from '@/components/ui/Badge';
import type { HealthLatest } from '@/health/types';
import { appPath } from '@/lib/appRoute';
import { stateBadge } from '@/lib/appState';
import { useUiText } from '@/lib/uiTextContext';
import { ATTENTION_NAMED, type Row } from './arrangeApplications';

interface AttentionBandProps {
  /** The applications that are offline or degraded, worst first. */
  rows: Row[];
  healthById: Record<number, HealthLatest>;
  /** Shows the whole list of them (the Need attention filter). */
  onShowAll: () => void;
}

/** The red strip above the list that names what needs attention. */
export function AttentionBand({ rows, healthById, onShowAll }: AttentionBandProps): JSX.Element {
  const text = useUiText();
  return (
    <div className="mb-4 flex flex-wrap items-center gap-x-4 gap-y-1.5 rounded-xl border border-l-4 border-rule border-l-danger bg-panel px-4 py-3.5 text-sm shadow-card dark:shadow-card-dark">
      <span className="flex items-center gap-2 font-semibold text-danger">
        <StatusGlyph tone="error" />
        {text(rows.length === 1 ? 'dashboard.attention.one' : 'dashboard.attention.many', {
          count: String(rows.length),
        })}
      </span>
      <ul className="flex flex-wrap gap-x-4 gap-y-1">
        {rows.slice(0, ATTENTION_NAMED).map(({ app, state }) => (
          <li key={app.id} className="min-w-0 [overflow-wrap:anywhere]">
            <Link to={appPath(app.name)} className="font-medium text-ink hover:underline">
              {app.name}
            </Link>{' '}
            <span className="text-muted">({stateBadge(state, healthById[app.id], text).label})</span>
          </li>
        ))}
      </ul>
      {rows.length > ATTENTION_NAMED && (
        <button type="button" onClick={onShowAll} className="font-medium text-accent hover:underline">
          {text('dashboard.attention.more', { count: String(rows.length - ATTENTION_NAMED) })}
        </button>
      )}
    </div>
  );
}
