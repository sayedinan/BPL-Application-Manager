// The Dashboard: every application with its state, health and start/stop button. Loading, live updates,
// sorting and the pieces of the screen are in `dashboard/`.
import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useAuth } from '@/auth/AuthContext';
import { Alert } from '@/components/ui/Alert';
import { Button } from '@/components/ui/Button';
import { PageHeader } from '@/components/ui/Card';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { EmptyState } from '@/components/ui/EmptyState';
import { Input } from '@/components/ui/Field';
import { formatUptime } from '@/lib/duration';
import { type ApplicationSummary } from '@/app/ApplicationRow';
import { SummaryTiles, type Filter } from '@/app/SummaryTiles';
import { arrangeApplications } from './dashboard/arrangeApplications';
import { AttentionBand } from './dashboard/AttentionBand';
import { GroupSection } from './dashboard/GroupSection';
import { LoadingRows } from './dashboard/LoadingRows';
import { useApplicationList } from './dashboard/useApplicationList';
import { useLiveConnection, useLongDisconnect } from './dashboard/useLiveConnection';
import { useLiveStatus } from './dashboard/useLiveStatus';
import { useRowHealth } from './dashboard/useRowHealth';
import { useStartStop } from './dashboard/useStartStop';

export function Dashboard(): JSX.Element {
  const { user } = useAuth();
  const { apps, setApps, loading, setLoading, error, reload } = useApplicationList();
  const [filter, setFilter] = useState<Filter>('all');
  const [search, setSearch] = useState('');
  const [confirmStop, setConfirmStop] = useState<ApplicationSummary | null>(null);

  // The key only changes when the set of applications does.
  const appIdsKey = apps.map((a) => a.id).join(',');
  const { connected, connectedRef } = useLiveConnection();
  const { healthById, healthLoaded } = useRowHealth(appIdsKey, connectedRef);
  useLiveStatus(appIdsKey, setApps);
  const wsDisconnected = useLongDisconnect(connected);
  const { pendingId, pendingAction, cooldownId, startStop } = useStartStop(reload);

  function confirmAndStop() {
    const app = confirmStop;
    setConfirmStop(null);
    if (app) void startStop(app, 'stop');
  }

  const header = (
    <PageHeader title="Dashboard" description="Status of your applications, with today's health checks by hour." />
  );

  if (loading) {
    return (
      <div className="page" aria-busy="true">
        {header}
        <p className="sr-only" role="status">
          Loading applications…
        </p>
        <LoadingRows />
      </div>
    );
  }

  // A failed first load is not an empty fleet: say so, and offer a retry.
  if (error && apps.length === 0) {
    return (
      <div className="page">
        {header}
        <EmptyState
          title="Couldn't load applications"
          description={error}
          action={
            <Button
              onClick={() => {
                setLoading(true);
                void reload();
              }}
            >
              Try again
            </Button>
          }
        />
      </div>
    );
  }

  const { attentionRows, counts, visible, hasGroups, sections, sectionKeys, groupSummary } = arrangeApplications(
    apps,
    healthById,
    filter,
    search,
  );
  const stopUptime = confirmStop ? formatUptime(confirmStop.startedAt) : null;

  return (
    <div className="page">
      {header}

      <div className="space-y-3 empty:hidden">
        {error && <Alert>{error}</Alert>}
        {wsDisconnected && (
          <Alert tone="warning">Live status updates disconnected — retrying. Falling back to periodic refresh.</Alert>
        )}
      </div>

      {apps.length === 0 ? (
        <EmptyState
          // A User sees only assigned applications; an Admin sees all of them, so none exist yet.
          title={user?.role === 'USER' ? 'No applications assigned' : 'No applications yet'}
          description={
            user?.role === 'SYS_ADMIN'
              ? 'Add the first application to start, stop and monitor it from here.'
              : user?.role === 'ADMIN'
                ? 'Ask a Sys.Admin to add one.'
                : 'Ask an admin to assign you the applications you need.'
          }
          action={
            user?.role === 'SYS_ADMIN' ? (
              <Link
                to="/applications"
                className="inline-flex items-center rounded-lg bg-brand-600 px-4 py-2 text-sm font-semibold text-white transition-theme hover:bg-brand-700"
              >
                Add application
              </Link>
            ) : undefined
          }
        />
      ) : (
        <>
          <SummaryTiles counts={counts} active={filter} onSelect={setFilter} />

          {counts.attention > 0 && (
            <AttentionBand rows={attentionRows} healthById={healthById} onShowAll={() => setFilter('attention')} />
          )}

          <div className="mb-3 flex flex-col gap-2 sm:flex-row sm:items-start sm:justify-between">
            <Input
              type="search"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="Search applications"
              aria-label="Search applications"
              className="sm:max-w-xs"
            />
            <details className="text-xs text-muted sm:pt-2.5 sm:text-right">
              <summary className="w-fit cursor-pointer py-1 sm:ml-auto select-none font-medium hover:text-ink">
                How to read the hourly bars
              </summary>
              <p className="mt-2 max-w-prose sm:text-left">
                One bar per hour since midnight. A tall red bar means health checks failed that hour, a short green bar
                means every check passed, and a thin gray line means no data yet. The percentage is the share of today's
                checks that passed.
              </p>
            </details>
          </div>

          {visible.length === 0 ? (
            <EmptyState
              title="No applications match"
              description="Try a different search, or clear the filter."
              action={
                <Button
                  variant="secondary"
                  onClick={() => {
                    setFilter('all');
                    setSearch('');
                  }}
                >
                  Clear filters
                </Button>
              }
            />
          ) : (
            <div className="animate-rise space-y-8 [animation-delay:220ms]">
              {sectionKeys.map((key, index) => (
                <GroupSection
                  key={key || 'other'}
                  heading={key || 'Ungrouped'}
                  showHeading={hasGroups}
                  summary={groupSummary(key)}
                  rows={sections.get(key) ?? []}
                  showColumnHeaders={index === 0}
                  healthById={healthById}
                  healthLoaded={healthLoaded}
                  pendingId={pendingId}
                  pendingAction={pendingAction}
                  cooldownId={cooldownId}
                  onStart={(a) => void startStop(a, 'start')}
                  onRequestStop={setConfirmStop}
                />
              ))}
            </div>
          )}
        </>
      )}

      {confirmStop && (
        <ConfirmDialog
          title={`Stop ${confirmStop.name}?`}
          message={
            <>
              {stopUptime ? `It has been up ${stopUptime}. ` : ''}
              Stopping runs its stop script and takes it offline.
            </>
          }
          confirmLabel={`Stop ${confirmStop.name}`}
          onConfirm={confirmAndStop}
          onCancel={() => setConfirmStop(null)}
        />
      )}
    </div>
  );
}
