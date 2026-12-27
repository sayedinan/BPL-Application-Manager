import { Input, Select } from '@/components/ui/Field';
import { actionLabel, type AuditFilters, type filterOptions } from '@/app/auditFormat';
import { useUiText } from '@/lib/uiTextContext';

interface AuditFilterBarProps {
  filters: AuditFilters;
  /** Who, what and which applications appear in the entries, for the choice lists. */
  options: ReturnType<typeof filterOptions>;
  /** Entries that pass the filters, entries loaded, and entries that exist on the server. */
  shown: number;
  loaded: number;
  total: number;
  filtering: boolean;
  onChange: (patch: Partial<AuditFilters>) => void;
  onClear: () => void;
}

/** Search, filter and date range for the audit log, with the count of entries that match. */
export function AuditFilterBar({
  filters,
  options,
  shown,
  loaded,
  total,
  filtering,
  onChange,
  onClear,
}: AuditFilterBarProps): JSX.Element {
  const text = useUiText();
  return (
    <div className="border-b border-rule px-4 py-3">
      <div className="grid grid-cols-1 gap-2 sm:grid-cols-2 lg:grid-cols-[minmax(0,2fr)_repeat(3,minmax(0,1fr))]">
        <Input
          type="search"
          aria-label={text('auditLog.filter.search.label')}
          placeholder={text('auditLog.filter.search.placeholder')}
          value={filters.search}
          onChange={(e) => onChange({ search: e.target.value })}
        />
        <Select
          aria-label={text('auditLog.filter.user.label')}
          value={filters.user}
          onChange={(e) => onChange({ user: e.target.value })}
        >
          <option value="">{text('auditLog.filter.user.all')}</option>
          {options.users.map((u) => (
            <option key={u} value={u}>
              {u}
            </option>
          ))}
        </Select>
        <Select
          aria-label={text('auditLog.filter.action.label')}
          value={filters.action}
          onChange={(e) => onChange({ action: e.target.value })}
        >
          <option value="">{text('auditLog.filter.action.all')}</option>
          {options.actions.map((a) => (
            <option key={a} value={a}>
              {actionLabel(a)}
            </option>
          ))}
        </Select>
        <Select
          aria-label={text('auditLog.filter.application.label')}
          value={filters.app}
          onChange={(e) => onChange({ app: e.target.value })}
        >
          <option value="">{text('auditLog.filter.application.all')}</option>
          {options.apps.map((a) => (
            <option key={a} value={a}>
              {a}
            </option>
          ))}
        </Select>
        {/* Own row with visible labels: native date inputs are wide and their
          dd/mm/yyyy placeholder says nothing about which end of the range it is. */}
        {/* Stacked on phones: two native date inputs side by side truncate their value. */}
        <div className="flex flex-col gap-2 sm:col-span-2 sm:flex-row sm:flex-wrap sm:items-center sm:gap-x-4 lg:col-span-4">
          <label className="flex min-w-0 items-center gap-2 text-xs text-muted">
            <span className="min-w-9 shrink-0 sm:min-w-0">{text('auditLog.filter.from')}</span>
            <Input
              type="date"
              value={filters.from}
              max={filters.to || undefined}
              onChange={(e) => onChange({ from: e.target.value })}
              className="min-w-0 flex-1 sm:w-44 sm:flex-none"
            />
          </label>
          <label className="flex min-w-0 items-center gap-2 text-xs text-muted">
            <span className="min-w-9 shrink-0 sm:min-w-0">{text('auditLog.filter.to')}</span>
            <Input
              type="date"
              value={filters.to}
              min={filters.from || undefined}
              onChange={(e) => onChange({ to: e.target.value })}
              className="min-w-0 flex-1 sm:w-44 sm:flex-none"
            />
          </label>
        </div>
      </div>
      <p className="mt-2 flex flex-wrap items-center gap-x-3 text-xs text-muted" role="status">
        <span className="tabular">
          {filtering
            ? text('auditLog.count.matching', { shown: String(shown), loaded: String(loaded) })
            : text('auditLog.count.all', { count: String(loaded) })}
        </span>
        {total > loaded && (
          <span className="font-medium text-warn">
            Showing the latest {loaded} of {total} entries. Search and filters cover these only, so older matches won't
            appear.
          </span>
        )}
        {filtering && (
          <button type="button" onClick={() => onClear()} className="font-medium text-accent hover:underline">
            {text('auditLog.button.clear')}
          </button>
        )}
      </p>
    </div>
  );
}
