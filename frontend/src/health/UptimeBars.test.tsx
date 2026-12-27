// The uptime bars: the text they write, and how they load and draw.
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { DayAxis, DayStrip } from './DayStrip';
import { UptimeBar } from './UptimeBar';
import type { UptimeBars } from './types';
import { barTitle, downRanges, lastMinute } from './uptimeFormat';
import { UiTextContext } from '@/lib/uiTextContext';
import { uiText, type UiText } from '@/lib/uiText';
import { api } from '@/api/client';

vi.mock('@/api/client', () => ({ ApiError: class extends Error {}, api: { get: vi.fn() } }));

const HOUR = 3600_000;
const START = new Date(2026, 2, 1, 10, 0).getTime(); // local, so the text matches any time zone
type Bar = UptimeBars['bars'][number];
const bar = (more: Partial<Bar> = {}): Bar => ({
  start: new Date(START).toISOString(),
  end: new Date(START + HOUR).toISOString(),
  checks: 12,
  failedChecks: 0,
  future: false,
  slices: Array.from({ length: 12 }, () => [1, 0] as [number, number]),
  ...more,
});
const body = (range: UptimeBars['range'], bars: Bar[], pct: number | null = 99.5): UptimeBars => ({
  range,
  timeZone: 'UTC',
  checks: bars.reduce((n, b) => n + b.checks, 0),
  failedChecks: 0,
  availabilityPercent: pct,
  bars,
});
const english: UiText = (key, values) => uiText({}, key, values);
const clock = (ms: number) => new Date(ms).toLocaleTimeString(undefined, { hour: 'numeric', minute: '2-digit' });

describe('uptime text', () => {
  it('says the last minute of a bar, not the first of the next', () => {
    expect(lastMinute(bar()).getTime()).toBe(START + HOUR - 60_000);
  });

  it('merges neighbouring failed slices into one time range', () => {
    const slices = Array.from(
      { length: 12 },
      (_, i) => [1, i === 3 || i === 4 || i === 11 ? 1 : 0] as [number, number],
    );

    expect(downRanges(bar({ slices }))).toEqual([
      `${clock(START + 15 * 60_000)} – ${clock(START + 24 * 60_000)}`,
      `${clock(START + 55 * 60_000)} – ${clock(START + 59 * 60_000)}`,
    ]);
  });

  it('titles a bar by what happened in it', () => {
    expect(barTitle(bar({ future: true }), true, english)).toContain('· not yet');
    expect(barTitle(bar({ checks: 0 }), true, english)).toContain('· no data');
    expect(barTitle(bar({ checks: 10, failedChecks: 1 }), true, english)).toContain('· 90.0% available');
    expect(barTitle(bar(), true, english)).not.toContain('down');
    expect(barTitle(bar({ checks: 10, failedChecks: 2, slices: [[1, 1]] }), true, english)).toContain('· down ');
  });

  it('writes the whole tooltip of every kind of bar', () => {
    const day = new Date(START).toLocaleDateString(undefined, { month: 'short', day: 'numeric' });
    const hour = `${clock(START)} – ${clock(START + HOUR - 60_000)}`;
    const title = (more: Partial<Bar>) => barTitle(bar(more), true, english);

    expect(title({ future: true })).toBe(`${day}, ${hour} · not yet`);
    expect(title({ checks: 0 })).toBe(`${day}, ${hour} · no data`);
    expect(title({})).toBe(`${day}, ${hour} · 100.0% available`);
    expect(title({ checks: 10, failedChecks: 2, slices: [[10, 2]] })).toBe(
      `${day}, ${hour} · 80.0% available · down ${hour}`,
    );
  });

  it('titles a daily bar by its weekday', () => {
    expect(barTitle(bar(), false, english)).toMatch(/^\w{3},? /);
  });
});

describe('uptime bars', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => {
    cleanup();
    vi.useRealTimers();
    vi.resetAllMocks();
  });
  const pass = (ms = 0) => act(() => vi.advanceTimersByTimeAsync(ms));

  it('draws one tick per hour, tall and red for a failed hour', async () => {
    const bars = [bar(), bar({ failedChecks: 2 }), bar({ checks: 0 }), bar({ future: true })];
    vi.mocked(api.get).mockResolvedValue(body('day', bars, 91.234) as never);

    render(<DayStrip applicationId={7} />);
    await pass();

    expect(api.get).toHaveBeenCalledWith(expect.stringMatching(/^\/applications\/7\/health\/uptime\?range=day&tz=/));
    const ticks = [...screen.getByRole('img').children].map((t) => t.className);
    expect(ticks[0]).toContain('h-3 bg-ok');
    expect(ticks[1]).toContain('h-5 bg-danger');
    expect(ticks[2]).toContain('h-1 bg-rule');
    expect(ticks[3]).toContain('h-px');
    expect(screen.getByText('91.2% up').className).toContain('text-warn');
    expect(screen.getByRole('img').getAttribute('aria-label')).toContain(
      'Today: 91.2% available. Checks failed in the hours starting',
    );
  });

  it.each([
    [99, 'text-ok'],
    [98.9, 'text-warn'],
    [90, 'text-warn'],
    [89.9, 'text-danger'],
  ])('colours %s percent as %s', async (pct, tone) => {
    vi.mocked(api.get).mockResolvedValue(body('day', [bar()], pct) as never);

    render(<DayStrip applicationId={7} />);
    await pass();

    expect(screen.getByText(`${pct.toFixed(1)}% up`).className).toContain(tone);
  });

  it('says so when nothing was recorded yet', async () => {
    vi.mocked(api.get).mockResolvedValue(body('day', [bar({ checks: 0 })], null) as never);

    render(<DayStrip applicationId={7} />);
    await pass();

    expect(screen.getByText('—')).toBeTruthy();
    expect(screen.getByRole('img').getAttribute('aria-label')).toBe('Today: no checks recorded yet');
  });

  it('shows the default texts of the strip', async () => {
    vi.mocked(api.get).mockResolvedValue(body('day', [bar()]) as never);

    render(<DayStrip applicationId={7} />);
    await pass();

    expect(screen.getByRole('img').getAttribute('aria-label')).toBe('Today: 99.5% available. No failed checks.');
    expect(screen.getByTitle("Share of today's health checks that passed").textContent).toBe('99.5% up');
  });

  it('renames the strip’s texts, with the same bars and colours', async () => {
    const show = async (data: UptimeBars, overrides = {}) => {
      cleanup();
      vi.mocked(api.get).mockResolvedValue(data as never);
      render(
        <UiTextContext.Provider value={overrides}>
          <DayStrip applicationId={7} />
        </UiTextContext.Provider>,
      );
      await pass();
    };
    const label = () => screen.getByRole('img').getAttribute('aria-label');
    const ticks = () => [...screen.getByRole('img').children].map((t) => t.className);
    const renamed = {
      'dashboard.strip.none': 'Nothing yet',
      'dashboard.strip.passed': 'All passed, {percent}',
      'dashboard.strip.failed': '{percent}, failed at {hours}',
      'dashboard.strip.percent': '{percent} online',
      'dashboard.strip.percentHint': 'Passed today',
    };
    const failedDay = body('day', [bar(), bar({ failedChecks: 2 })], 91.234);
    await show(failedDay);
    const defaultTicks = ticks();

    await show(failedDay, renamed);
    expect(label()).toBe(`91.2%, failed at ${clock(START)}`);
    expect(ticks()).toEqual(defaultTicks);
    expect(screen.getByTitle('Passed today').textContent).toBe('91.2% online');
    expect(screen.getByText('91.2% online').className).toContain('text-warn');

    await show(body('day', [bar()]), renamed);
    expect(label()).toBe('All passed, 99.5%');

    await show(body('day', [bar({ checks: 0 })], null), renamed);
    expect(label()).toBe('Nothing yet');
    expect(screen.getByText('—')).toBeTruthy();

    await show(body('day', [bar()]), { 'dashboard.strip.percent': 'online' });
    expect(screen.getByText('99.5% up')).toBeTruthy();
  });

  it('says when the history cannot be loaded, and keeps good data when a refresh fails', async () => {
    vi.mocked(api.get).mockRejectedValue(new Error('down'));
    render(<DayStrip applicationId={7} />);
    await pass();
    expect(screen.getByText('History unavailable')).toBeTruthy();
    cleanup();

    vi.mocked(api.get)
      .mockResolvedValueOnce(body('day', [bar()]) as never)
      .mockRejectedValue(new Error('down'));
    render(<DayStrip applicationId={7} />);
    await pass(60_000);

    expect(screen.queryByText('History unavailable')).toBeNull();
    expect(screen.getByText('99.5% up')).toBeTruthy();
  });

  it('refreshes every minute and stops when closed', async () => {
    vi.mocked(api.get).mockResolvedValue(body('day', [bar()]) as never);
    const { unmount } = render(<DayStrip applicationId={7} />);
    await pass();

    await pass(60_000);
    expect(vi.mocked(api.get)).toHaveBeenCalledTimes(2);
    unmount();
    await pass(120_000);

    expect(vi.mocked(api.get)).toHaveBeenCalledTimes(2);
  });

  it('has an hour axis', () => {
    render(<DayAxis />);

    expect(['00', '06', '12', '18'].every((h) => screen.getByText(h))).toBe(true);
  });

  it('shows the range chosen, with the matching labels and a note when empty', async () => {
    vi.mocked(api.get).mockImplementation((path: string) =>
      Promise.resolve(
        (path.includes('range=week')
          ? { ...body('week', [bar(), bar()], null), checks: 0 }
          : body('day', [bar(), bar()])) as never,
      ),
    );
    render(<UptimeBar applicationId={7} />);
    await pass();
    expect(screen.getByText('Availability 99.5%').className).toContain('text-ok');

    fireEvent.click(screen.getByRole('button', { name: '7 days' }));
    await pass();

    expect(vi.mocked(api.get).mock.calls.at(-1)![0]).toMatch(/range=week/);
    expect(screen.getByText('Availability —')).toBeTruthy();
    expect(screen.getByText('Today')).toBeTruthy();
    expect(screen.getByText('No checks recorded in this period yet.')).toBeTruthy();
  });

  it('renames the range buttons and texts, with the same requests', async () => {
    vi.mocked(api.get).mockImplementation((path: string) =>
      Promise.resolve(
        (path.includes('range=week')
          ? { ...body('week', [bar(), bar()], null), checks: 0 }
          : body('day', [bar(), bar()])) as never,
      ),
    );
    const show = async (overrides: Record<string, string>) => {
      cleanup();
      render(
        <UiTextContext.Provider value={overrides}>
          <UptimeBar applicationId={7} />
        </UiTextContext.Provider>,
      );
      await pass();
    };
    await show({
      'uptime.range.day': 'Same',
      'uptime.range.week': 'Week',
      'uptime.range.month': 'Same',
      'uptime.today': 'Now',
      'uptime.availability': 'Up {percent}',
      'uptime.bars.label': 'Bars for {range}',
      'uptime.none': 'Empty',
    });
    const buttons = () => screen.getAllByRole('button');
    expect(buttons().map((b) => b.textContent)).toEqual(['Same', 'Week', 'Same']);
    expect(screen.getByText('Up 99.5%').className).toContain('text-ok');
    expect(screen.getByRole('img', { name: 'Bars for Same' })).toBeTruthy();
    const before = vi.mocked(api.get).mock.calls.length;

    fireEvent.click(screen.getByRole('button', { name: 'Week' }));
    await pass();

    expect(vi.mocked(api.get).mock.calls).toHaveLength(before + 1);
    expect(vi.mocked(api.get).mock.calls.at(-1)![0]).toMatch(/range=week/);
    expect(buttons().map((b) => b.getAttribute('aria-pressed'))).toEqual(['false', 'true', 'false']);
    expect(screen.getByRole('img', { name: 'Bars for Week' })).toBeTruthy();
    expect(screen.getByText('Up —')).toBeTruthy();
    expect(screen.getByText('Now')).toBeTruthy();
    expect(screen.getByText('Empty')).toBeTruthy();

    await show({ 'uptime.availability': 'Up' });
    expect(screen.getByText('Availability 99.5%')).toBeTruthy();
  });

  it.each([
    ['DayStrip', DayStrip],
    ['UptimeBar', UptimeBar],
  ])('renames the bar tooltips of %s, with the same bars', async (_, Component) => {
    const bars = [
      bar({ future: true }),
      bar({ checks: 0 }),
      bar(),
      bar({ checks: 10, failedChecks: 2, slices: [[10, 2]] }),
    ];
    vi.mocked(api.get).mockResolvedValue(body('day', bars) as never);
    const show = async (overrides: Record<string, string>) => {
      cleanup();
      render(
        <UiTextContext.Provider value={overrides}>
          <Component applicationId={7} />
        </UiTextContext.Provider>,
      );
      await pass();
      return [...screen.getByRole('img').children] as HTMLElement[];
    };
    const classes = (ticks: HTMLElement[]) => ticks.map((t) => t.className);
    const defaults = classes(await show({}));

    const ticks = await show({
      'uptime.bar.future': 'later',
      'uptime.bar.noData': 'blank',
      'uptime.bar.available': 'up {percent}',
      'uptime.bar.down': 'out {times}',
    });

    expect(classes(ticks)).toEqual(defaults);
    expect(ticks[0]!.title).toMatch(/ · later$/);
    expect(ticks[1]!.title).toMatch(/ · blank$/);
    expect(ticks[2]!.title).toMatch(/ · up 100\.0%$/);
    expect(ticks[3]!.title).toContain(` · up 80.0% · out ${clock(START)} – `);
  });

  it('shows empty slots until the range has loaded', async () => {
    vi.mocked(api.get).mockReturnValue(new Promise(() => {}));
    render(<UptimeBar applicationId={7} />);
    await pass();

    expect(screen.getByRole('img', { name: 'Availability, 1 day' }).children).toHaveLength(24);
    fireEvent.click(screen.getByRole('button', { name: '30 days' }));
    expect(screen.getByRole('img', { name: 'Availability, 30 days' }).children).toHaveLength(30);
  });
});
