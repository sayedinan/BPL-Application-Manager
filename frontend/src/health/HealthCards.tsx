// The cards of the health panel. The panel draws each one only when the application reported what it shows.
import { Badge, type BadgeTone } from '@/components/ui/Badge';
import { useUiText } from '@/lib/uiTextContext';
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
  const text = useUiText();
  return (
    <Section title={text('health.resources.title')}>
      <div className="space-y-4">
        <div>
          <Gauge
            label={text('health.metric.cpu')}
            percent={resources?.cpu?.systemPercent ?? resources?.cpu?.processPercent}
            toggle={
              <HistoryToggle open={open.cpu} onClick={() => toggle('cpu')} label={text('health.history.metric.cpu')} />
            }
          />
          {open.cpu && (
            <div className="pt-3">
              <MetricHistory applicationId={applicationId} metric="cpu" samples={samples} />
            </div>
          )}
        </div>
        <div>
          <Gauge
            label={text('health.metric.memory')}
            percent={resources?.memory?.usedPercent}
            detail={
              resources?.memory?.usedMb !== undefined && resources.memory.limitMb !== undefined
                ? text('health.memory.detail', {
                    used: String(Math.round(resources.memory.usedMb)),
                    limit: `${Math.round(resources.memory.limitMb)} MB`,
                  })
                : undefined
            }
            toggle={
              <HistoryToggle
                open={open.memory}
                onClick={() => toggle('memory')}
                label={text('health.history.metric.memory')}
              />
            }
          />
          {open.memory && (
            <div className="pt-3">
              <MetricHistory applicationId={applicationId} metric="memory" samples={samples} />
            </div>
          )}
        </div>
        <div>
          <Gauge
            label={text('health.metric.disk')}
            percent={resources?.disk?.usedPercent}
            detail={
              resources?.disk?.freeGb !== undefined
                ? `${
                    resources.disk.path
                      ? text('health.disk.freeOn', {
                          free: `${resources.disk.freeGb.toFixed(1)} GB`,
                          path: resources.disk.path,
                        })
                      : text('health.disk.free', { free: `${resources.disk.freeGb.toFixed(1)} GB` })
                  }${
                    resources.disk.minFreeGb !== undefined
                      ? ` ${text('health.disk.minimum', { min: `${resources.disk.minFreeGb} GB` })}`
                      : ''
                  }`
                : undefined
            }
            toggle={
              <HistoryToggle
                open={open.disk}
                onClick={() => toggle('disk')}
                label={text('health.history.metric.disk')}
              />
            }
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
  const text = useUiText();
  return (
    <Section title={text('health.systems.title')}>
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
  const text = useUiText();
  return (
    <Section title={text('health.traffic.title')}>
      <dl>
        {traffic.requestCount !== undefined && (
          <Row label={text('health.traffic.requests')}>
            {traffic.windowMinutes
              ? text('health.traffic.requestsValue', {
                  count: traffic.requestCount.toLocaleString(),
                  window: `${traffic.windowMinutes} min`,
                })
              : traffic.requestCount.toLocaleString()}
          </Row>
        )}
        {traffic.errorCount !== undefined && (
          <Row label={text('health.traffic.errors')}>{traffic.errorCount.toLocaleString()}</Row>
        )}
        {errorRate !== null && <Row label={text('health.traffic.errorRate')}>{errorRate.toFixed(1)}%</Row>}
        {traffic.avgLatencyMs !== undefined && (
          <Row label={text('health.traffic.latency')}>{Math.round(traffic.avgLatencyMs)} ms</Row>
        )}
      </dl>
    </Section>
  );
}

export function CertificateCard({ expires, days }: { expires: string; days: number | null }): JSX.Element {
  const text = useUiText();
  const tone: BadgeTone =
    days === null ? 'neutral' : days < 0 || days <= 14 ? 'error' : days <= 30 ? 'pending' : 'online';
  return (
    <Section title={text('health.certificate.title')}>
      <dl>
        <Row label={text('health.certificate.expires')}>{formatWhen(expires)}</Row>
        {days !== null && (
          <Row label={text('health.certificate.timeLeft')}>
            <Badge tone={tone}>
              {days < 0
                ? text('health.certificate.expired')
                : text(days === 1 ? 'health.certificate.days.one' : 'health.certificate.days', { count: String(days) })}
            </Badge>
          </Row>
        )}
      </dl>
    </Section>
  );
}

export function AboutCard({ app, build }: { app: About; build: HealthSnapshot['build'] }): JSX.Element {
  const text = useUiText();
  return (
    <Section title={text('health.about.title')}>
      <dl>
        {app.description && <Row label={text('health.about.description')}>{app.description}</Row>}
        {app.environment && <Row label={text('health.about.environment')}>{app.environment}</Row>}
        {app.version && <Row label={text('health.about.version')}>{app.version}</Row>}
        {build?.deployedAt && <Row label={text('health.about.deployed')}>{formatWhen(build.deployedAt)}</Row>}
        {app.owner && <Row label={text('health.about.owner')}>{app.owner}</Row>}
        {app.contact && <Row label={text('health.about.contact')}>{app.contact}</Row>}
        {(['app', 'docs', 'runbook'] as const).map((key) => {
          const href = safeHref(app.links?.[key]);
          return href ? (
            <Row key={key} label={text(`health.about.link.${key}`)}>
              <a href={href} target="_blank" rel="noopener noreferrer" className="text-accent hover:underline">
                {text('health.about.link.open')}
              </a>
            </Row>
          ) : null;
        })}
      </dl>
    </Section>
  );
}

export function TechnicalDetails({ latest, snap }: { latest: HealthLatest; snap: HealthSnapshot | null }): JSX.Element {
  const text = useUiText();
  return (
    <details className="overflow-hidden rounded-xl border border-rule bg-panel text-sm shadow-card dark:shadow-card-dark">
      <summary className="cursor-pointer px-4 py-3 text-sm font-semibold text-ink">
        {text('health.technical.title')}
      </summary>
      <dl className="border-t border-rule bg-panel p-4">
        <Row label={text('health.technical.httpStatus')}>{latest.httpStatus ?? '—'}</Row>
        <Row label={text('health.technical.failedChecks')}>{latest.consecutiveFailures ?? 0}</Row>
        <Row label={text('health.technical.reportedAt')}>{formatWhen(snap?.timestamp)}</Row>
        <Row label={text('health.technical.contractVersion')}>{snap?.schemaVersion ?? '—'}</Row>
        {snap?.build?.commit && <Row label={text('health.technical.commit')}>{snap.build.commit}</Row>}
        {snap?.build?.branch && <Row label={text('health.technical.branch')}>{snap.build.branch}</Row>}
      </dl>
    </details>
  );
}
