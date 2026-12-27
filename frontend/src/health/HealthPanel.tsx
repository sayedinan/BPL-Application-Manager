import { useEffect, useState } from 'react';
import { api } from '@/api/client';
import { API } from '@/api/endpoints';
import { Alert } from '@/components/ui/Alert';
import { LoadingBlock } from '@/components/ui/Spinner';
import { useUiText } from '@/lib/uiTextContext';
import { Row, Section } from './HealthSection';
import {
  AboutCard,
  CertificateCard,
  ConnectedSystemsCard,
  ResourcesCard,
  TechnicalDetails,
  TrafficCard,
  type OpenMetrics,
} from './HealthCards';
import { HealthBadge } from './HealthBadge';
import { timeAgo } from './healthState';
import { HistoryToggle } from './HistoryToggle';
import { MetricHistory, type MetricKey } from './MetricHistory';
import { formatDuration, historyRefreshMs } from './panelFormat';
import type { HealthHistory } from './types';
import type { HealthLiveData } from './useHealthLive';

/** Green pulsing dot while readings arrive live; gray "Polling" when the connection is down. */
function LiveIndicator({ live }: { live: boolean }): JSX.Element {
  const text = useUiText();
  return (
    <span
      className="inline-flex items-center gap-1.5 text-xs font-medium text-muted"
      title={live ? text('health.liveHint') : 'Live connection is down; refreshing every 10 seconds'}
    >
      <span className={`h-2 w-2 rounded-full ${live ? 'animate-pulse bg-ok' : 'bg-idle/60'}`} />
      {live ? text('health.live') : text('health.polling')}
    </span>
  );
}

/**
 * All the health information for one application, as a stack of cards.
 * The live readings are handed in (the page owns them, because its header
 * needs them too); the long-range history chart is loaded here.
 */
export function HealthPanel({ applicationId, data }: { applicationId: number; data: HealthLiveData }): JSX.Element {
  // The Availability row always covers the last day.
  const hours = 24;
  const [open, setOpen] = useState<OpenMetrics>({
    response: false,
    cpu: false,
    memory: false,
    disk: false,
  });
  const toggle = (k: MetricKey) => setOpen((o) => ({ ...o, [k]: !o[k] }));
  const [history, setHistory] = useState<HealthHistory | null>(null);
  const [, setTick] = useState(0);
  const { latest, samples, live, loading, error } = data;
  const text = useUiText();

  // The long-range chart is not pushed: its points cover minutes to hours,
  // so a refresh every minute is plenty.
  useEffect(() => {
    // Set when the application changes or the panel closes: an answer after that is for another one.
    let stale = false;
    async function loadHistory() {
      try {
        const loaded = await api.get<HealthHistory>(API.APPLICATIONS.HEALTH_HISTORY(applicationId, hours));
        if (!stale) setHistory(loaded);
      } catch {
        // keep the previous chart; connection problems show in the live part
      }
    }
    void loadHistory();
    const timer = setInterval(() => void loadHistory(), historyRefreshMs(hours));
    return () => {
      stale = true;
      clearInterval(timer);
    };
  }, [applicationId, hours]);

  // Keeps "checked 8s ago" and the uptime counter moving between readings.
  useEffect(() => {
    const clock = setInterval(() => setTick((n) => n + 1), 1000);
    return () => clearInterval(clock);
  }, []);

  const snap = latest?.snapshot ?? null;
  const resources = snap?.resources;
  const traffic = snap?.traffic;
  const errorRate =
    traffic?.requestCount && traffic.errorCount !== undefined
      ? (traffic.errorCount / traffic.requestCount) * 100
      : null;
  const startedAtMs = snap?.startedAt ? new Date(snap.startedAt).getTime() : null;
  const uptimeSeconds = startedAtMs !== null ? Math.max(0, (Date.now() - startedAtMs) / 1000) : null;
  const days = latest?.sslDaysRemaining ?? null;

  return (
    <div className="space-y-4">
      {latest?.monitored && (
        <div className="flex flex-wrap items-center gap-3">
          <HealthBadge health={latest} />
          <LiveIndicator live={live} />
          <span className="text-xs text-muted">
            {text('health.lastChecked', { ago: latest.checkedAt ? timeAgo(latest.checkedAt) : '—' })}
            {latest.pollIntervalSeconds
              ? ` · ${text('health.checkEvery', { interval: `${latest.pollIntervalSeconds}s` })}`
              : ''}
          </span>
        </div>
      )}
      {loading ? (
        <LoadingBlock label={text('health.loading')} className="py-8" />
      ) : error ? (
        <Alert>{error}</Alert>
      ) : !latest || !latest.monitored ? (
        <Section title={text('health.title')}>
          <p className="py-4 text-center text-sm text-muted">{text('health.notSetUp')}</p>
        </Section>
      ) : (
        <>
          {latest.error && <Alert tone="warning">Last check problem: {latest.error}</Alert>}

          <Section title={text('health.vital.title')}>
            <dl>
              <Row label={text('health.vital.reachable')}>
                {latest.reachable ? text('health.vital.yes') : text('health.vital.no')}
              </Row>
              {latest.responseMs != null && (
                <>
                  <Row label={text('health.metric.response')}>
                    <span className="inline-flex items-center gap-1">
                      {latest.responseMs} ms
                      <HistoryToggle
                        open={open.response}
                        onClick={() => toggle('response')}
                        label={text('health.history.metric.response')}
                      />
                    </span>
                  </Row>
                  {open.response && (
                    <div className="pb-2 pt-1">
                      <MetricHistory applicationId={applicationId} metric="response" samples={samples} />
                    </div>
                  )}
                </>
              )}
              {uptimeSeconds !== null && (
                <Row label={text('health.vital.runningFor')}>{formatDuration(uptimeSeconds)}</Row>
              )}
              {history?.availabilityPercent != null && (
                <Row label={text('health.vital.availability')}>
                  {text('health.vital.availabilityValue', {
                    percent: `${history.availabilityPercent.toFixed(1)}%`,
                    failed: String(history.failedChecks),
                    checks: String(history.checks),
                  })}
                </Row>
              )}
            </dl>
          </Section>

          {(resources?.cpu || resources?.memory || resources?.disk) && (
            <ResourcesCard
              resources={resources}
              open={open}
              toggle={toggle}
              applicationId={applicationId}
              samples={samples}
            />
          )}

          {snap?.checks && snap.checks.length > 0 && <ConnectedSystemsCard checks={snap.checks} />}

          {traffic && <TrafficCard traffic={traffic} errorRate={errorRate} />}

          {latest.sslNotAfter && <CertificateCard expires={latest.sslNotAfter} days={days} />}

          {snap?.app && <AboutCard app={snap.app} build={snap.build} />}

          <TechnicalDetails latest={latest} snap={snap} />
        </>
      )}
    </div>
  );
}
