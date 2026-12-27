// One application’s page. The parts and the loading are in `applicationDetails/`.
import { useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useAuth } from '@/auth/AuthContext';
import { Alert } from '@/components/ui/Alert';
import { Button } from '@/components/ui/Button';
import { Card, PageHeader } from '@/components/ui/Card';
import { OnlineBadge } from '@/components/ui/OnlineBadge';
import { LoadingBlock } from '@/components/ui/Spinner';
import { maintenanceActive, maintenanceScheduled } from '@/health/healthState';
import { HealthPanel } from '@/health/HealthPanel';
import { HealthSettingsModal } from '@/health/HealthSettingsModal';
import { MaintenanceModal } from '@/health/MaintenanceModal';
import { useHealthLive } from '@/health/useHealthLive';
import { useUiText } from '@/lib/uiTextContext';
import { AppLogs } from './applicationDetails/AppLogs';
import { formatRunningTime } from './applicationDetails/format';
import { MaintenanceNotices } from './applicationDetails/MaintenanceNotices';
import { StatusSection } from './applicationDetails/StatusSection';
import { UptimeHistorySection } from './applicationDetails/UptimeHistorySection';
import { useApplicationByName } from './applicationDetails/useApplicationByName';
import { useApplicationStats } from './applicationDetails/useApplicationStats';

/** Draws the page again every second, so that the running time counts up. */
function useRerenderEverySecond(): void {
  const [, setTick] = useState(0);
  useEffect(() => {
    const clock = setInterval(() => setTick((n) => n + 1), 1000);
    return () => clearInterval(clock);
  }, []);
}

function BackLink(): JSX.Element {
  const text = useUiText();
  return (
    <Link to="/" className="mb-3 inline-block py-1 text-sm font-semibold text-accent hover:underline">
      ← {text('menu.dashboard')}
    </Link>
  );
}

/**
 * One page per application, reached from its Dashboard card: Online/Offline
 * state and uptime history, then everything the health monitoring knows.
 *
 * There is no page to create or delete. The page is the route /apps/:name, and
 * the application list decides whether it exists: a new application gets a
 * page the moment it is in the list, and once it is deleted (or the viewer
 * is not assigned to it) the page shows "not found" instead.
 */
export function ApplicationDetailsPage(): JSX.Element {
  const { name } = useParams();
  const { user } = useAuth();
  const text = useUiText();

  const { app, error } = useApplicationByName(name);
  const appId = app?.id ?? 0;
  const [settingsOpen, setSettingsOpen] = useState(false);
  const [maintenanceOpen, setMaintenanceOpen] = useState(false);

  // Live health is read here because the header needs the maintenance state too.
  const healthLive = useHealthLive(appId, !!app);
  const inMaintenance = maintenanceActive(healthLive.latest);
  const maintenanceIsScheduled = maintenanceScheduled(healthLive.latest);
  const stats = useApplicationStats(name, appId, app ? app.online : null);
  useRerenderEverySecond();

  if (app === null) {
    return (
      <div className="page">
        <BackLink />
        <Card className="p-8 text-center">
          <h1 className="text-lg font-semibold text-ink">{text('application.notFound.title')}</h1>
          <p className="mt-1 text-sm text-muted">{text('application.notFound.description')}</p>
        </Card>
      </div>
    );
  }

  if (app === undefined) {
    return error ? (
      <div className="page">
        <BackLink />
        <Alert>{error}</Alert>
      </div>
    ) : (
      <LoadingBlock label={text('application.loading')} className="p-8" />
    );
  }

  const runningTime = app.online ? formatRunningTime(app.startedAt) : null;

  return (
    <div className="page">
      <BackLink />
      <PageHeader
        title={app.name}
        description={runningTime ? text('application.runningFor', { duration: runningTime }) : undefined}
        actions={
          <div className="flex items-center gap-3">
            <Button size="sm" variant="secondary" onClick={() => setMaintenanceOpen(true)}>
              {text(
                inMaintenance
                  ? 'application.button.maintenanceOn'
                  : maintenanceIsScheduled
                    ? 'application.button.maintenanceScheduled'
                    : 'application.button.maintenance',
              )}
            </Button>
            {user?.role === 'SYS_ADMIN' && (
              <Button size="sm" variant="secondary" onClick={() => setSettingsOpen(true)}>
                {text('application.button.healthSettings')}
              </Button>
            )}
            <OnlineBadge online={app.online} />
          </div>
        }
      />

      {maintenanceOpen && (
        <MaintenanceModal
          applicationId={app.id}
          applicationName={app.name}
          current={
            healthLive.latest?.maintenanceUntil && (inMaintenance || maintenanceIsScheduled)
              ? {
                  startsAt: healthLive.latest.maintenanceStartsAt ?? null,
                  endsAt: healthLive.latest.maintenanceUntil,
                  active: inMaintenance,
                  note: healthLive.latest.maintenanceNote ?? null,
                }
              : null
          }
          onClose={() => setMaintenanceOpen(false)}
        />
      )}

      <MaintenanceNotices latest={healthLive.latest} />

      {settingsOpen && (
        <HealthSettingsModal applicationId={app.id} applicationName={app.name} onClose={() => setSettingsOpen(false)} />
      )}

      {error && <Alert className="mb-4">{error}</Alert>}

      <div className="grid grid-cols-1 gap-6 lg:grid-cols-3">
        <div className="space-y-4 lg:col-span-1">
          <StatusSection app={app} stats={stats} runningTime={runningTime} />
          <UptimeHistorySection applicationId={app.id} stats={stats} />
        </div>

        <div className="lg:col-span-2">
          <HealthPanel applicationId={app.id} data={healthLive} />
        </div>
      </div>

      <section aria-labelledby="app-logs-heading" className="mt-6">
        <div className="mb-2 flex items-center justify-between gap-2">
          <h2 id="app-logs-heading" className="text-base font-semibold text-ink">
            {text('application.logs.title')}
          </h2>
          {(user?.role === 'ADMIN' || user?.role === 'SYS_ADMIN') && (
            <Link
              to={`/logs?app=${encodeURIComponent(app.name)}`}
              className="text-sm font-semibold text-accent hover:underline"
            >
              {text('application.logs.link.audit')}
            </Link>
          )}
        </div>
        <Card className="overflow-hidden">
          <AppLogs key={app.id} applicationId={app.id} />
        </Card>
      </section>
    </div>
  );
}
