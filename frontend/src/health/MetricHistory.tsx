import { useEffect, useState } from 'react';
import { api } from '@/api/client';
import { API } from '@/api/endpoints';
import { LoadingBlock } from '@/components/ui/Spinner';
import { HistoryChart } from './HistoryChart';
import { RangeButtons } from './RangeButtons';
import { Sparkline } from './Sparkline';
import { formatWhen, historyRefreshMs } from './panelFormat';
import type { HealthHistory } from './types';
import type { HealthSample } from './useHealthLive';

type RangeKey = 'live' | 'day' | 'week' | 'month';
const RANGES: { key: RangeKey; label: string; hours: number }[] = [
  { key: 'live', label: 'Live', hours: 0 },
  { key: 'day', label: '1 day', hours: 24 },
  { key: 'week', label: '7 days', hours: 168 },
  { key: 'month', label: '1 month', hours: 720 },
];

export type MetricKey = 'response' | 'cpu' | 'memory' | 'disk';
const METRICS: Record<
  MetricKey,
  {
    label: string;
    unit: string;
    decimals: number;
    fixedMax?: number;
    pick: (p: HealthHistory['points'][number]) => number | null | undefined;
    live: (s: HealthSample) => number | null;
  }
> = {
  response: {
    label: 'Response time',
    unit: ' ms',
    decimals: 0,
    pick: (p) => p.avgResponseMs,
    live: (s) => s.responseMs,
  },
  cpu: { label: 'CPU', unit: '%', decimals: 1, fixedMax: 100, pick: (p) => p.avgCpuPercent, live: (s) => s.cpu },
  memory: {
    label: 'Memory',
    unit: '%',
    decimals: 1,
    fixedMax: 100,
    pick: (p) => p.avgMemoryPercent,
    live: (s) => s.memory,
  },
  disk: { label: 'Disk', unit: '%', decimals: 1, fixedMax: 100, pick: (p) => p.avgDiskPercent, live: (s) => s.disk },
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
      <RangeButtons options={RANGES} value={range} onChange={setRange} />
      {range === 'live' ? (
        samples.length >= 2 ? (
          <>
            <Sparkline
              label={m.label}
              values={samples.map(m.live)}
              unit={m.unit}
              fixedMax={m.fixedMax}
              decimals={m.decimals}
            />
            <p className="text-xs text-muted">Last {samples.length} checks, since you opened this page</p>
          </>
        ) : (
          <p className="text-xs text-muted">Collecting readings… graph appears after two checks.</p>
        )
      ) : history && history.hours === hours && history.points.length >= 2 ? (
        <>
          <HistoryChart
            label={m.label}
            points={history.points}
            pick={m.pick}
            unit={m.unit}
            fixedMax={m.fixedMax}
            decimals={m.decimals}
          />
          <p className="text-xs text-muted">{formatWhen(history.points[0].t)} to now · red marks show failed checks</p>
        </>
      ) : history && history.hours === hours ? (
        <p className="text-xs text-muted">Not enough data yet.</p>
      ) : (
        <LoadingBlock label="Loading history…" className="py-4" />
      )}
    </div>
  );
}
