import { useUiText } from '@/lib/uiTextContext';
import type { HealthHistory } from './types';

/**
 * One line chart of a metric over the selected range, drawn from the history
 * buckets. Red marks show buckets that had failed checks. Returns nothing when
 * the application reported no value for the metric in this range, so an
 * application without (say) a disk figure shows no empty chart for it.
 */
export function HistoryChart({
  label,
  points,
  pick,
  unit,
  fixedMax,
  decimals = 0,
}: {
  label: string;
  points: HealthHistory['points'];
  pick: (point: HealthHistory['points'][number]) => number | null | undefined;
  unit: string;
  /** Top of the scale; leave out to scale to the largest value (use 100 for percentages). */
  fixedMax?: number;
  decimals?: number;
}): JSX.Element | null {
  const text = useUiText();
  const values = points.map((p) => pick(p) ?? null);
  const present = values.filter((v): v is number => v !== null);
  if (points.length < 2 || present.length === 0) return null;

  const peak = Math.max(...present);
  const max = fixedMax ?? Math.max(1, peak);
  const width = 300;
  const height = 60;
  const x = (i: number) => (i / (points.length - 1)) * width;
  const y = (v: number) => height - 4 - (Math.min(v, max) / max) * (height - 8);

  // A bucket without a value leaves a gap in the line instead of a drop to zero.
  let path = '';
  let penDown = false;
  values.forEach((v, i) => {
    if (v === null) {
      penDown = false;
      return;
    }
    path += `${penDown ? 'L' : 'M'}${x(i).toFixed(1)},${y(v).toFixed(1)} `;
    penDown = true;
  });
  const latest = [...present].pop() as number;

  return (
    <div>
      <div className="mb-1 flex justify-between gap-2 text-xs">
        <span className="font-medium text-ink">{label}</span>
        <span className="text-muted">
          {text('health.chart.values', {
            latest: `${latest.toFixed(decimals)}${unit}`,
            peak: `${peak.toFixed(decimals)}${unit}`,
          })}
        </span>
      </div>
      <svg
        viewBox={`0 0 ${width} ${height}`}
        preserveAspectRatio="none"
        className="h-16 w-full rounded bg-rule/60"
        role="img"
        aria-label={text('health.chart.label', { metric: label })}
      >
        {points.map((p, i) =>
          p.failedChecks > 0 ? (
            <line
              key={p.t}
              x1={x(i)}
              x2={x(i)}
              y1={0}
              y2={height}
              className="stroke-danger"
              strokeWidth={2}
              opacity={0.5}
              vectorEffect="non-scaling-stroke"
            />
          ) : null,
        )}
        <path
          d={path}
          fill="none"
          className="stroke-accent"
          strokeWidth={1.5}
          strokeLinejoin="round"
          vectorEffect="non-scaling-stroke"
        />
      </svg>
    </div>
  );
}
