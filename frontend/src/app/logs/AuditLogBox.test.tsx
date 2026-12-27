// What the audit log box loads, shows and subscribes to.
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { AuditLogBox } from '@/app/logs/AuditLogBox';
import type { AuditLogRow } from '@/app/auditFormat';
import { ApiError, api } from '@/api/client';
import { UiTextContext } from '@/lib/uiTextContext';

interface FakeClient {
  onConnect?: () => void;
  onWebSocketClose?: () => void;
  topic?: string;
  deliver?: (body: string) => void;
  deactivated: boolean;
}

const clients: FakeClient[] = [];
vi.mock('@stomp/stompjs', () => ({
  ReconnectionTimeMode: { LINEAR: 0, EXPONENTIAL: 1 },
  Client: class {
    onConnect?: () => void;
    onWebSocketClose?: () => void;
    topic?: string;
    deliver?: (body: string) => void;
    deactivated = false;
    constructor(options: Record<string, unknown>) {
      Object.assign(this, options);
      clients.push(this as unknown as FakeClient);
    }
    activate() {}
    deactivate() {
      this.deactivated = true;
    }
    subscribe(topic: string, handler: (message: { body: string }) => void) {
      this.topic = topic;
      this.deliver = (body) => handler({ body });
    }
  },
}));
vi.mock('@/api/client', () => {
  class FakeApiError extends Error {}
  return { ApiError: FakeApiError, api: { get: vi.fn() } };
});
const push = vi.fn();
vi.mock('@/components/ui/Toast', () => ({ useToast: () => ({ push }) }));

const NOW = new Date('2026-03-01T12:00:00Z');
const entry = (id: number, more: Partial<AuditLogRow> = {}): AuditLogRow => ({
  id,
  timestamp: new Date(NOW.getTime() - (100 - id) * 60_000).toISOString(),
  actorUsername: 'alice',
  actorRole: 'ADMIN',
  actionType: 'START_APPLICATION',
  targetApplicationId: 1,
  targetApplicationName: 'Orders',
  targetUserId: null,
  result: 'SUCCESS',
  ...more,
});

let audit: { items: AuditLogRow[]; total?: number };

const client = () => clients[clients.length - 1]!;
const flush = () => act(() => vi.advanceTimersByTimeAsync(0));
const connect = () => act(() => client().onConnect?.());
const live = (body: unknown) => act(() => client().deliver?.(typeof body === 'string' ? body : JSON.stringify(body)));
const text = () => document.body.textContent!;
const entries = () => screen.getByLabelText('Audit log entries').textContent!;

async function show(initialApp?: string, overrides: Record<string, string> = {}) {
  render(
    <UiTextContext.Provider value={overrides}>
      <AuditLogBox initialApp={initialApp} />
    </UiTextContext.Provider>,
  );
  await flush();
}

beforeEach(() => {
  vi.useFakeTimers();
  vi.setSystemTime(NOW);
  clients.length = 0;
  audit = { items: [entry(3, { actorUsername: 'carol' }), entry(2, { actorUsername: 'bob' }), entry(1)], total: 3 };
  vi.mocked(api.get).mockImplementation(() => Promise.resolve(audit as never));
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.resetAllMocks();
});

describe('AuditLogBox', () => {
  it('has no source dropdown and no raw output', async () => {
    await show();

    expect(screen.queryByLabelText('Log source')).toBeNull();
    expect(screen.queryByLabelText('Application log output')).toBeNull();
    expect(vi.mocked(api.get)).toHaveBeenCalledWith('/audit-logs?page=0&size=500');
  });

  it('shows the oldest first, so that the newest is at the bottom', async () => {
    await show();

    const order = ['alice', 'bob', 'carol'].map((name) => entries().indexOf(name));
    expect(order).toEqual([...order].sort((a, b) => a - b));
    expect(text()).toContain('3 entries');
  });

  it('says when there are more entries than it shows', async () => {
    audit.total = 1200;
    await show();

    expect(text()).toContain('Showing the latest 3 of 1200 entries.');
  });

  it('says when there are none', async () => {
    audit = { items: [] };
    await show();

    expect(text()).toContain('No audit entries yet.');
  });

  it('follows the audit topic and adds a new entry once', async () => {
    await show();
    connect();
    expect(client().topic).toBe('/topic/audit-log');

    live(entry(4, { actorUsername: 'dave' }));
    live(entry(4, { actorUsername: 'dave' }));

    expect(entries().match(/dave/g)).toHaveLength(1);
    expect(text()).toContain('4 entries');
  });

  it('ignores a broken message', async () => {
    await show();
    connect();

    live('not json');

    expect(text()).toContain('3 entries');
  });

  it('shows why the history could not be loaded', async () => {
    vi.mocked(api.get).mockImplementation(() =>
      Promise.reject(new (ApiError as unknown as new (m: string) => Error)('Not allowed')),
    );

    await show();

    expect(screen.getByRole('alert').textContent).toBe('Not allowed');
  });

  it('keeps a live audit entry that came before the stored entries, once', async () => {
    let release: (rows: unknown) => void = () => {};
    vi.mocked(api.get).mockImplementation(() => new Promise((resolve) => (release = resolve)));
    await show();
    connect();
    live(entry(4, { actorUsername: 'dave' }));
    live(entry(3, { actorUsername: 'carol' }));

    await act(async () =>
      release({ items: [entry(3, { actorUsername: 'carol' }), entry(2, { actorUsername: 'bob' })], total: 2 }),
    );

    expect(entries().match(/dave/g)).toHaveLength(1);
    expect(entries().match(/carol/g)).toHaveLength(1);
    expect(entries()).toContain('bob');
  });
});

describe('AuditLogBox connection', () => {
  it('gives up showing "Reconnecting…" at the tenth failed attempt, not before', async () => {
    await show();
    const status = () => screen.getAllByRole('status')[0]!.textContent;

    for (let i = 0; i < 9; i++) act(() => client().onWebSocketClose?.());
    expect(status()).toBe('Reconnecting…');
    act(() => client().onWebSocketClose?.());

    expect(status()).toBe('Disconnected');
  });

  it('reconnects on request once it has given up, and loads the entries again', async () => {
    await show();
    for (let i = 0; i < 10; i++) act(() => client().onWebSocketClose?.());
    expect(screen.getByRole('alert').textContent).toContain('WebSocket disconnected');
    audit = { items: [entry(5, { actorUsername: 'erin' }), ...audit.items], total: 4 };

    fireEvent.click(screen.getByRole('button', { name: 'Reconnect now' }));
    await flush();

    expect(clients).toHaveLength(2);
    expect(client().deactivated).toBe(false);
    expect(clients[0]!.deactivated).toBe(true);
    expect(entries()).toContain('erin');
  });
});

describe('AuditLogBox filters', () => {
  const type = (label: string, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } });

  it('searches, filters by user, and clears', async () => {
    await show();

    type('Search audit log', 'bob');
    expect(text()).toContain('1 of 3 entries match');
    fireEvent.click(screen.getByRole('button', { name: 'Clear filters' }));
    type('Filter by user', 'carol');
    expect(entries()).toContain('carol');
    expect(entries()).not.toContain('bob');
    fireEvent.click(screen.getByRole('button', { name: 'Clear filters' }));

    expect(text()).toContain('3 entries');
  });

  it('offers the users, actions and applications that are there', async () => {
    await show();

    const options = (label: string) =>
      [...screen.getByLabelText(label).querySelectorAll('option')].map((o) => o.textContent);
    expect(options('Filter by user')).toEqual(['All users', 'alice', 'bob', 'carol']);
    expect(options('Filter by action')).toEqual(['All actions', 'Started application']);
    expect(options('Filter by application')).toEqual(['All applications', 'Orders']);
  });

  it('says so when nothing matches, and when the dates are the wrong way round', async () => {
    await show();

    type('Search audit log', 'zzz');
    expect(text()).toContain('No entries match these filters.');
    type('Search audit log', '');
    fireEvent.change(document.querySelector('input[type="date"]')!, { target: { value: '2026-03-02' } });
    fireEvent.change(document.querySelectorAll('input[type="date"]')[1]!, { target: { value: '2026-03-01' } });

    expect(text()).toContain('The From date is after the To date.');
  });

  it('preselects app filter from initialApp', async () => {
    audit = {
      items: [
        entry(2, { actorUsername: 'bob', targetApplicationId: 2, targetApplicationName: 'BPL Order Engine' }),
        entry(1, { actorUsername: 'alice' }),
      ],
      total: 2,
    };
    await show('BPL Order Engine');

    expect(screen.getByLabelText<HTMLSelectElement>('Filter by application').value).toBe('BPL Order Engine');
    expect(entries()).toContain('bob');
    expect(entries()).not.toContain('alice');
  });

  it('shows the selected app in the dropdown even when no loaded entry has it', async () => {
    await show('Nope');

    const select = screen.getByLabelText<HTMLSelectElement>('Filter by application');
    expect(select.value).toBe('Nope');
    expect(select.selectedOptions[0]!.textContent).toBe('Nope');
  });

  it('unknown app in URL shows no-match message and can be cleared', async () => {
    await show('Nope');

    expect(text()).toContain('No entries match these filters.');
    fireEvent.click(screen.getByRole('button', { name: 'Clear filters' }));

    expect(text()).toContain('3 entries');
    expect(entries()).toContain('carol');
  });
});

describe('AuditLogBox following the newest entry', () => {
  const box = () => screen.getByLabelText('Audit log entries');
  const scrollTo = (top: number) => {
    Object.defineProperty(box(), 'scrollHeight', { configurable: true, value: 1000 });
    Object.defineProperty(box(), 'clientHeight', { configurable: true, value: 200 });
    box().scrollTop = top;
    fireEvent.scroll(box());
  };

  it('stops following when the reader scrolls up, and resumes with the button', async () => {
    await show();
    await act(() => vi.advanceTimersByTimeAsync(300));

    scrollTo(100);
    expect(screen.getByRole('button', { name: 'Jump to latest' })).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Jump to latest' }));

    expect(screen.queryByRole('button', { name: 'Jump to latest' })).toBeNull();
  });

  it('keeps following while the reader is at the bottom', async () => {
    await show();
    await act(() => vi.advanceTimersByTimeAsync(300));

    scrollTo(800);

    expect(screen.queryByRole('button', { name: 'Jump to latest' })).toBeNull();
  });

  it('ignores a scroll that the page caused itself a moment ago', async () => {
    await show();

    scrollTo(100);

    expect(screen.queryByRole('button', { name: 'Jump to latest' })).toBeNull();
  });
});

const LATEST =
  "Showing the latest 3 of 1200 entries. Search and filters cover these only, so older matches won't appear.";
const REVERSED = (from: string, to: string) =>
  `The ${from} date is after the ${to} date. Change one of them to see entries.`;
const zone = () =>
  new Intl.DateTimeFormat(undefined, { timeZoneName: 'short' })
    .formatToParts(new Date())
    .find((p) => p.type === 'timeZoneName')!.value;
const columns = () => [...document.querySelectorAll('[aria-hidden="true"].sticky > span')].map((s) => s.textContent);
const days = () => [...document.querySelectorAll('li > time:only-child')].map((t) => t.textContent);
const dates = () => document.querySelectorAll<HTMLInputElement>('input[type="date"]');
const reverseDates = () => {
  fireEvent.change(dates()[0]!, { target: { value: '2026-03-02' } });
  fireEvent.change(dates()[1]!, { target: { value: '2026-03-01' } });
};
const twoDays = () => [
  entry(2, { result: 'FAILURE' }),
  entry(1, { timestamp: new Date(NOW.getTime() - 24 * 60 * 60 * 1000).toISOString() }),
];

describe('AuditLogBox default text', () => {
  it('says that the entries are loading', async () => {
    vi.mocked(api.get).mockImplementation(() => new Promise<never>(() => {}));
    await show();

    expect(entries()).toContain('Loading entries…');
  });

  it('names the search box, the dates, the columns, the days and the results', async () => {
    audit = { items: twoDays() };
    await show();

    expect(screen.getByLabelText<HTMLInputElement>('Search audit log').placeholder).toBe('Search');
    expect([...dates()].map((d) => d.closest('label')!.textContent)).toEqual(['From', 'To']);
    expect(columns()).toEqual([`Time (${zone()})`, 'Who', 'What happened', 'Result']);
    expect(days()).toEqual(['Yesterday', 'Today']);
    expect(screen.getByText('Success')).toBeTruthy();
    expect(screen.getByText('Failed')).toBeTruthy();
    expect(screen.getAllByRole('status')[0]!.textContent).toBe('Live');
  });

  it('has these whole sentences', async () => {
    audit.total = 1200;
    await show();

    expect(screen.getByText(/Showing the latest/).textContent).toBe(LATEST);
    reverseDates();
    expect(screen.getByText(/date is after/).textContent).toBe(REVERSED('From', 'To'));
  });

  it('has this whole banner sentence', async () => {
    await show();

    for (let i = 0; i < 10; i++) act(() => client().onWebSocketClose?.());

    expect(screen.getByRole('alert').querySelector('span')!.textContent).toBe(
      'WebSocket disconnected — still retrying every 30s.',
    );
  });
});

describe('AuditLogBox renamed text', () => {
  const names = {
    'auditLog.list.label': 'Entries',
    'auditLog.loading': 'Fetching',
    'auditLog.noMatch': 'Nothing fits.',
    'auditLog.none': 'Nothing yet.',
    'auditLog.filter.search.label': 'Find',
    'auditLog.filter.search.placeholder': 'Look for',
    'auditLog.filter.user.label': 'Person',
    'auditLog.filter.user.all': 'Everyone',
    'auditLog.filter.action.label': 'Deed',
    'auditLog.filter.action.all': 'Every deed',
    'auditLog.filter.application.label': 'Program',
    'auditLog.filter.application.all': 'Every program',
    'auditLog.filter.from': 'Start',
    'auditLog.filter.to': 'End',
    'auditLog.count.matching': '{loaded} read, {shown} fit',
    'auditLog.count.all': 'Total {count}',
    'auditLog.button.clear': 'Reset',
    'auditLog.day.today': 'This day',
    'auditLog.day.yesterday': 'Day before',
    'auditLog.column.time': 'Clock',
    'auditLog.column.who': 'Actor',
    'auditLog.column.what': 'Event',
    'auditLog.column.result': 'Outcome',
    'logFeed.disconnected': 'Gone',
    'logFeed.reconnecting': 'Retrying',
    'logFeed.live': 'On air',
    'logFeed.button.reconnect': 'Try again',
    'logFeed.button.latest': 'Newest',
  };
  const field = (label: string) => screen.getByLabelText<HTMLSelectElement>(label);
  const set = (label: string, value: string) => fireEvent.change(field(label), { target: { value } });
  const options = (label: string) => [...field(label).querySelectorAll('option')].map((o) => [o.value, o.textContent]);
  const list = () => screen.getByLabelText('Entries').textContent!;
  const clear = () => fireEvent.click(screen.getByRole('button', { name: 'Reset' }));
  const withSystem = () => ({
    items: [
      entry(2, { actorUsername: 'app', actorRole: 'SYSTEM', actionType: 'APPLICATION_OFFLINE', result: 'FAILURE' }),
      entry(1),
    ],
  });

  it('keeps the option values, filters, counts and clears', async () => {
    audit = withSystem();
    await show(undefined, names);

    expect(screen.getByLabelText<HTMLInputElement>('Find').placeholder).toBe('Look for');
    expect(options('Person')[0]).toEqual(['', 'Everyone']);
    expect(options('Deed')[0]).toEqual(['', 'Every deed']);
    expect(options('Program')).toEqual([
      ['', 'Every program'],
      ['Orders', 'Orders'],
    ]);
    expect(text()).toContain('Total 2');
    set('Find', 'Started application');
    expect(text()).toContain('2 read, 1 fit');
    expect(list()).toContain('alice');
    clear();
    set('Person', 'System');
    expect(list()).toContain('Went offline (outside the web app)');
    expect(list()).not.toContain('alice');
    clear();

    expect(text()).toContain('Total 2');
  });

  it('shows the default count when an override drops a placeholder', async () => {
    await show(undefined, { ...names, 'auditLog.count.matching': '{shown} fit' });

    set('Find', 'bob');

    expect(text()).toContain('1 of 3 entries match');
  });

  it('renames the columns and days, and leaves the audit content as it is', async () => {
    audit = { items: twoDays(), total: 2 };
    await show(undefined, names);

    expect(columns()).toEqual([`Clock (${zone()})`, 'Actor', 'Event', 'Outcome']);
    expect(days()).toEqual(['Day before', 'This day']);
    expect(list()).toContain('Started application');
    expect(list()).toContain('Admin');
    expect(screen.getByText('Success')).toBeTruthy();
    expect(screen.getByText('Failed')).toBeTruthy();
  });

  it('keeps the two long sentences, with the renamed date labels', async () => {
    audit.total = 1200;
    await show(undefined, names);

    expect(screen.getByText(/Showing the latest/).textContent).toBe(LATEST);
    expect([...dates()].map((d) => d.closest('label')!.textContent)).toEqual(['Start', 'End']);
    reverseDates();
    expect(list()).toContain(REVERSED('Start', 'End'));
  });

  it('says that nothing matches', async () => {
    await show(undefined, names);

    set('Find', 'zzz');

    expect(list()).toContain('Nothing fits.');
  });

  it('says that there are none', async () => {
    audit = { items: [] };
    await show(undefined, names);

    expect(list()).toContain('Nothing yet.');
  });

  it('says that the entries are loading', async () => {
    vi.mocked(api.get).mockImplementation(() => new Promise<never>(() => {}));
    await show(undefined, names);

    expect(list()).toContain('Fetching');
  });

  it('shows the renamed connection states, and reconnects once', async () => {
    await show(undefined, names);
    const status = () => screen.getAllByRole('status')[0]!.textContent;

    expect(status()).toBe('On air');
    act(() => client().onWebSocketClose?.());
    expect(status()).toBe('Retrying');
    for (let i = 1; i < 9; i++) act(() => client().onWebSocketClose?.());
    expect(status()).toBe('Retrying');
    act(() => client().onWebSocketClose?.());
    expect(status()).toBe('Gone');
    expect(screen.getByRole('alert').querySelector('span')!.textContent).toBe(
      'WebSocket disconnected — still retrying every 30s.',
    );
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    await flush();

    expect(clients).toHaveLength(2);
  });

  it('resumes following with the renamed jump button', async () => {
    await show(undefined, names);
    await act(() => vi.advanceTimersByTimeAsync(300));
    const box = screen.getByLabelText('Entries');
    Object.defineProperty(box, 'scrollHeight', { configurable: true, value: 1000 });
    Object.defineProperty(box, 'clientHeight', { configurable: true, value: 200 });
    box.scrollTop = 100;
    fireEvent.scroll(box);

    fireEvent.click(screen.getByRole('button', { name: 'Newest' }));

    expect(screen.queryByRole('button', { name: 'Newest' })).toBeNull();
    expect(box.scrollTop).toBe(1000);
  });

  it('loads the history exactly once', async () => {
    await show(undefined, names);

    expect(vi.mocked(api.get)).toHaveBeenCalledTimes(1);
  });
});
