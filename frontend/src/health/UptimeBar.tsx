import { useEffect, useMemo, useState } from 'react';
import { api } from '@/api/client';
import { API } from '@/api/endpoints';
import { useUiText } from '@/lib/uiTextContext';
import { RangeButtons } from './RangeButtons';
import type { UptimeBars } from './types';
import { barTitle, browserZone, lastMinute, shortDate, time, type UptimeBar as Bar } from './uptimeFormat';

const OPTIONS = [
  { key: 'day', labelKey: 'uptime.range.day', count: 24 }, // today, 1 bar = 1 hour
  { key: 'week', labelKey: 'uptime.range.week', count: 7 }, // today + 6 days before, 1 bar = 1 calendar day
  { key: 'month', labelKey: 'uptime.range.month', count: 30 }, // today + 29 days before, 1 bar = 1 calendar day
] as const;
type Key = (typeof OPTIONS)[number]['key'];

export function UptimeBar({ applicationId }: { applicationId: number }): JSX.Element {
  const text = useUiText();
  const [range, setRange] = useState<Key>('day');
  const [data, setData] = useState<UptimeBars | null>(null);
  const opt = OPTIONS.find((o) => o.key === range) ?? OPTIONS[0];
  const hourly = opt.key === 'day';

  useEffect(() => {
    let cancelled = false;
    const tz = browserZone();
    const load = () =>
      api
        .get<UptimeBars>(API.APPLICATIONS.HEALTH_UPTIME(applicationId, opt.key, tz))
        .then((d) => {
          if (!cancelled) setData(d);
        })
        .catch(() => {
          // keep what we had
        });
    void load();
    const timer = setInterval(() => void load(), 60000);
    return () => {
      cancelled = true;
      clearInterval(timer);
    };
  }, [applicationId, opt.key]);

  const ready = data !== null && data.range === opt.key;
  const bars: Bar[] = useMemo(() => (ready && data ? data.bars : []), [ready, data]);
  const pct = ready && data ? data.availabilityPercent : null;
  const pctColor = pct === null ? '' : pct >= 99 ? 'text-ok' : pct >= 90 ? 'text-warn' : 'text-danger';

  const leftLabel = bars.length ? (hourly ? time(new Date(bars[0].start)) : shortDate(new Date(bars[0].start))) : '';
  const rightLabel = bars.length ? (hourly ? time(lastMinute(bars[bars.length - 1])) : text('uptime.today')) : '';

  return (
    <div>
      <div className="mb-2 flex flex-wrap items-center justify-between gap-2">
        <span className={`text-sm font-semibold ${pctColor}`}>
          {text('uptime.availability', { percent: pct === null ? '—' : `${pct.toFixed(1)}%` })}
        </span>
        <RangeButtons
          options={OPTIONS.map((o) => ({ key: o.key, label: text(o.labelKey) }))}
          value={range}
          onChange={(k) => setRange(k)}
        />
      </div>

      <div
        className="flex h-9 gap-[2px]"
        role="img"
        aria-label={text('uptime.bars.label', { range: text(opt.labelKey) })}
      >
        {(bars.length ? bars : Array.from({ length: opt.count }, () => null)).map((b, i) => (
          <div
            key={i}
            title={b ? barTitle(b, hourly, text) : undefined}
            className="flex flex-1 flex-col-reverse overflow-hidden rounded-sm bg-rule"
          >
            {b &&
              b.slices.map(([checks, failed], k) => (
                <div
                  key={k}
                  className={checks === 0 ? '' : failed > 0 ? 'bg-danger' : 'bg-ok'}
                  style={{ flex: '1 1 0%' }}
                />
              ))}
          </div>
        ))}
      </div>

      <div className="mt-1 flex justify-between text-[11px] text-muted">
        <span>{leftLabel}</span>
        <span>{rightLabel}</span>
      </div>
      {ready && data && data.checks === 0 && <p className="mt-1 text-xs text-muted">{text('uptime.none')}</p>}
    </div>
  );
}
