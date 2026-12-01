import { Alert } from '@/components/ui/Alert';
import { maintenanceActive, maintenanceScheduled } from '@/health/healthState';
import type { HealthLatest } from '@/health/types';

/** The warning shown while a maintenance window is open, or is planned. */
export function MaintenanceNotices({ latest }: { latest: HealthLatest | null }): JSX.Element {
  const inMaintenance = maintenanceActive(latest);
  const maintenanceIsScheduled = maintenanceScheduled(latest);

  return (
    <>
      {inMaintenance && latest?.maintenanceUntil && (
        <Alert tone="warning" className="mb-4">
          In maintenance until {new Date(latest.maintenanceUntil).toLocaleString()}
          {latest.maintenanceBy ? ` (started by ${latest.maintenanceBy})` : ''}. Offline and online alerts are held
          back.
          {latest.maintenanceNote ? ` Note: ${latest.maintenanceNote}` : ''}
        </Alert>
      )}

      {maintenanceIsScheduled && latest?.maintenanceStartsAt && latest.maintenanceUntil && (
        <Alert tone="warning" className="mb-4">
          Maintenance scheduled from {new Date(latest.maintenanceStartsAt).toLocaleString()} to{' '}
          {new Date(latest.maintenanceUntil).toLocaleString()}. Alerts are held back only during that time.
        </Alert>
      )}
    </>
  );
}
