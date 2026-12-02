// What the health panel shows for the readings it is given, and how it loads the history.
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { Badge } from '@/components/ui/Badge';
import { HealthPanel } from './HealthPanel';
import type { HealthHistory, HealthLatest, HealthSnapshot } from './types';
import type { HealthLiveData, HealthSample } from './useHealthLive';
import { api } from '@/api/client';

vi.mock('@/api/client', () => ({
  ApiError: class extends Error {},
  api: { get: vi.fn() },
}));

const NOW = new Date('2026-03-01T12:00:00Z');
const ago = (seconds: number) => new Date(NOW.getTime() - seconds * 1000).toISOString();
const inDays = (days: number) => new Date(NOW.getTime() + days * 86400_000).toISOString();

const snapshot = (more: Partial<HealthSnapshot> = {}): HealthSnapshot => ({
  schemaVersion: '1.0',
  status: 'UP',
  timestamp: '2026-03-01T11:59:00Z',
  startedAt: ago(90061),
  app: {
    name: 'Orders',
    description: 'Takes orders',
    environment: 'prod',
    version: '2.1',
    owner: 'Team A',
    contact: 'a@example.com',
    links: { app: 'https://orders.example.com', docs: 'javascript:alert(1)', runbook: 'http://wiki/run' },
  },
  build: { commit: 'abc123', branch: 'main', deployedAt: '2026-02-01T00:00:00Z' },
  resources: {
    cpu: { systemPercent: 12.34, processPercent: 99 },
    memory: { usedPercent: 75, usedMb: 750.4, limitMb: 1000 },
    disk: { usedPercent: 95, freeGb: 5.04, path: '/data', minFreeGb: 2 },
  },
  checks: [
    { name: 'database', status: 'UP', latencyMs: 4.6, message: 'fine' },
    { name: 'queue', status: 'DEGRADED' },
    { name: 'cache', status: 'DOWN' },
    { name: 'mail', status: 'UNKNOWN' },
  ],
  traffic: { requestCount: 1200, errorCount: 30, avgLatencyMs: 45.5, windowMinutes: 15 },
  ...more,
});

const reading = (more: Partial<HealthLatest> = {}): HealthLatest => ({
  monitored: true,
  pollIntervalSeconds: 10,
  checkedAt: ago(8),
  reachable: true,
  httpStatus: 200,
  responseMs: 42,
  status: 'UP',
  error: null,
  consecutiveFailures: 0,
  sslNotAfter: inDays(20),
  sslDaysRemaining: 20,
  snapshot: snapshot(),
  ...more,
});

const live = (latest: HealthLatest | null, more: Partial<HealthLiveData> = {}): HealthLiveData => ({
  latest,
  samples: [],
  live: true,
  loading: false,
  error: null,
  ...more,
});

const sample = (t: number, cpu: number | null): HealthSample => ({ t, cpu, memory: 1, disk: 1, responseMs: 10 });

const history = (hours: number, points: number): HealthHistory => ({
  hours,
  bucketSeconds: 360,
  checks: 200,
  failedChecks: 3,
  availabilityPercent: 98.5,
  points: Array.from({ length: points }, (_, i) => ({
    t: new Date(NOW.getTime() - (points - i) * 360_000).toISOString(),
    checks: 10,
    failedChecks: i === 1 ? 2 : 0,
    avgResponseMs: 40 + i,
    avgCpuPercent: 10 + i,
    avgMemoryPercent: null,
    avgDiskPercent: 50,
  })),
});

let served: Record<number, HealthHistory>;
const flush = () => act(() => vi.advanceTimersByTimeAsync(0));
const pass = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));
const text = () => document.body.textContent!;
const section = (title: string) => within(screen.getByRole('heading', { name: title }).closest('section')!);
const historyCalls = () => vi.mocked(api.get).mock.calls.filter(([p]) => String(p).includes('/health/history'));

async function show(data: HealthLiveData) {
  render(<HealthPanel applicationId={7} data={data} />);
  await flush();
}

beforeEach(() => {
  vi.useFakeTimers();
  vi.setSystemTime(NOW);
  served = { 24: history(24, 4), 168: history(168, 1) };
  vi.mocked(api.get).mockImplementation((path: string) => {
    const hours = Number(path.match(/hours=(\d+)/)?.[1]);
    return Promise.resolve((served[hours] ?? history(hours, 3)) as never);
  });
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.resetAllMocks();
});

describe('Health panel: states', () => {
  it('says it is loading', async () => {
    await show(live(null, { loading: true }));

    expect(text()).toContain('Loading health…');
  });

  it('shows why the data could not be loaded', async () => {
    await show(live(null, { error: 'Server is busy' }));

    expect(text()).toContain('Server is busy');
  });

  it('says when monitoring is not set up', async () => {
    await show(live({ monitored: false }));

    expect(text()).toContain('Health monitoring is not set up for this application.');
    expect(screen.queryByText('LIVE')).toBeNull();
  });

  it('shows the live state and the time of the last check', async () => {
    await show(live(reading()));

    expect(text()).toContain('Healthy');
    expect(text()).toContain('LIVE');
    expect(text()).toContain('Last checked 8s ago · checks about every 10s');
  });

  it('says when it falls back to polling', async () => {
    await show(live(reading(), { live: false }));

    expect(screen.getByText('Polling')).toBeTruthy();
  });

  it('shows the problem of the last check', async () => {
    await show(live(reading({ error: 'Timed out' })));

    expect(text()).toContain('Last check problem: Timed out');
  });
});

describe('Health panel: another application', () => {
  it('does not show the figures of the previous application when its answer arrives late', async () => {
    let answerForFirst: (value: HealthHistory) => void = () => {};
    vi.mocked(api.get).mockImplementationOnce(
      () => new Promise((resolve) => (answerForFirst = resolve as (value: HealthHistory) => void)),
    );
    const data = live(reading());
    const view = render(<HealthPanel applicationId={7} data={data} />);
    await flush();

    view.rerender(<HealthPanel applicationId={8} data={data} />);
    await flush();
    await act(async () => answerForFirst({ ...history(24, 4), checks: 999, failedChecks: 111 }));

    expect(text()).not.toContain('111 of 999');
    expect(text()).toContain('3 of 200 failed');
  });
});

describe('Health panel: cards', () => {
  it('shows the vital signs', async () => {
    await show(live(reading()));

    const vital = section('Vital signs').getByText('Reachable').closest('dl')!.textContent!;
    expect(vital).toContain('ReachableYes');
    expect(vital).toContain('Response time42 ms');
    expect(vital).toContain('Running for1d 1h 1m 1s');
    expect(vital).toContain('Availability (1 day)98.5% of checks passed (3 of 200 failed)');
  });

  it('shows each resource with a colour for how full it is', async () => {
    await show(live(reading()));

    const bar = (name: string) => screen.getByRole('progressbar', { name });
    expect(bar('CPU').getAttribute('aria-valuenow')).toBe('12');
    expect(bar('CPU').firstElementChild!.className).toContain('bg-ok');
    expect(bar('Memory').firstElementChild!.className).toContain('bg-warn');
    expect(bar('Disk').firstElementChild!.className).toContain('bg-danger');
    const resources = section('Resources').getByText('CPU').closest('section')!.textContent!;
    expect(resources).toContain('12.3%');
    expect(resources).toContain('750 of 1000 MB · 75.0%');
    expect(resources).toContain('5.0 GB free on /data (minimum 2 GB) · 95.0%');
  });

  it.each([
    [69.9, 'bg-ok'],
    [70, 'bg-warn'],
    [89.9, 'bg-warn'],
    [90, 'bg-danger'],
  ])('colours a resource at %s percent as %s', async (percent, colour) => {
    await show(live(reading({ snapshot: snapshot({ resources: { cpu: { systemPercent: percent } } }) })));

    expect(screen.getByRole('progressbar', { name: 'CPU' }).firstElementChild!.className).toContain(colour);
  });

  it('uses the process CPU when the system CPU is not reported', async () => {
    const data = snapshot({ resources: { cpu: { processPercent: 33 } } });

    await show(live(reading({ snapshot: data })));

    expect(screen.getByRole('progressbar', { name: 'CPU' }).getAttribute('aria-valuenow')).toBe('33');
    expect(screen.queryByRole('progressbar', { name: 'Memory' })).toBeNull();
  });

  it('lists the connected systems', async () => {
    await show(live(reading()));

    const systems = section('Connected systems').getByRole('list').textContent!;
    expect(systems).toContain('databasefine5 msUP');
    expect(systems).toContain('queueDEGRADED');
    expect(systems).toContain('cacheDOWN');
    expect(systems).toContain('mailUNKNOWN');
  });

  it('shows the traffic and the error rate', async () => {
    await show(live(reading()));

    const traffic = section('Traffic').getByText('Requests').closest('dl')!.textContent!;
    expect(traffic).toContain('Requests1,200 in the last 15 min');
    expect(traffic).toContain('Errors30');
    expect(traffic).toContain('Error rate2.5%');
    expect(traffic).toContain('Average latency46 ms');
  });

  it.each([
    [40, '40 days', 'online'],
    [31, '31 days', 'online'],
    [30, '30 days', 'pending'],
    [15, '15 days', 'pending'],
    [14, '14 days', 'error'],
    [-1, 'Expired', 'error'],
  ] as const)('shows a certificate with %i days left as "%s", in the %s colour', async (days, label, tone) => {
    await show(live(reading({ sslDaysRemaining: days })));

    const shown = section('Security certificate').getByText(label);
    cleanup();
    render(<Badge tone={tone}>{label}</Badge>);
    expect(shown.className).toBe(screen.getByText(label).className);
  });

  it('shows only web links, opened safely', async () => {
    await show(live(reading()));

    const about = section('About this application');
    const links = about.getAllByRole('link');
    expect(links.map((a) => a.getAttribute('href'))).toEqual(['https://orders.example.com', 'http://wiki/run']);
    expect(
      links.every((a) => a.getAttribute('rel') === 'noopener noreferrer' && a.getAttribute('target') === '_blank'),
    ).toBe(true);
    expect(about.getByText('Takes orders')).toBeTruthy();
    expect(about.getByText('Last deployed')).toBeTruthy();
  });

  it('has technical details', async () => {
    await show(live(reading({ consecutiveFailures: 2 })));

    const details = screen.getByText('Technical details').closest('details')!.textContent!;
    expect(details).toContain('HTTP status200');
    expect(details).toContain('Failed checks in a row2');
    expect(details).toContain('Contract version1.0');
    expect(details).toContain('Commitabc123');
    expect(details).toContain('Branchmain');
  });

  it('leaves out what the application does not report', async () => {
    await show(
      live(
        reading({
          snapshot: snapshot({ resources: undefined, checks: [], traffic: undefined, app: undefined }),
          sslNotAfter: null,
        }),
      ),
    );

    for (const title of [
      'Resources',
      'Connected systems',
      'Traffic',
      'Security certificate',
      'About this application',
    ]) {
      expect(screen.queryByRole('heading', { name: title })).toBeNull();
    }
  });
});

describe('Health panel: history', () => {
  it('loads a day of history on opening and again every minute', async () => {
    await show(live(reading()));
    expect(historyCalls().map(([p]) => p)).toEqual(['/applications/7/health/history?hours=24']);

    await pass(59_999);
    expect(historyCalls()).toHaveLength(1);
    await pass(1);
    expect(historyCalls()).toHaveLength(2);
  });

  it('stops loading once closed', async () => {
    await show(live(reading()));
    cleanup();

    await pass(600_000);

    expect(historyCalls()).toHaveLength(1);
  });

  it('keeps the old figures when a refresh fails', async () => {
    await show(live(reading()));
    vi.mocked(api.get).mockRejectedValue(new Error('down'));

    await pass(60_000);

    expect(text()).toContain('98.5% of checks passed');
  });

  it('opens a graph for one reading and loads its own history', async () => {
    await show(live(reading()));

    fireEvent.click(screen.getByRole('button', { name: 'Show response time history' }));
    await flush();

    expect(screen.getByRole('button', { name: 'Hide response time history' }).getAttribute('aria-expanded')).toBe(
      'true',
    );
    expect(historyCalls()).toHaveLength(2);
    expect(screen.getByRole('img', { name: 'Response time over the selected period' })).toBeTruthy();
    expect(text()).toContain('latest 43 ms · peak 43 ms');
  });

  it('shows the CPU graph with a gap for a missing value and red marks for failed checks', async () => {
    served[24] = history(24, 4);
    served[24]!.points[2]!.avgCpuPercent = null;
    await show(live(reading()));

    fireEvent.click(screen.getByRole('button', { name: 'Show CPU history' }));
    await flush();

    const svg = screen.getByRole('img', { name: 'CPU over the selected period' });
    expect(svg.querySelector('path')!.getAttribute('d')!.match(/M/g)).toHaveLength(2);
    expect(svg.querySelectorAll('line')).toHaveLength(1);
    expect(text()).toContain('latest 13.0% · peak 13.0%');
  });

  it('draws nothing for a reading that was never reported', async () => {
    await show(live(reading()));

    fireEvent.click(screen.getByRole('button', { name: 'Show memory history' }));
    await flush();

    expect(screen.queryByRole('img', { name: 'Memory over the selected period' })).toBeNull();
  });

  it('says when there is not enough history', async () => {
    served[24] = history(24, 1);
    await show(live(reading()));

    fireEvent.click(screen.getByRole('button', { name: 'Show disk history' }));
    await flush();

    expect(text()).toContain('Not enough data yet.');
  });

  it('switches to another range, and refreshes it every 5 minutes', async () => {
    await show(live(reading()));
    fireEvent.click(screen.getByRole('button', { name: 'Show response time history' }));
    await flush();

    fireEvent.click(screen.getByRole('button', { name: '7 days' }));
    await flush();

    expect(historyCalls().at(-1)![0]).toBe('/applications/7/health/history?hours=168');
    await pass(299_999);
    expect(historyCalls().filter(([p]) => String(p).endsWith('hours=168'))).toHaveLength(1);
    await pass(1);
    expect(historyCalls().filter(([p]) => String(p).endsWith('hours=168'))).toHaveLength(2);
  });

  it('draws the readings collected since the page was opened for the live range', async () => {
    const samples = [sample(1, 10), sample(2, 20), sample(3, 30)];
    await show(live(reading(), { samples }));

    fireEvent.click(screen.getByRole('button', { name: 'Show CPU history' }));
    await flush();
    fireEvent.click(screen.getByRole('button', { name: 'Live' }));
    await flush();

    expect(text()).toContain('Last 3 checks, since you opened this page');
  });

  it('asks for patience until there are two live readings', async () => {
    await show(live(reading(), { samples: [sample(1, 10)] }));
    fireEvent.click(screen.getByRole('button', { name: 'Show CPU history' }));
    await flush();

    fireEvent.click(screen.getByRole('button', { name: 'Live' }));
    await flush();

    expect(text()).toContain('Collecting readings… graph appears after two checks.');
  });
});

describe('Health panel: clock', () => {
  it('moves the running time and the time of the last check every second', async () => {
    await show(live(reading()));

    await pass(3000);

    expect(text()).toContain('Running for1d 1h 1m 4s');
    expect(text()).toContain('Last checked 11s ago');
  });
});
