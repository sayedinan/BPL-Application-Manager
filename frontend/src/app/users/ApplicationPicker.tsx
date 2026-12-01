import type { Application } from './types';
import { labelClass } from './formStyles';

interface ApplicationPickerProps {
  applications: Application[];
  selectedIds: number[];
  onToggle: (applicationId: number) => void;
}

/** Chooses which applications a User may see. Each button works like a checkbox. */
export function ApplicationPicker({ applications, selectedIds, onToggle }: ApplicationPickerProps): JSX.Element {
  return (
    <fieldset className="mb-4">
      <legend className={labelClass}>Assigned Applications</legend>
      {applications.length === 0 ? (
        <p className="text-xs text-muted">No applications available.</p>
      ) : (
        <>
          <div className="flex flex-wrap gap-2">
            {applications.map((app) => {
              const selected = selectedIds.includes(app.id);
              return (
                <button
                  key={app.id}
                  type="button"
                  role="checkbox"
                  aria-checked={selected}
                  onClick={() => onToggle(app.id)}
                  className={[
                    'rounded-full border px-3.5 py-1 text-sm transition-colors duration-150',
                    'focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent',
                    selected
                      ? 'border-accent bg-accent/10 font-semibold text-accent'
                      : 'border-field bg-panel text-muted hover:bg-sunken',
                  ].join(' ')}
                >
                  {app.name}
                </button>
              );
            })}
          </div>
          <p className="mt-2 text-xs text-muted">Click an application to assign it, click again to remove it.</p>
        </>
      )}
    </fieldset>
  );
}
