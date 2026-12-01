// The cards of the health panel. The panel draws each one only when the application reported what it shows.
import { Badge, type BadgeTone } from '@/components/ui/Badge';
import { Gauge } from './Gauge';
import { Row, Section } from './HealthSection';
import { HistoryToggle } from './HistoryToggle';
import { MetricHistory, type MetricKey } from './MetricHistory';
import { formatWhen, safeHref } from './panelFormat';
import type { HealthLatest, HealthSnapshot } from './types';
import type { HealthSample } from './useHealthLive';

type Resources = NonNullable<HealthSnapshot['resources']>;
type Traffic = NonNullable<HealthSnapshot['traffic']>;
type Checks = NonNullable<HealthSnapshot['checks']>;
type About = NonNullable<HealthSnapshot['app']>;

function statusTone(status: Checks[number]['status']): BadgeTone {
  if (status === 'UP') return 'online';
  if (status === 'DEGRADED') return 'pending';
  if (status === 'DOWN') return 'error';
  return 'offline';
}

/** Which metrics have their history graph open. */
export type OpenMetrics = Record<MetricKey, boolean>;

export function ResourcesCard({
  resources,
  open,
  toggle,
  applicationId,
  samples,
}: {
  resources: Resources;
  open: OpenMetrics;
  toggle: (metric: MetricKey) => void;
  applicationId: number;
  samples: HealthSample[];
}): JSX.Element {
  return (
    <Section title="Resources">
      <div className="space-y-4">
        <div>
          <Gauge
            label="CPU"
            percent={resources?.cpu?.systemPercent ?? resources?.cpu?.processPercent}
            toggle={<HistoryToggle open={open.cpu} onClick={() => toggle('cpu')} label="CPU" />}
          />
          {open.cpu && (
            <div className="pt-3">
              <MetricHistory applicationId={applicationId} metric="cpu" samples={samples} />
            </div>
          )}
        </div>
        <div>
          <Gauge
            label="Memory"
            percent={resources?.memory?.usedPercent}
            detail={
              resources?.memory?.usedMb !== undefined && resources.memory.limitMb !== undefined
                ? `${Math.round(resources.memory.usedMb)} of ${Math.round(resources.memory.limitMb)} MB`
                : undefined
            }
            toggle={<HistoryToggle open={open.memory} onClick={() => toggle('memory')} label="memory" />}
          />
          {open.memory && (
            <div className="pt-3">
              <MetricHistory applicationId={applicationId} metric="memory" samples={samples} />
            </div>
          )}
        </div>
        <div>
          <Gauge
            label="Disk"
            percent={resources?.disk?.usedPercent}
            detail={
              resources?.disk?.freeGb !== undefined
                ? `${resources.disk.freeGb.toFixed(1)} GB free${resources.disk.path ? ` on ${resources.disk.path}` : ''}${
                    resources.disk.minFreeGb !== undefined ? ` (minimum ${resources.disk.minFreeGb} GB)` : ''
                  }`
                : undefined
            }
            toggle={<HistoryToggle open={open.disk} onClick={() => toggle('disk')} label="disk" />}
          />
          {open.disk && (
            <div className="pt-3">
              <MetricHistory applicationId={applicationId} metric="disk" samples={samples} />
            </div>
          )}
        </div>
      </div>
    </Section>
  );
}

export function ConnectedSystemsCard({ checks }: { checks: Checks }): JSX.Element {
  return (
    <Section title="Connected systems">
      <ul className="divide-y divide-rule">
        {checks.map((c) => (
          <li key={c.name} className="flex items-center justify-between gap-3 py-2 text-sm first:pt-0 last:pb-0">
            <div className="min-w-0">
              <p className="truncate font-medium text-ink">{c.name}</p>
              {c.message && <p className="text-xs text-muted">{c.message}</p>}
            </div>
            <div className="flex shrink-0 items-center gap-2">
              {c.latencyMs !== undefined && <span className="text-xs text-muted">{Math.round(c.latencyMs)} ms</span>}
              <Badge tone={statusTone(c.status)}>{c.status}</Badge>
            </div>
          </li>
        ))}
      </ul>
    </Section>
  );
}

export function TrafficCard({ traffic, errorRate }: { traffic: Traffic; errorRate: number | null }): JSX.Element {
  return (
    <Section title="Traffic">
      <dl>
        {traffic.requestCount !== undefined && (
          <Row label="Requests">
            {traffic.requestCount.toLocaleString()}
            {traffic.windowMinutes ? ` in the last ${traffic.windowMinutes} min` : ''}
          </Row>
        )}
        {traffic.errorCount !== undefined && <Row label="Errors">{traffic.errorCount.toLocaleString()}</Row>}
        {errorRate !== null && <Row label="Error rate">{errorRate.toFixed(1)}%</Row>}
        {traffic.avgLatencyMs !== undefined && <Row label="Average latency">{Math.round(traffic.avgLatencyMs)} ms</Row>}
      </dl>
    </Section>
  );
}

export function CertificateCard({ expires, days }: { expires: string; days: number | null }): JSX.Element {
  const tone: BadgeTone =
    days === null ? 'neutral' : days < 0 || days <= 14 ? 'error' : days <= 30 ? 'pending' : 'online';
  return (
    <Section title="Security certificate">
      <dl>
        <Row label="Expires">{formatWhen(expires)}</Row>
        {days !== null && (
          <Row label="Time left">
            <Badge tone={tone}>{days < 0 ? 'Expired' : `${days} days`}</Badge>
          </Row>
        )}
      </dl>
    </Section>
  );
}

export function AboutCard({ app, build }: { app: About; build: HealthSnapshot['build'] }): JSX.Element {
  return (
    <Section title="About this application">
      <dl>
        {app.description && <Row label="Description">{app.description}</Row>}
        {app.environment && <Row label="Environment">{app.environment}</Row>}
        {app.version && <Row label="Version">{app.version}</Row>}
        {build?.deployedAt && <Row label="Last deployed">{formatWhen(build.deployedAt)}</Row>}
        {app.owner && <Row label="Owner">{app.owner}</Row>}
        {app.contact && <Row label="Contact">{app.contact}</Row>}
        {(['app', 'docs', 'runbook'] as const).map((key) => {
          const href = safeHref(app.links?.[key]);
          return href ? (
            <Row key={key} label={key === 'app' ? 'Application' : key === 'docs' ? 'Documentation' : 'Runbook'}>
              <a href={href} target="_blank" rel="noopener noreferrer" className="text-accent hover:underline">
                Open
              </a>
            </Row>
          ) : null;
        })}
      </dl>
    </Section>
  );
}

export function TechnicalDetails({ latest, snap }: { latest: HealthLatest; snap: HealthSnapshot | null }): JSX.Element {
  return (
    <details className="overflow-hidden rounded-xl border border-rule bg-panel text-sm shadow-card dark:shadow-card-dark">
      <summary className="cursor-pointer px-4 py-3 text-sm font-semibold text-ink">Technical details</summary>
      <dl className="border-t border-rule bg-panel p-4">
        <Row label="HTTP status">{latest.httpStatus ?? '—'}</Row>
        <Row label="Failed checks in a row">{latest.consecutiveFailures ?? 0}</Row>
        <Row label="Reported at">{formatWhen(snap?.timestamp)}</Row>
        <Row label="Contract version">{snap?.schemaVersion ?? '—'}</Row>
        {snap?.build?.commit && <Row label="Commit">{snap.build.commit}</Row>}
        {snap?.build?.branch && <Row label="Branch">{snap.build.branch}</Row>}
      </dl>
    </details>
  );
}
