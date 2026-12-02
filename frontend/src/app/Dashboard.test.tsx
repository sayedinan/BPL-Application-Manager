// What the Dashboard shows, what the buttons send, and how often it asks the server.
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { Dashboard } from '@/app/Dashboard';
import { ApiError, api } from '@/api/client';
import type { HealthLatest } from '@/health/types';
import type { StatusEvent } from '@/lib/liveStream';

vi.mock('@/api/client', () => {
  class FakeApiError extends Error {
    constructor(
      message: string,
      public status: number,
      public code: string | null,
      public details: unknown,
    ) {
      super(message);
    }
  }
  return { ApiError: FakeApiError, api: { get: vi.fn(), post: vi.fn() } };
});

let role: string;
vi.mock('@/auth/AuthContext', () => ({ useAuth: () => ({ user: { id: 'me', role } }) }));
const push = vi.fn();
vi.mock('@/components/ui/Toast', () => ({ useToast: () => ({ push }) }));
vi.mock('@/health/DayStrip', () => ({
  DayStrip: ({ applicationId }: { applicationId: number }) => <i>strip {applicationId}</i>,
  DayAxis: () => <i>axis</i>,
}));

// The live connection: tests send events through these handlers.
let streamListener: (connected: boolean) => void;
const healthHandlers = new Map<number, (health: HealthLatest) => void>();
const statusHandlers = new Map<number, (event: StatusEvent) => void>();
const stopped: string[] = [];
vi.mock('@/lib/liveStream', () => ({
  onLiveStreamState: (listener: (connected: boolean) => void) => {
    streamListener = listener;
    listener(false);
    return () => {};
  },
  subscribeHealth: (id: number, handler: (health: HealthLatest) => void) => {
    healthHandlers.set(id, handler);
    return () => stopped.push(`health ${id}`);
  },
  subscribeStatus: (id: number, handler: (event: StatusEvent) => void) => {
    statusHandlers.set(id, handler);
    return () => stopped.push(`status ${id}`);
  },
}));

const NOW = new Date('2026-03-01T12:00:00Z');
const ago = (seconds: number) => new Date(NOW.getTime() - seconds * 1000).toISOString();
const failure = (message: string, code: string | null = null) =>
  new (ApiError as unknown as new (m: string, s: number, c: string | null, d: unknown) => Error)(
    message,
    500,
    code,
    null,
  );

const app = (id: number, name: string, online: boolean, groupName: string | null = null) => ({
  id,
  name,
  online,
  startedAt: online ? ago(7200) : null,
  groupName,
});
const reading = (more: Partial<HealthLatest> = {}): HealthLatest => ({
  monitored: true,
  pollIntervalSeconds: 10,
  checkedAt: ago(5),
  reachable: true,
  status: 'UP',
  responseMs: 20,
  ...more,
});

let apps: ReturnType<typeof app>[];
let health: Record<number, HealthLatest>;

const pass = (ms = 0) => act(() => vi.advanceTimersByTimeAsync(ms));
const text = () => document.body.textContent!;
const listCalls = () => vi.mocked(api.get).mock.calls.filter(([p]) => p === '/applications').length;
const healthCalls = (id: number) =>
  vi.mocked(api.get).mock.calls.filter(([p]) => p === `/applications/${id}/health`).length;
// Only the rows of the application list: the "needs attention" band has list items too.
const rowElements = () => [...document.querySelectorAll<HTMLElement>('section li')];
const rowOf = (name: string) =>
  within(rowElements().find((li) => li.querySelector('a')?.textContent === name) ?? document.body);
const rowText = (name: string) => rowElements().find((li) => li.querySelector('a')?.textContent === name)!.textContent;
const names = () => rowElements().map((li) => li.querySelector('a')!.textContent);
const press = async (name: string | RegExp, scope: ReturnType<typeof within> | typeof screen = screen) => {
  fireEvent.click(scope.getByRole('button', { name }));
  await pass();
};

async function show(whoAmI = 'SYS_ADMIN') {
  role = whoAmI;
  render(
    <MemoryRouter>
      <Dashboard />
    </MemoryRouter>,
  );
  await pass();
}

beforeEach(() => {
  vi.useFakeTimers();
  vi.setSystemTime(NOW);
  healthHandlers.clear();
  statusHandlers.clear();
  stopped.length = 0;
  apps = [app(1, 'Alpha', true), app(2, 'Beta', false), app(3, 'Gamma', true)];
  health = { 1: reading(), 2: reading({ reachable: false, status: null }), 3: reading({ status: 'DEGRADED' }) };
  vi.mocked(api.get).mockImplementation((path: string) => {
    if (path === '/applications') return Promise.resolve(apps as never);
    const id = Number(path.match(/applications\/(\d+)\/health/)?.[1]);
    return health[id] ? Promise.resolve(health[id] as never) : Promise.reject(new Error('none'));
  });
  vi.mocked(api.post).mockResolvedValue(undefined as never);
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.resetAllMocks();
});

describe('Dashboard: loading', () => {
  it('shows a loading note first', async () => {
    vi.mocked(api.get).mockReturnValue(new Promise(() => {}));

    await show();

    expect(screen.getByRole('status').textContent).toBe('Loading applications…');
  });

  it('offers a retry when the first load fails', async () => {
    vi.mocked(api.get).mockRejectedValue(failure('Server is busy'));
    await show();
    expect(text()).toContain("Couldn't load applications");
    expect(text()).toContain('Server is busy');
    vi.mocked(api.get).mockImplementation(() => Promise.resolve(apps as never));

    await press('Try again');

    expect(screen.getByRole('link', { name: 'Alpha' })).toBeTruthy();
  });

  it('keeps the list and shows the problem when a later refresh fails', async () => {
    await show();
    vi.mocked(api.get).mockRejectedValue(failure('Server is busy'));

    await pass(5000);

    expect(screen.getByRole('link', { name: 'Alpha' })).toBeTruthy();
    expect(text()).toContain('Server is busy');
  });

  it.each([
    ['SYS_ADMIN', 'No applications yet', 'Add application'],
    ['USER', 'No applications assigned', null],
  ])('says there are none for a %s', async (who, title, action) => {
    apps = [];

    await show(who);

    expect(text()).toContain(title);
    expect(!!screen.queryByRole('link', { name: 'Add application' })).toBe(action !== null);
  });
});

describe('Dashboard: no applications for an Admin', () => {
  // An Admin sees every application, so being told to ask for an assignment would be wrong.
  it('is told that none exist yet, not that none are assigned', async () => {
    apps = [];

    await show('ADMIN');

    expect(text()).toContain('No applications yet');
    expect(text()).toContain('Ask a Sys.Admin to add one');
    expect(text()).not.toContain('assign');
  });
});

describe('Dashboard: the list', () => {
  it('shows worst first, then by name', async () => {
    await show();

    expect(names()).toEqual(['Beta', 'Gamma', 'Alpha']);
  });

  it('shows each row’s state and a plain line about its health', async () => {
    await show();

    expect(rowOf('Alpha').getAllByText('Healthy')[0]).toBeTruthy();
    expect(rowText('Alpha')).toContain('Up 2h 0m · 20 ms · checked 5s ago');
    expect(rowOf('Gamma').getAllByText('Degraded')[0]).toBeTruthy();
    expect(rowText('Beta')).toContain('Not running · Unreachable · 20 ms');
  });

  it('says when health is not monitored, or could not be read', async () => {
    health = { 1: { monitored: false } as HealthLatest, 2: reading() };
    await show();

    expect(rowOf('Alpha').getByText(/Health not monitored/)).toBeTruthy();
    expect(rowOf('Gamma').getByText(/Health data unavailable/)).toBeTruthy();
  });

  it('shows a maintenance window', async () => {
    health[1] = reading({ maintenanceUntil: new Date(NOW.getTime() + 3600_000).toISOString() });
    await show();

    expect(rowOf('Alpha').getAllByText('Maintenance')[0]).toBeTruthy();
    expect(rowOf('Alpha').getByText(/alerts held back/)).toBeTruthy();
  });

  it('counts the applications in the tiles', async () => {
    await show();

    const tile = (name: string) =>
      within(screen.getByRole('group', { name: 'Filter applications' })).getByRole('button', { name: new RegExp(name) })
        .textContent;
    expect([tile('Applications'), tile('Healthy'), tile('Need attention'), tile('Maintenance')]).toEqual([
      'Applications3',
      'Healthy1',
      'Need attention2',
      'Maintenance0',
    ]);
  });

  it('filters by a tile and clears the filter', async () => {
    await show();

    await press(/^Need attention/);
    expect(names()).toEqual(['Beta', 'Gamma']);
    await press(/^Need attention/);

    expect(names()).toHaveLength(3);
  });

  it('searches by name, and says when nothing matches', async () => {
    await show();

    fireEvent.change(screen.getByRole('searchbox', { name: 'Search applications' }), { target: { value: ' GAM ' } });
    expect(names()).toEqual(['Gamma']);
    fireEvent.change(screen.getByRole('searchbox', { name: 'Search applications' }), { target: { value: 'zzz' } });
    expect(text()).toContain('No applications match');
    await press('Clear filters');

    expect(names()).toHaveLength(3);
  });

  it('names what needs attention', async () => {
    await show();

    expect(text()).toContain('2 need attention');
    const band = screen.getByText('2 need attention').closest('div')!;
    expect(band.textContent).toContain('Beta (Offline)');
    expect(band.textContent).toContain('Gamma (Degraded)');
  });

  it('names four and folds the rest into a button', async () => {
    apps = Array.from({ length: 6 }, (_, i) => app(i + 1, `App ${i + 1}`, false));
    health = {};
    await show();

    expect(screen.getByText('6 need attention')).toBeTruthy();
    await press('and 2 more');

    expect(names()).toHaveLength(6);
  });
});

describe('Dashboard: groups', () => {
  beforeEach(() => {
    apps = [
      app(1, 'Alpha', true, 'Back office'),
      app(2, 'Beta', true, 'Shop'),
      app(3, 'Gamma', false, 'Shop'),
      app(4, 'Delta', true),
    ];
    health = { 1: reading(), 2: reading(), 3: reading({ reachable: false, status: null }), 4: reading() };
  });

  it('puts the group with a problem first, and ungrouped last', async () => {
    await show();

    const headings = screen.getAllByRole('heading', { level: 2 }).map((h) => h.textContent);
    // The group with a problem comes first even though 'Back office' sorts before 'Shop'.
    expect(headings).toEqual(['Shop', 'Back office', 'Ungrouped']);
  });

  it('counts the healthy ones of each group', async () => {
    await show();

    const summary = (heading: string) =>
      screen.getByRole('heading', { name: heading }).parentElement!.querySelector<HTMLElement>('.tabular')!;
    expect(summary('Shop').textContent).toBe('1 of 2 healthy');
    expect(summary('Shop').className).toContain('text-danger');
    expect(summary('Back office').textContent).toBe('1 of 1 healthy');
    expect(summary('Back office').className).toContain('text-ok');
  });

  it('shows no headings when nothing has a group', async () => {
    apps = apps.map((a) => ({ ...a, groupName: null }));

    await show();

    expect(screen.queryByRole('heading', { level: 2 })).toBeNull();
  });
});

describe('Dashboard: start and stop', () => {
  it('starts an application with a request key, reloads and says so', async () => {
    await show();

    await press('Start Beta');

    const [path, body, options] = vi.mocked(api.post).mock.calls[0]!;
    expect(path).toBe('/applications/2/start');
    expect(body).toBeUndefined();
    expect((options as { headers: Record<string, string> }).headers['Idempotency-Key']).toMatch(/^[0-9a-f-]{36}$/);
    expect(push).toHaveBeenCalledWith('success', 'Started Beta.');
    expect(listCalls()).toBeGreaterThanOrEqual(2);
  });

  it('shows that it is working, and keeps the button still for a moment afterwards', async () => {
    let finish: () => void = () => {};
    vi.mocked(api.post).mockImplementation(() => new Promise((r) => (finish = () => r(undefined as never))));
    await show();

    await press('Start Beta');
    expect(rowOf('Beta').getByRole('button', { name: 'Starting…' })).toBeTruthy();
    finish();
    await pass();
    expect(rowOf('Beta').getByRole<HTMLButtonElement>('button', { name: 'Start Beta' }).disabled).toBe(true);
    await pass(1199);
    expect(rowOf('Beta').getByRole<HTMLButtonElement>('button', { name: 'Start Beta' }).disabled).toBe(true);
    await pass(1);

    expect(rowOf('Beta').getByRole<HTMLButtonElement>('button', { name: 'Start Beta' }).disabled).toBe(false);
  });

  it('asks before stopping, and says how long it has been up', async () => {
    await show();

    await press('Stop Alpha');
    expect(api.post).not.toHaveBeenCalled();
    const dialog = within(screen.getByRole('dialog'));
    expect(dialog.getByText('Stop Alpha?')).toBeTruthy();
    expect(dialog.getByText(/It has been up 2h 0m\./)).toBeTruthy();
    await press('Stop Alpha', dialog);

    expect(vi.mocked(api.post).mock.calls[0]![0]).toBe('/applications/1/stop');
    expect(push).toHaveBeenCalledWith('success', 'Stopped Alpha.');
  });

  it('can be cancelled', async () => {
    await show();
    await press('Stop Alpha');

    await press('Cancel', within(screen.getByRole('dialog')));

    expect(api.post).not.toHaveBeenCalled();
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('warns when the script ran but the state was not confirmed', async () => {
    vi.mocked(api.post).mockRejectedValue(failure('x', 'STATUS_CONFIRMATION_TIMEOUT'));
    await show();

    await press('Start Beta');

    expect(push).toHaveBeenCalledWith(
      'error',
      "The start script for Beta ran, but the new status wasn't confirmed in time. Check its real state.",
    );
  });

  it.each(['APPLICATION_BUSY', 'CONFLICT'])('shows the server’s own words for %s', async (code) => {
    vi.mocked(api.post).mockRejectedValue(failure('Another action is running.', code));
    await show();

    await press('Start Beta');

    expect(push).toHaveBeenCalledWith('error', 'Another action is running.');
  });

  it('shows a general message for any other failure', async () => {
    vi.mocked(api.post).mockRejectedValue(failure('boom', 'SSH_COMMAND_FAILED'));
    await show();

    await press('Start Beta');

    expect(push).toHaveBeenCalledWith('error', 'Failed to start Beta — check the server connection and scripts.');
  });
});

describe('Dashboard: staying up to date', () => {
  it('loads the list every 5 seconds', async () => {
    await show();
    expect(listCalls()).toBe(1);

    await pass(4999);
    expect(listCalls()).toBe(1);
    await pass(1);

    expect(listCalls()).toBe(2);
  });

  it('loads every application’s health every 10 seconds without a live connection, 30 with one', async () => {
    await show();
    expect(healthCalls(1)).toBe(1);

    await pass(10_000);
    expect(healthCalls(1)).toBe(2);

    act(() => streamListener(true));
    await pass(20_000);
    expect(healthCalls(1)).toBe(2);
    await pass(10_000);
    expect(healthCalls(1)).toBe(3);
  });

  it('shows a reading the moment it arrives', async () => {
    await show();

    act(() => healthHandlers.get(1)!(reading({ responseMs: 777 })));

    expect(rowOf('Alpha').getByText(/777 ms/)).toBeTruthy();
  });

  it('moves a row to online or offline the moment the server says so', async () => {
    await show();

    act(() => statusHandlers.get(2)!({ applicationId: 2, online: true, transitionedAt: ago(60) }));
    expect(rowOf('Beta').getByRole('button', { name: 'Stop Beta' })).toBeTruthy();
    expect(rowOf('Beta').getByText(/Up 1m/)).toBeTruthy();
    act(() => statusHandlers.get(2)!({ applicationId: 2, online: false, transitionedAt: ago(0) }));

    expect(rowOf('Beta').getByRole('button', { name: 'Start Beta' })).toBeTruthy();
  });

  it('follows each application once, and stops when closed', async () => {
    await show();
    expect([...healthHandlers.keys()]).toEqual([1, 2, 3]);
    expect([...statusHandlers.keys()]).toEqual([1, 2, 3]);

    cleanup();

    expect(stopped.sort()).toEqual(['health 1', 'health 2', 'health 3', 'status 1', 'status 2', 'status 3']);
    const calls = vi.mocked(api.get).mock.calls.length;
    await pass(60_000);
    expect(vi.mocked(api.get).mock.calls).toHaveLength(calls);
  });

  it('warns only after the live connection has been down for 30 seconds', async () => {
    await show();
    const warning = 'Live status updates disconnected';

    await pass(29_999);
    expect(text()).not.toContain(warning);
    await pass(1);
    expect(text()).toContain(warning);
    act(() => streamListener(true));

    expect(text()).not.toContain(warning);
  });
});
