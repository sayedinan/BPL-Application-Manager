import { Alert } from '@/components/ui/Alert';
import { maintenanceActive, maintenanceScheduled } from '@/health/healthState';
import type { HealthLatest } from '@/health/types';
import { useUiText } from '@/lib/uiTextContext';

/** The warning shown while a maintenance window is open, or is planned. */
export function MaintenanceNotices({ latest }: { latest: HealthLatest | null }): JSX.Element {
  const text = useUiText();
  const inMaintenance = maintenanceActive(latest);
  const maintenanceIsScheduled = maintenanceScheduled(latest);

  return (
    <>
      {inMaintenance && latest?.maintenanceUntil && (
        <Alert tone="warning" className="mb-4">
          {text(latest.maintenanceBy ? 'application.maintenance.activeBy' : 'application.maintenance.active', {
            to: new Date(latest.maintenanceUntil).toLocaleString(),
            name: latest.maintenanceBy ?? '',
          })}
          {latest.maintenanceNote ? ` ${text('application.maintenance.note', { note: latest.maintenanceNote })}` : ''}
        </Alert>
      )}

      {maintenanceIsScheduled && latest?.maintenanceStartsAt && latest.maintenanceUntil && (
        <Alert tone="warning" className="mb-4">
          {text('application.maintenance.scheduled', {
            from: new Date(latest.maintenanceStartsAt).toLocaleString(),
            to: new Date(latest.maintenanceUntil).toLocaleString(),
          })}
        </Alert>
      )}
    </>
  );
}
