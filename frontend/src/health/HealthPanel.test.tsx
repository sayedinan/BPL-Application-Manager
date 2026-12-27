// What the health panel shows for the readings it is given, and how it loads the history.
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { Badge } from '@/components/ui/Badge';
import { HealthPanel } from './HealthPanel';
import type { HealthHistory, HealthLatest, HealthSnapshot } from './types';
import type { HealthLiveData, HealthSample } from './useHealthLive';
import { UiTextContext } from '@/lib/uiTextContext';
import { formatWhen } from './panelFormat';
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

async function show(data: HealthLiveData, overrides = {}) {
  render(
    <UiTextContext.Provider value={overrides}>
      <HealthPanel applicationId={7} data={data} />
    </UiTextContext.Provider>,
  );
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
    [1, '1 day', 'error'],
    [0, '0 days', 'error'],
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

describe('Health panel: default texts', () => {
  const open = async (name: string) => {
    fireEvent.click(screen.getByRole('button', { name }));
    await flush();
  };

  it('writes the whole message when monitoring is not set up', async () => {
    await show(live({ monitored: false }));

    expect(section('Health').getByText(/^Health monitoring/).textContent).toBe(
      'Health monitoring is not set up for this application. A Sys.Admin can set it up from the Applications page.',
    );
  });

  it('explains the live mark, and shows a dash before the first check', async () => {
    await show(live(reading({ checkedAt: null, pollIntervalSeconds: undefined })));

    expect(screen.getByText('LIVE').title).toBe('Readings arrive the moment each check finishes');
    expect(screen.getByText(/^Last checked/).textContent).toBe('Last checked —');
  });

  it('names the toggles and the range buttons', async () => {
    await show(live(reading()));
    expect(screen.getByRole('button', { name: 'Show disk history' }).title).toBe('Show history');

    await open('Show disk history');

    expect(screen.getByRole('button', { name: 'Hide disk history' }).title).toBe('Hide history');
    expect(screen.getByRole('group', { name: 'Time range' }).textContent).toBe('Live1 day7 days1 month');
  });

  it.each([
    [{ freeGb: 5.04, minFreeGb: 2 }, 'Disk5.0 GB free (minimum 2 GB) · 95.0%'],
    [{ freeGb: 5.04, path: '/data' }, 'Disk5.0 GB free on /data · 95.0%'],
    [{ freeGb: 5.04 }, 'Disk5.0 GB free · 95.0%'],
  ])('writes the disk detail for %o', async (disk, shown) => {
    await show(live(reading({ snapshot: snapshot({ resources: { disk: { usedPercent: 95, ...disk } } }) })));

    expect(screen.getByRole('progressbar', { name: 'Disk' }).parentElement!.textContent).toBe(shown);
  });

  it('counts requests without a window', async () => {
    await show(live(reading({ snapshot: snapshot({ traffic: { requestCount: 1200 } }) })));

    expect(section('Traffic').getByText('Requests').parentElement!.textContent).toBe('Requests1,200');
  });

  it('names a documentation link', async () => {
    const app = { name: 'Orders', links: { docs: 'https://docs.example.com' } };
    await show(live(reading({ snapshot: snapshot({ app }) })));

    expect(section('About this application').getByText('Documentation').parentElement!.textContent).toBe(
      'DocumentationOpen',
    );
  });

  it('captions the history graph with its period', async () => {
    await show(live(reading()));

    await open('Show CPU history');

    expect(screen.getByText(/red marks/).textContent).toBe(
      `${formatWhen(served[24]!.points[0]!.t)} to now · red marks show failed checks`,
    );
  });

  it('labels the live graph, also when the last check gave no reading', async () => {
    await show(live(reading(), { samples: [sample(1, 10), sample(2, 20), sample(3, null)] }));
    await open('Show CPU history');
    await open('Live');

    expect(screen.getByRole('img', { name: 'CPU over the last 3 checks' })).toBeTruthy();
    expect(screen.getByText('no reading')).toBeTruthy();
  });
});

describe('Health panel: renamed texts', () => {
  const open = async (name: string) => {
    fireEvent.click(screen.getByRole('button', { name }));
    await flush();
  };
  const bar = (name: string) => screen.getByRole('progressbar', { name });
  const row = (label: string) => screen.getByText(label, { selector: 'dt' }).parentElement!.textContent;

  it('renames the status line, the states and the vital signs', async () => {
    const overrides = {
      'health.liveHint': 'Pushed',
      'health.live': 'Now',
      'health.polling': 'Asking',
      'health.lastChecked': 'Seen {ago}',
      'health.checkEvery': 'every {interval}',
      'health.loading': 'Wait',
      'health.title': 'State',
      'health.notSetUp': 'No monitoring',
      'health.vital.title': 'Pulse',
      'health.vital.reachable': 'Answers',
      'health.vital.yes': 'Aye',
      'health.vital.no': 'Nay',
      'health.vital.runningFor': 'Up for',
      'health.vital.availability': 'Day',
      'health.vital.availabilityValue': '{failed}/{checks} failed, {percent} passed',
    };

    await show(live(reading()), overrides);
    expect(screen.getByText('Now').title).toBe('Pushed');
    expect(screen.getByText(/^Seen/).textContent).toBe('Seen 8s ago · every 10s');
    expect(section('Pulse').getByText('Answers')).toBeTruthy();
    expect(row('Answers')).toBe('AnswersAye');
    expect(row('Up for')).toBe('Up for1d 1h 1m 1s');
    expect(row('Day')).toBe('Day3/200 failed, 98.5% passed');
    cleanup();

    await show(live(reading({ reachable: false }), { live: false }), overrides);
    expect(screen.getByText('Asking').title).toBe('Live connection is down; refreshing every 10 seconds');
    expect(row('Answers')).toBe('AnswersNay');
    cleanup();

    await show(live(null, { loading: true }), overrides);
    expect(text()).toContain('Wait');
    cleanup();

    await show(live({ monitored: false }), overrides);
    expect(section('State').getByText('No monitoring')).toBeTruthy();
  });

  it('renames the cards and their rows', async () => {
    await show(live(reading()), {
      'health.resources.title': 'Load',
      'health.memory.detail': '{limit} total, {used} used',
      'health.disk.freeOn': '{path} has {free}',
      'health.disk.minimum': '[needs {min}]',
      'health.systems.title': 'Links out',
      'health.traffic.title': 'Visits',
      'health.traffic.requests': 'Calls',
      'health.traffic.requestsValue': '{count} per {window}',
      'health.traffic.errors': 'Faults',
      'health.traffic.errorRate': 'Fault share',
      'health.traffic.latency': 'Delay',
      'health.about.title': 'Facts',
      'health.about.description': 'What',
      'health.about.environment': 'Where',
      'health.about.version': 'Release',
      'health.about.deployed': 'Shipped',
      'health.about.owner': 'Team',
      'health.about.contact': 'Mail',
      'health.technical.title': 'Internals',
      'health.technical.httpStatus': 'Code',
      'health.technical.failedChecks': 'Misses',
      'health.technical.reportedAt': 'Sent at',
      'health.technical.contractVersion': 'Format',
      'health.technical.commit': 'Revision',
      'health.technical.branch': 'Line',
    });

    expect(section('Load').getByText('CPU')).toBeTruthy();
    expect(bar('Memory').parentElement!.textContent).toBe('Memory1000 MB total, 750 used · 75.0%');
    expect(bar('Disk').parentElement!.textContent).toBe('Disk/data has 5.0 GB [needs 2 GB] · 95.0%');
    expect(section('Links out').getByRole('list')).toBeTruthy();
    expect(section('Visits').getByText('Calls')).toBeTruthy();
    expect(row('Calls')).toBe('Calls1,200 per 15 min');
    expect(row('Faults')).toBe('Faults30');
    expect(row('Fault share')).toBe('Fault share2.5%');
    expect(row('Delay')).toBe('Delay46 ms');
    expect(section('Facts').getByText('What')).toBeTruthy();
    expect(row('What')).toBe('WhatTakes orders');
    expect(row('Where')).toBe('Whereprod');
    expect(row('Release')).toBe('Release2.1');
    expect(screen.getByText('Shipped')).toBeTruthy();
    expect(row('Team')).toBe('TeamTeam A');
    expect(row('Mail')).toBe('Maila@example.com');
    expect(screen.getByText('Internals').tagName).toBe('SUMMARY');
    expect(row('Code')).toBe('Code200');
    expect(row('Misses')).toBe('Misses0');
    expect(screen.getByText('Sent at')).toBeTruthy();
    expect(row('Format')).toBe('Format1.0');
    expect(row('Revision')).toBe('Revisionabc123');
    expect(row('Line')).toBe('Linemain');
  });

  it('renames the disk detail without a path', async () => {
    await show(live(reading({ snapshot: snapshot({ resources: { disk: { usedPercent: 95, freeGb: 5.04 } } }) })), {
      'health.disk.free': 'left: {free}',
    });

    expect(bar('Disk').parentElement!.textContent).toBe('Diskleft: 5.0 GB · 95.0%');
  });

  it('renames the metrics in the gauges and graphs, with the same values and colours', async () => {
    await show(live(reading(), { samples: [sample(1, 10), sample(2, 20)] }), {
      'health.metric.response': 'Speed',
      'health.metric.cpu': 'Processor',
      'health.metric.memory': 'RAM',
      'health.metric.disk': 'Storage',
    });

    expect(screen.getByText('Speed', { selector: 'dt' })).toBeTruthy();
    expect(bar('Processor').getAttribute('aria-valuenow')).toBe('12');
    expect(bar('Processor').firstElementChild!.className).toContain('bg-ok');
    expect(bar('RAM').firstElementChild!.className).toContain('bg-warn');
    expect(bar('Storage').firstElementChild!.className).toContain('bg-danger');

    await open('Show CPU history');
    expect(screen.getByRole('img', { name: 'Processor over the selected period' })).toBeTruthy();
    expect(text()).toContain('latest 13.0% · peak 13.0%');
    await open('Live');
    expect(screen.getByRole('img', { name: 'Processor over the last 2 checks' })).toBeTruthy();
  });

  it('renames the toggles, which still open the right graph', async () => {
    await show(live(reading()), {
      'health.history.show': 'Open {metric}',
      'health.history.hide': 'Close {metric}',
      'health.history.showHint': 'Open it',
      'health.history.hideHint': 'Close it',
      'health.history.metric.response': 'speed',
      'health.history.metric.cpu': 'processor',
      'health.history.metric.memory': 'RAM',
      'health.history.metric.disk': 'storage',
    });
    for (const name of ['speed', 'processor', 'RAM', 'storage']) {
      expect(screen.getByRole('button', { name: `Open ${name}` }).title).toBe('Open it');
    }

    await open('Open processor');

    const toggle = screen.getByRole('button', { name: 'Close processor' });
    expect(toggle.title).toBe('Close it');
    expect(toggle.getAttribute('aria-expanded')).toBe('true');
    expect(screen.getByRole('img', { name: 'CPU over the selected period' })).toBeTruthy();
  });

  it('renames the range buttons, with the same requests', async () => {
    await show(live(reading()), {
      'health.range.live': 'Same',
      'health.range.day': 'Same',
      'health.range.week': 'Week',
      'health.range.month': 'Month',
      'health.range.label': 'Span',
      'health.history.notEnough': 'Too little',
    });
    await open('Show CPU history');
    const buttons = () => within(screen.getByRole('group', { name: 'Span' })).getAllByRole('button');
    const pressed = () => buttons().map((b) => b.getAttribute('aria-pressed'));
    expect(buttons().map((b) => b.textContent)).toEqual(['Same', 'Same', 'Week', 'Month']);
    expect(pressed()).toEqual(['false', 'true', 'false', 'false']);
    const before = historyCalls().length;

    await open('Week');

    expect(historyCalls()).toHaveLength(before + 1);
    expect(historyCalls().at(-1)![0]).toBe('/applications/7/health/history?hours=168');
    expect(pressed()).toEqual(['false', 'false', 'true', 'false']);
    expect(text()).toContain('Too little');
  });

  it('renames the graph texts', async () => {
    const overrides = {
      'health.history.period': 'since {from}',
      'health.history.loading': 'Fetching',
      'health.history.collecting': 'Hold on',
      'health.history.lastChecks': '{count} readings',
      'health.chart.values': 'now {latest}, top {peak}',
      'health.chart.label': '{metric} in time',
      'health.chart.liveLabel': '{count} of {metric}',
      'health.chart.noReading': 'nothing',
    };
    await show(live(reading(), { samples: [sample(1, 10)] }), overrides);
    await open('Show CPU history');
    expect(screen.getByRole('img', { name: 'CPU in time' })).toBeTruthy();
    expect(text()).toContain('now 13.0%, top 13.0%');
    expect(text()).toContain(`since ${formatWhen(served[24]!.points[0]!.t)}`);
    await open('Live');
    expect(text()).toContain('Hold on');
    cleanup();

    await show(live(reading(), { samples: [sample(1, 10), sample(2, null)] }), overrides);
    await open('Show CPU history');
    await open('Live');
    expect(screen.getByRole('img', { name: '2 of CPU' })).toBeTruthy();
    expect(screen.getByText('nothing')).toBeTruthy();
    expect(text()).toContain('2 readings');

    vi.mocked(api.get).mockReturnValue(new Promise(() => {}));
    await open('1 month');
    expect(text()).toContain('Fetching');
  });

  it.each([
    [20, 'Lapsed', '20 d', '20 d'],
    [-1, 'Lapsed', '{count} d', 'Lapsed'],
  ])('renames a certificate with %i days left, in the same colour', async (days, expired, _, label) => {
    await show(live(reading({ sslDaysRemaining: days })));
    const tone = section('Security certificate').getByText(days < 0 ? 'Expired' : `${days} days`).className;
    cleanup();

    await show(live(reading({ sslDaysRemaining: days })), {
      'health.certificate.title': 'Cert',
      'health.certificate.expires': 'Ends',
      'health.certificate.timeLeft': 'Left',
      'health.certificate.expired': expired,
      'health.certificate.days': '{count} d',
    });

    expect(screen.getByText('Ends')).toBeTruthy();
    expect(screen.getByText('Left')).toBeTruthy();
    expect(section('Cert').getByText(label).className).toBe(tone);
  });

  it('renames one day apart from other counts', async () => {
    const renamed = { 'health.certificate.days': '{count} d', 'health.certificate.days.one': '{count} single' };
    for (const [days, label] of [
      [1, '1 single'],
      [0, '0 d'],
      [2, '2 d'],
    ] as const) {
      await show(live(reading({ sslDaysRemaining: days })), renamed);
      expect(section('Security certificate').getByText(label)).toBeTruthy();
      cleanup();
    }
  });

  it('renames the link labels, keeping the links safe', async () => {
    await show(live(reading()), {
      'health.about.link.app': 'Site',
      'health.about.link.docs': 'Manual',
      'health.about.link.runbook': 'Playbook',
      'health.about.link.open': 'Visit',
    });

    const links = screen.getAllByRole('link', { name: 'Visit' });
    expect(links.map((a) => a.getAttribute('href'))).toEqual(['https://orders.example.com', 'http://wiki/run']);
    expect(
      links.every((a) => a.getAttribute('rel') === 'noopener noreferrer' && a.getAttribute('target') === '_blank'),
    ).toBe(true);
    expect(row('Site')).toBe('SiteVisit');
    expect(row('Playbook')).toBe('PlaybookVisit');
    expect(screen.queryByText('Manual')).toBeNull();
  });

  it('leaves what the application sent, and the failure message, as they are', async () => {
    await show(live(reading({ status: 'DOWN', error: 'Timed out' })), { 'status.down': 'Broken' });

    expect(screen.getByText('Broken')).toBeTruthy();
    expect(section('Connected systems').getByRole('list').textContent).toContain('cacheDOWN');
    expect(text()).toContain('Last check problem: Timed out');
  });
});
