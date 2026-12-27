// What one application's page shows, and how often it asks the server.
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { Link, MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ApplicationDetailsPage } from '@/app/ApplicationDetailsPage';
import { ApiError, api } from '@/api/client';
import { UiTextContext } from '@/lib/uiTextContext';

vi.mock('@/api/client', () => {
  class FakeApiError extends Error {}
  return { ApiError: FakeApiError, api: { get: vi.fn() } };
});
let role: string;
vi.mock('@/auth/AuthContext', () => ({ useAuth: () => ({ user: { role } }) }));

let latest: Record<string, unknown> | null;
vi.mock('@/app/logs/useLogFeed', () => ({
  useLogFeed: () => ({
    lines: [],
    auditRows: [],
    auditTotal: 0,
    historyError: null,
    historyLoading: false,
    reconnectAttempt: 0,
  }),
}));
vi.mock('@/components/ui/Toast', () => ({ useToast: () => ({ push: vi.fn() }) }));
vi.mock('@/health/useHealthLive', () => ({ useHealthLive: () => ({ latest }) }));
vi.mock('@/health/UptimeBar', () => ({
  UptimeBar: ({ applicationId }: { applicationId: number }) => <p>uptime bar {applicationId}</p>,
}));
vi.mock('@/health/HealthPanel', () => ({ HealthPanel: () => <p>health panel</p> }));
vi.mock('@/health/HealthSection', () => ({
  Section: ({ title, children }: { title: string; children: React.ReactNode }) => (
    <section aria-label={title}>{children}</section>
  ),
  Row: ({ label, children }: { label: string; children: React.ReactNode }) => (
    <p>
      {label}: {children}
    </p>
  ),
}));
vi.mock('@/health/HealthSettingsModal', () => ({ HealthSettingsModal: () => <p>settings dialog</p> }));
vi.mock('@/health/MaintenanceModal', () => ({
  MaintenanceModal: ({ current }: { current: unknown }) => <p>maintenance dialog {JSON.stringify(current)}</p>,
}));

const NOW = new Date('2026-03-01T12:00:00Z');
const at = (iso: string) => new Date(iso).toLocaleString();

let apps: { id: number; name: string; online: boolean; startedAt: string | null }[];
const stats = {
  createdAt: '2026-01-05T00:00:00Z',
  totalUptimeSeconds: 90061,
  totalDowntimeSeconds: -5,
  currentlyOnline: true,
  currentStreakStartedAt: '2026-03-01T10:00:00Z',
  lastRanAt: null,
  lastWentOnlineAt: '2026-03-01T10:00:00Z',
  lastWentOfflineAt: null,
  recentTransitions: [{ online: true, at: '2026-03-01T10:00:00Z' }],
};

const pass = (ms = 0) => act(() => vi.advanceTimersByTimeAsync(ms));
const calls = (path: string) => vi.mocked(api.get).mock.calls.filter(([p]) => p === path).length;
const text = () => document.body.textContent!;
const section = (name: string) => screen.getByRole('region', { name }).textContent!;

async function show(name = 'Orders', overrides: Record<string, string> = {}) {
  render(
    <UiTextContext.Provider value={overrides}>
      <MemoryRouter initialEntries={[`/apps/${name}`]}>
        <Link to="/apps/Billing">go to Billing</Link>
        <Routes>
          <Route path="/apps/:name" element={<ApplicationDetailsPage />} />
        </Routes>
      </MemoryRouter>
    </UiTextContext.Provider>,
  );
  await pass();
}

beforeEach(() => {
  vi.useFakeTimers();
  vi.setSystemTime(NOW);
  role = 'SYS_ADMIN';
  latest = null;
  apps = [
    { id: 1, name: 'Orders', online: true, startedAt: '2026-03-01T10:00:00Z' },
    { id: 2, name: 'Billing', online: false, startedAt: null },
  ];
  vi.mocked(api.get).mockImplementation((path: string) =>
    Promise.resolve((path === '/applications' ? apps : stats) as never),
  );
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.resetAllMocks();
});

describe('Application page', () => {
  it('shows the state, the running time and the history', async () => {
    await show();

    expect(screen.getByRole('heading', { name: 'Orders' })).toBeTruthy();
    expect(section('Status')).toContain('State: Online');
    expect(section('Status')).toContain(`Started: ${at('2026-03-01T10:00:00Z')}`);
    expect(section('Status')).toContain('Running for: 0d 2h 0m 0s');
    expect(section('Status')).toContain(`Added: ${new Date(stats.createdAt).toLocaleDateString()}`);
    const history = section('Uptime history');
    expect(history).toContain('uptime bar 1');
    expect(history).toContain('Total uptime: 1d 1h 1m 1s');
    expect(history).toContain('Total downtime: 0d 0h 0m 0s');
    expect(history).toContain('Last ran: Never');
    expect(history).toContain(`Online since: ${at('2026-03-01T10:00:00Z')}`);
    expect(history).toContain('Last went offline: —');
    expect(history).toContain('Recent changes');
    expect(text()).toContain('health panel');
  });

  it('counts the running time up every second', async () => {
    await show();

    await pass(1000);

    expect(section('Status')).toContain('Running for: 0d 2h 0m 1s');
  });

  it('asks for the list every 5 seconds and the history every 10', async () => {
    await show();
    expect([calls('/applications'), calls('/applications/1/stats')]).toEqual([1, 1]);

    await pass(4999);
    expect(calls('/applications')).toBe(1);
    await pass(1);
    expect(calls('/applications')).toBe(2);
    await pass(5000);

    expect([calls('/applications'), calls('/applications/1/stats')]).toEqual([3, 2]);
  });

  it('stops asking once the page is closed', async () => {
    await show();
    cleanup();

    await pass(30_000);

    expect(vi.mocked(api.get).mock.calls).toHaveLength(2);
  });

  it('shows no running time while offline', async () => {
    await show('Billing');

    expect(section('Status')).toContain('State: Offline');
    expect(section('Status')).toContain('Started: —');
    expect(section('Status')).not.toContain('Running for');
  });

  it('shows the new application after following a link to it', async () => {
    await show();

    fireEvent.click(screen.getByRole('link', { name: 'go to Billing' }));
    await pass();

    expect(screen.getByRole('heading', { name: 'Billing' })).toBeTruthy();
    expect(section('Uptime history')).toContain('uptime bar 2');
    expect(calls('/applications/2/stats')).toBe(1);
  });

  it('does not show the last application’s history under the next one', async () => {
    await show();
    vi.mocked(api.get).mockImplementation((path: string) =>
      path === '/applications' ? Promise.resolve(apps as never) : new Promise<never>(() => {}),
    );

    fireEvent.click(screen.getByRole('link', { name: 'go to Billing' }));
    await pass();

    expect(section('Uptime history')).toContain('Loading history…');
  });

  it('says when the application is not in the list', async () => {
    await show('Nothing');

    expect(screen.getByRole('heading', { name: 'Application not found' })).toBeTruthy();
    expect(vi.mocked(api.get).mock.calls.every(([p]) => p === '/applications')).toBe(true);
  });

  it('shows why the application could not be loaded', async () => {
    vi.mocked(api.get).mockRejectedValue(new (ApiError as unknown as new (m: string) => Error)('Server is busy'));

    await show();

    expect(text()).toContain('Server is busy');
    expect(screen.getByRole('link', { name: '← Dashboard' })).toBeTruthy();
  });

  it('keeps a loading note in place of the history until it arrives', async () => {
    vi.mocked(api.get).mockImplementation((path: string) =>
      path === '/applications' ? Promise.resolve(apps as never) : Promise.reject(new Error('no')),
    );

    await show();

    expect(section('Uptime history')).toContain('Loading history…');
    expect(section('Status')).not.toContain('Added');
  });

  it('offers health settings to a Sys.Admin only', async () => {
    await show();
    fireEvent.click(screen.getByRole('button', { name: 'Health settings' }));
    expect(text()).toContain('settings dialog');
    cleanup();
    role = 'USER';

    await show();

    expect(screen.queryByRole('button', { name: 'Health settings' })).toBeNull();
  });

  it('announces a running maintenance window', async () => {
    latest = {
      maintenanceStartsAt: '2026-03-01T11:00:00Z',
      maintenanceUntil: '2026-03-01T13:00:00Z',
      maintenanceBy: 'sam',
      maintenanceNote: 'patching',
    };

    await show();

    expect(text()).toContain(
      `In maintenance until ${at('2026-03-01T13:00:00Z')} (started by sam). Offline and online alerts are held back. Note: patching`,
    );
    fireEvent.click(screen.getByRole('button', { name: 'Maintenance on' }));
    expect(text()).toContain(
      'maintenance dialog {"startsAt":"2026-03-01T11:00:00Z","endsAt":"2026-03-01T13:00:00Z","active":true,"note":"patching"}',
    );
  });

  it('announces a scheduled maintenance window', async () => {
    latest = { maintenanceStartsAt: '2026-03-02T11:00:00Z', maintenanceUntil: '2026-03-02T13:00:00Z' };

    await show();

    expect(text()).toContain(
      `Maintenance scheduled from ${at('2026-03-02T11:00:00Z')} to ${at('2026-03-02T13:00:00Z')}. Alerts are held back only during that time.`,
    );
    expect(text()).not.toContain('In maintenance until');
    expect(screen.getByRole('button', { name: 'Maintenance scheduled' })).toBeTruthy();
  });

  it('opens the maintenance dialog empty when there is no window', async () => {
    await show();

    fireEvent.click(screen.getByRole('button', { name: 'Maintenance' }));

    expect(text()).toContain('maintenance dialog null');
  });
});

describe('Application page: logs', () => {
  it('shows a Logs section', async () => {
    await show();

    expect(screen.getByRole('heading', { name: 'Logs' })).toBeTruthy();
  });

  it('admin sees View audit entries link', async () => {
    role = 'ADMIN';
    apps[0]!.name = 'BPL Order Engine';
    await show('BPL Order Engine');

    expect(screen.getByRole('link', { name: 'View audit entries' }).getAttribute('href')).toBe(
      '/logs?app=BPL%20Order%20Engine',
    );
  });

  it('SYS_ADMIN sees View audit entries link', async () => {
    role = 'SYS_ADMIN';
    await show();

    expect(screen.getByRole('link', { name: 'View audit entries' }).getAttribute('href')).toBe('/logs?app=Orders');
  });

  it('encodes an application name like "A & B" in the audit link', async () => {
    apps[0]!.name = 'A & B';
    await show('A & B');

    expect(screen.getByRole('link', { name: 'View audit entries' }).getAttribute('href')).toBe('/logs?app=A%20%26%20B');
  });

  it('plain user sees no audit link', async () => {
    role = 'USER';
    await show();

    expect(screen.queryByRole('link', { name: 'View audit entries' })).toBeNull();
  });
});

describe('Application page: default text', () => {
  it('explains why an application is not found', async () => {
    await show('Nothing');

    expect(screen.getByText("It may have been deleted, or it isn't assigned to you.")).toBeTruthy();
  });

  it('says that the application is loading', async () => {
    vi.mocked(api.get).mockImplementation(() => new Promise<never>(() => {}));

    await show();

    expect(screen.getByText('Loading application…')).toBeTruthy();
  });

  it('shows the running time under the name', async () => {
    await show();

    expect(screen.getByText('Running for 0d 2h 0m 0s')).toBeTruthy();
  });

  it('says since when it has been offline', async () => {
    vi.mocked(api.get).mockImplementation((path: string) =>
      Promise.resolve((path === '/applications' ? apps : { ...stats, currentlyOnline: false }) as never),
    );

    await show();

    expect(section('Uptime history')).toContain(`Offline since: ${at('2026-03-01T10:00:00Z')}`);
  });

  it('announces a running window without a name or a note', async () => {
    latest = { maintenanceStartsAt: '2026-03-01T11:00:00Z', maintenanceUntil: '2026-03-01T13:00:00Z' };

    await show();

    expect(screen.getByRole('alert', { hidden: false }).textContent).toBe(
      `In maintenance until ${at('2026-03-01T13:00:00Z')}. Offline and online alerts are held back.`,
    );
  });
});

describe('Application page: renamed text', () => {
  const from = '2026-03-01T11:00:00Z';
  const to = '2026-03-01T13:00:00Z';
  const names = {
    'application.button.maintenance': 'Plan work',
    'application.button.maintenanceOn': 'Work on',
    'application.button.maintenanceScheduled': 'Work planned',
  };

  it.each([
    ['Plan work', null, 'null'],
    [
      'Work on',
      { maintenanceStartsAt: from, maintenanceUntil: to },
      `{"startsAt":"${from}","endsAt":"${to}","active":true,"note":null}`,
    ],
    [
      'Work planned',
      { maintenanceStartsAt: '2026-03-02T11:00:00Z', maintenanceUntil: '2026-03-02T13:00:00Z' },
      '{"startsAt":"2026-03-02T11:00:00Z","endsAt":"2026-03-02T13:00:00Z","active":false,"note":null}',
    ],
  ])('opens the maintenance dialog from "%s"', async (button, window, current) => {
    latest = window;
    await show('Orders', names);

    fireEvent.click(screen.getByRole('button', { name: button }));

    expect(text()).toContain(`maintenance dialog ${current}`);
  });

  it('opens health settings from the renamed button, for a Sys.Admin only', async () => {
    const overrides = { 'application.button.healthSettings': 'Checks' };
    await show('Orders', overrides);
    fireEvent.click(screen.getByRole('button', { name: 'Checks' }));
    expect(text()).toContain('settings dialog');
    cleanup();
    role = 'USER';

    await show('Orders', overrides);

    expect(screen.queryByRole('button', { name: 'Checks' })).toBeNull();
  });

  it('keeps the address of the renamed audit link, and hides it from a plain user', async () => {
    const overrides = { 'application.logs.link.audit': 'History of actions', 'application.logs.title': 'Output' };
    apps[0]!.name = 'A & B';
    await show('A & B', overrides);
    expect(screen.getByRole('heading', { name: 'Output' })).toBeTruthy();
    expect(screen.getByRole('link', { name: 'History of actions' }).getAttribute('href')).toBe('/logs?app=A%20%26%20B');
    cleanup();
    role = 'USER';

    await show('A & B', overrides);

    expect(screen.queryByRole('link', { name: 'History of actions' })).toBeNull();
  });

  it('renames the header and the not-found and loading text', async () => {
    await show('Orders', { 'application.runningFor': 'Up {duration}' });
    expect(screen.getByText('Up 0d 2h 0m 0s')).toBeTruthy();
    cleanup();

    await show('Nothing', {
      'application.notFound.title': 'Gone',
      'application.notFound.description': 'Nothing here.',
    });
    expect(screen.getByRole('heading', { name: 'Gone' })).toBeTruthy();
    expect(screen.getByText('Nothing here.')).toBeTruthy();
    cleanup();
    vi.mocked(api.get).mockImplementation(() => new Promise<never>(() => {}));

    await show('Orders', { 'application.loading': 'Fetching' });
    expect(screen.getByText('Fetching')).toBeTruthy();
  });

  it('renames the sections and rows, and keeps their values', async () => {
    await show('Orders', {
      'application.status.title': 'Now',
      'application.status.state': 'Condition',
      'application.status.started': 'Began',
      'application.status.runningFor': 'Up for',
      'application.status.added': 'Created',
      'application.history.title': 'Past',
      'application.history.totalUptime': 'Time up',
      'application.history.totalDowntime': 'Time down',
      'application.history.lastRan': 'Ran',
      'application.history.never': 'Not yet',
      'application.history.onlineSince': 'Up since',
      'application.history.offlineSince': 'Down since',
      'application.history.lastOnline': 'Came up',
      'application.history.lastOffline': 'Went down',
      'application.history.recentChanges': 'Changes',
    });

    expect(section('Now')).toContain('Condition: Online');
    expect(section('Now')).toContain(`Began: ${at(from.replace('11', '10'))}`);
    expect(section('Now')).toContain('Up for: 0d 2h 0m 0s');
    expect(section('Now')).toContain(`Created: ${new Date(stats.createdAt).toLocaleDateString()}`);
    const history = section('Past');
    expect(history).toContain('Time up: 1d 1h 1m 1s');
    expect(history).toContain('Time down: 0d 0h 0m 0s');
    expect(history).toContain('Ran: Not yet');
    expect(history).toContain(`Up since: ${at('2026-03-01T10:00:00Z')}`);
    expect(history).not.toContain('Down since');
    expect(history).toContain(`Came up: ${at('2026-03-01T10:00:00Z')}`);
    expect(history).toContain('Went down: —');
    expect(history).toContain('Changes');
  });

  it('renames "Offline since" on its own, and the history loading note', async () => {
    vi.mocked(api.get).mockImplementation((path: string) =>
      Promise.resolve((path === '/applications' ? apps : { ...stats, currentlyOnline: false }) as never),
    );
    await show('Orders', { 'application.history.offlineSince': 'Down since' });
    expect(section('Uptime history')).toContain(`Down since: ${at('2026-03-01T10:00:00Z')}`);
    cleanup();
    vi.mocked(api.get).mockImplementation((path: string) =>
      path === '/applications' ? Promise.resolve(apps as never) : new Promise<never>(() => {}),
    );

    await show('Orders', { 'application.history.loading': 'Fetching history' });

    expect(section('Uptime history')).toContain('Fetching history');
  });

  const notices = {
    'application.maintenance.active': 'Work until {to}.',
    'application.maintenance.activeBy': 'Work until {to} by {name}.',
    'application.maintenance.note': 'Why: {note}',
    'application.maintenance.scheduled': 'Work from {from} to {to}.',
  };

  it.each([
    [{}, `Work until ${at(to)}.`],
    [{ maintenanceBy: 'sam' }, `Work until ${at(to)} by sam.`],
    [{ maintenanceNote: 'patching' }, `Work until ${at(to)}. Why: patching`],
    [{ maintenanceBy: 'sam', maintenanceNote: 'until {to}' }, `Work until ${at(to)} by sam. Why: until {to}`],
  ])('renames the running notice with %j', async (extra, expected) => {
    latest = { maintenanceStartsAt: from, maintenanceUntil: to, ...extra };

    await show('Orders', notices);

    expect(screen.getByRole('alert').textContent).toBe(expected);
  });

  it('renames the scheduled notice', async () => {
    latest = { maintenanceStartsAt: '2026-03-02T11:00:00Z', maintenanceUntil: '2026-03-02T13:00:00Z' };

    await show('Orders', notices);

    expect(screen.getByRole('alert').textContent).toBe(
      `Work from ${at('2026-03-02T11:00:00Z')} to ${at('2026-03-02T13:00:00Z')}.`,
    );
  });

  it('shows the default notice when the override leaves out {to}', async () => {
    latest = { maintenanceStartsAt: from, maintenanceUntil: to };

    await show('Orders', { 'application.maintenance.active': 'Work is on.' });

    expect(screen.getByRole('alert').textContent).toBe(
      `In maintenance until ${at(to)}. Offline and online alerts are held back.`,
    );
  });

  it('makes no extra requests', async () => {
    await show();
    const plain = vi.mocked(api.get).mock.calls.map(([p]) => p);
    cleanup();
    vi.mocked(api.get).mockClear();

    await show('Orders', { ...names, ...notices, 'application.status.title': 'Now' });

    expect(section('Now')).toContain('State: Online');
    expect(vi.mocked(api.get).mock.calls.map(([p]) => p)).toEqual(plain);
  });
});
