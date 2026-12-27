import { useEffect, useState } from 'react';
import { api } from '@/api/client';
import { API } from '@/api/endpoints';
import { LoadingBlock } from '@/components/ui/Spinner';
import type { UiTextKey } from '@/lib/uiText';
import { useUiText } from '@/lib/uiTextContext';
import { HistoryChart } from './HistoryChart';
import { RangeButtons } from './RangeButtons';
import { Sparkline } from './Sparkline';
import { formatWhen, historyRefreshMs } from './panelFormat';
import type { HealthHistory } from './types';
import type { HealthSample } from './useHealthLive';

type RangeKey = 'live' | 'day' | 'week' | 'month';
const RANGES: { key: RangeKey; labelKey: UiTextKey; hours: number }[] = [
  { key: 'live', labelKey: 'health.range.live', hours: 0 },
  { key: 'day', labelKey: 'health.range.day', hours: 24 },
  { key: 'week', labelKey: 'health.range.week', hours: 168 },
  { key: 'month', labelKey: 'health.range.month', hours: 720 },
];

export type MetricKey = 'response' | 'cpu' | 'memory' | 'disk';
const METRICS: Record<
  MetricKey,
  {
    labelKey: UiTextKey;
    unit: string;
    decimals: number;
    fixedMax?: number;
    pick: (p: HealthHistory['points'][number]) => number | null | undefined;
    live: (s: HealthSample) => number | null;
  }
> = {
  response: {
    labelKey: 'health.metric.response',
    unit: ' ms',
    decimals: 0,
    pick: (p) => p.avgResponseMs,
    live: (s) => s.responseMs,
  },
  cpu: {
    labelKey: 'health.metric.cpu',
    unit: '%',
    decimals: 1,
    fixedMax: 100,
    pick: (p) => p.avgCpuPercent,
    live: (s) => s.cpu,
  },
  memory: {
    labelKey: 'health.metric.memory',
    unit: '%',
    decimals: 1,
    fixedMax: 100,
    pick: (p) => p.avgMemoryPercent,
    live: (s) => s.memory,
  },
  disk: {
    labelKey: 'health.metric.disk',
    unit: '%',
    decimals: 1,
    fixedMax: 100,
    pick: (p) => p.avgDiskPercent,
    live: (s) => s.disk,
  },
};

/**
 * The history graph of one metric, with its own range selector (1 day by
 * default). It only exists while opened, so it only loads data then.
 */
export function MetricHistory({
  applicationId,
  metric,
  samples,
}: {
  applicationId: number;
  metric: MetricKey;
  samples: HealthSample[];
}): JSX.Element {
  const text = useUiText();
  const m = METRICS[metric];
  const [range, setRange] = useState<RangeKey>('day');
  const hours = RANGES.find((r) => r.key === range)?.hours ?? 24;
  const [history, setHistory] = useState<HealthHistory | null>(null);

  useEffect(() => {
    if (range === 'live') return;
    let cancelled = false;
    const load = async () => {
      try {
        const h = await api.get<HealthHistory>(API.APPLICATIONS.HEALTH_HISTORY(applicationId, hours));
        if (!cancelled) setHistory(h);
      } catch {
        // keep the previous graph; connection problems show in the live part
      }
    };
    void load();
    const timer = setInterval(() => void load(), historyRefreshMs(hours));
    return () => {
      cancelled = true;
      clearInterval(timer);
    };
  }, [applicationId, hours, range]);

  return (
    <div className="space-y-3">
      <RangeButtons
        options={RANGES.map((r) => ({ key: r.key, label: text(r.labelKey) }))}
        value={range}
        onChange={setRange}
      />
      {range === 'live' ? (
        samples.length >= 2 ? (
          <>
            <Sparkline
              label={text(m.labelKey)}
              values={samples.map(m.live)}
              unit={m.unit}
              fixedMax={m.fixedMax}
              decimals={m.decimals}
            />
            <p className="text-xs text-muted">{text('health.history.lastChecks', { count: String(samples.length) })}</p>
          </>
        ) : (
          <p className="text-xs text-muted">{text('health.history.collecting')}</p>
        )
      ) : history && history.hours === hours && history.points.length >= 2 ? (
        <>
          <HistoryChart
            label={text(m.labelKey)}
            points={history.points}
            pick={m.pick}
            unit={m.unit}
            fixedMax={m.fixedMax}
            decimals={m.decimals}
          />
          <p className="text-xs text-muted">
            {text('health.history.period', { from: formatWhen(history.points[0].t) })}
          </p>
        </>
      ) : history && history.hours === hours ? (
        <p className="text-xs text-muted">{text('health.history.notEnough')}</p>
      ) : (
        <LoadingBlock label={text('health.history.loading')} className="py-4" />
      )}
    </div>
  );
}
