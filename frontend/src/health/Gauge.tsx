import type { ReactNode } from 'react';

/** A bar showing how full a resource is: green, then amber from 70%, red from 90%. */
export function Gauge({
  label,
  percent,
  detail,
  toggle,
}: {
  label: string;
  percent: number | null | undefined;
  detail?: string;
  /** Optional button shown right after the label (opens the history graph). */
  toggle?: ReactNode;
}): JSX.Element | null {
  if (percent == null) return null;
  const color = percent >= 90 ? 'bg-danger' : percent >= 70 ? 'bg-warn' : 'bg-ok';
  const width = Math.min(100, Math.max(0, percent));
  return (
    <div>
      <div className="mb-1 flex justify-between gap-2 text-xs">
        <span className="inline-flex items-center gap-1 font-medium text-ink">
          {label}
          {toggle}
        </span>
        <span className="text-muted">
          {detail ? `${detail} · ` : ''}
          {percent.toFixed(1)}%
        </span>
      </div>
      <div
        className="h-2 overflow-hidden rounded-full bg-rule"
        role="progressbar"
        aria-label={label}
        aria-valuemin={0}
        aria-valuemax={100}
        aria-valuenow={Math.round(width)}
      >
        <div className={`h-full rounded-full ${color}`} style={{ width: `${width}%` }} />
      </div>
    </div>
  );
}
