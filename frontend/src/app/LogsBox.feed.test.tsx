// What the log viewer loads, shows and subscribes to, for the audit log and for application logs.
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { LogsBox } from '@/app/LogsBox';
import type { AuditLogRow } from '@/app/auditFormat';
import { ApiError, api } from '@/api/client';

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
let appLines: { line_number: number; content: string; captured_at: string }[];

const client = () => clients[clients.length - 1]!;
const flush = () => act(() => vi.advanceTimersByTimeAsync(0));
const connect = () => act(() => client().onConnect?.());
const live = (body: unknown) => act(() => client().deliver?.(typeof body === 'string' ? body : JSON.stringify(body)));
const text = () => document.body.textContent!;
const entries = () => screen.getByLabelText('Audit log entries').textContent!;
const logOutput = () => screen.getByLabelText('Application log output').textContent!;

async function show(role: string) {
  render(<LogsBox role={role} />);
  await flush();
}

beforeEach(() => {
  vi.useFakeTimers();
  vi.setSystemTime(NOW);
  clients.length = 0;
  audit = { items: [entry(3, { actorUsername: 'carol' }), entry(2, { actorUsername: 'bob' }), entry(1)], total: 3 };
  appLines = [{ line_number: 1, content: 'first line', captured_at: '2026-03-01T11:00:00Z' }];
  vi.mocked(api.get).mockImplementation((path: string) => {
    if (path === '/applications')
      return Promise.resolve([
        { id: 1, name: 'Orders' },
        { id: 2, name: 'Billing' },
      ] as never);
    if (path.startsWith('/audit-logs')) return Promise.resolve(audit as never);
    return Promise.resolve(appLines as never);
  });
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.resetAllMocks();
});

describe('Log viewer: audit log', () => {
  it('is for Admins and Sys.Admins, who start on it', async () => {
    await show('ADMIN');

    expect(screen.getByLabelText<HTMLSelectElement>('Log source').value).toBe('audit');
    expect(vi.mocked(api.get)).toHaveBeenCalledWith('/audit-logs?page=0&size=500');
    expect([...screen.getByLabelText('Log source').querySelectorAll('option')].map((o) => o.textContent)).toEqual([
      'Audit log',
      'Orders — Application log',
      'Billing — Application log',
    ]);
  });

  it('is not offered to a User', async () => {
    await show('USER');

    expect(screen.queryByRole('option', { name: 'Audit log' })).toBeNull();
    expect(vi.mocked(api.get).mock.calls.some(([p]) => String(p).startsWith('/audit-logs'))).toBe(false);
  });

  it('shows the oldest first, so that the newest is at the bottom', async () => {
    await show('SYS_ADMIN');

    const order = ['alice', 'bob', 'carol'].map((name) => entries().indexOf(name));
    expect(order).toEqual([...order].sort((a, b) => a - b));
    expect(text()).toContain('3 entries');
  });

  it('says when there are more entries than it shows', async () => {
    audit.total = 1200;
    await show('SYS_ADMIN');

    expect(text()).toContain('Showing the latest 3 of 1200 entries.');
  });

  it('says when there are none', async () => {
    audit = { items: [] };
    await show('SYS_ADMIN');

    expect(text()).toContain('No audit entries yet.');
  });

  it('follows the audit topic and adds a new entry once', async () => {
    await show('SYS_ADMIN');
    connect();
    expect(client().topic).toBe('/topic/audit-log');

    live(entry(4, { actorUsername: 'dave' }));
    live(entry(4, { actorUsername: 'dave' }));

    expect(entries().match(/dave/g)).toHaveLength(1);
    expect(text()).toContain('4 entries');
  });

  it('ignores a broken message', async () => {
    await show('SYS_ADMIN');
    connect();

    live('not json');

    expect(text()).toContain('3 entries');
  });

  it('shows why the history could not be loaded', async () => {
    vi.mocked(api.get).mockImplementation((path: string) =>
      path === '/applications'
        ? Promise.resolve([] as never)
        : Promise.reject(new (ApiError as unknown as new (m: string) => Error)('Not allowed')),
    );

    await show('SYS_ADMIN');

    expect(screen.getByRole('alert').textContent).toBe('Not allowed');
  });
});

describe('Log viewer: audit filters', () => {
  const type = (label: string, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } });

  it('searches, filters by user, and clears', async () => {
    await show('SYS_ADMIN');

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
    await show('SYS_ADMIN');

    const options = (label: string) =>
      [...screen.getByLabelText(label).querySelectorAll('option')].map((o) => o.textContent);
    expect(options('Filter by user')).toEqual(['All users', 'alice', 'bob', 'carol']);
    expect(options('Filter by action')).toEqual(['All actions', 'Started application']);
    expect(options('Filter by application')).toEqual(['All applications', 'Orders']);
  });

  it('says so when nothing matches, and when the dates are the wrong way round', async () => {
    await show('SYS_ADMIN');

    type('Search audit log', 'zzz');
    expect(text()).toContain('No entries match these filters.');
    type('Search audit log', '');
    fireEvent.change(document.querySelector('input[type="date"]')!, { target: { value: '2026-03-02' } });
    fireEvent.change(document.querySelectorAll('input[type="date"]')[1]!, { target: { value: '2026-03-01' } });

    expect(text()).toContain('The From date is after the To date.');
  });

  it('forgets the filters when another source is chosen', async () => {
    await show('SYS_ADMIN');
    type('Search audit log', 'bob');

    fireEvent.change(screen.getByLabelText('Log source'), { target: { value: 'app-1' } });
    await flush();
    fireEvent.change(screen.getByLabelText('Log source'), { target: { value: 'audit' } });
    await flush();

    expect((screen.getByLabelText('Search audit log') as HTMLInputElement).value).toBe('');
  });
});

describe('Log viewer: application logs', () => {
  it('shows the stored lines, and adds new ones from the topic', async () => {
    await show('USER');
    fireEvent.change(screen.getByLabelText('Log source'), { target: { value: 'app-1' } });
    await flush();
    connect();

    expect(client().topic).toBe('/topic/application-logs/1');
    expect(logOutput()).toContain('first line');
    live({ content: 'second line' });
    live('plain text');

    expect(logOutput().trim().split('\n')).toEqual(['first line', 'second line', 'plain text']);
  });

  it('starts on the first application for a User', async () => {
    await show('USER');

    expect(vi.mocked(api.get)).toHaveBeenCalledWith('/applications/1/logs');
    expect(screen.getByLabelText<HTMLSelectElement>('Log source').value).toBe('app-1');
  });

  it('says when there are no lines yet', async () => {
    appLines = [];
    await show('USER');

    expect(logOutput()).toContain('No log lines yet.');
  });

  it('closes the old connection when another log is chosen', async () => {
    await show('USER');
    const first = client();

    fireEvent.change(screen.getByLabelText('Log source'), { target: { value: 'app-2' } });
    await flush();

    expect(first.deactivated).toBe(true);
    expect(clients).toHaveLength(2);
    expect(vi.mocked(api.get)).toHaveBeenCalledWith('/applications/2/logs');
  });

  it('copies the lines', async () => {
    const writeText = vi.fn(() => Promise.resolve());
    Object.assign(navigator, { clipboard: { writeText } });
    await show('USER');

    fireEvent.click(screen.getByRole('button', { name: 'Copy log' }));
    await flush();

    expect(writeText).toHaveBeenCalledWith('first line');
    expect(push).toHaveBeenCalledWith('success', 'Copied 1 log line.');
  });

  it('says when copying is not possible', async () => {
    Object.assign(navigator, { clipboard: { writeText: () => Promise.reject(new Error('blocked')) } });
    await show('USER');

    fireEvent.click(screen.getByRole('button', { name: 'Copy log' }));
    await flush();

    expect(push).toHaveBeenCalledWith('error', "Couldn't copy to the clipboard. Select the text and copy it instead.");
  });

  it('gives up showing "Reconnecting…" at the tenth failed attempt, not before', async () => {
    await show('USER');
    const status = () => screen.getAllByRole('status')[0]!.textContent;

    for (let i = 0; i < 9; i++) act(() => client().onWebSocketClose?.());
    expect(status()).toBe('Reconnecting…');
    act(() => client().onWebSocketClose?.());

    expect(status()).toBe('Disconnected');
  });

  it('reconnects on request once it has given up', async () => {
    await show('USER');
    for (let i = 0; i < 10; i++) act(() => client().onWebSocketClose?.());
    expect(screen.getByRole('alert').textContent).toContain('WebSocket disconnected');

    fireEvent.click(screen.getByRole('button', { name: 'Reconnect now' }));
    await flush();

    expect(clients).toHaveLength(2);
    expect(client().deactivated).toBe(false);
    expect(clients[0]!.deactivated).toBe(true);
  });
});

describe('Log viewer: lines that arrive while the history loads', () => {
  /** Holds back the answer for the stored lines until `release` is called. */
  function holdHistory(path: string) {
    let release: (rows: unknown) => void = () => {};
    const normal = vi.mocked(api.get).getMockImplementation()!;
    vi.mocked(api.get).mockImplementation((requested: string) =>
      requested === path ? new Promise((resolve) => (release = resolve)) : normal(requested),
    );
    return (rows: unknown) => act(async () => release(rows));
  }

  it('keeps a live line that came before the stored lines, and does not repeat one that is in both', async () => {
    const release = holdHistory('/applications/1/logs');
    await show('USER');
    connect();
    live({ lineNumber: 2, content: 'second line' });
    live({ lineNumber: 3, content: 'third line' });

    await release([
      { line_number: 1, content: 'first line', captured_at: '2026-03-01T11:00:00Z' },
      { line_number: 2, content: 'second line', captured_at: '2026-03-01T11:00:01Z' },
    ]);

    expect(logOutput().trim().split('\n')).toEqual(['first line', 'second line', 'third line']);
  });

  it('keeps a live audit entry that came before the stored entries, once', async () => {
    const release = holdHistory('/audit-logs?page=0&size=500');
    await show('SYS_ADMIN');
    connect();
    live(entry(4, { actorUsername: 'dave' }));
    live(entry(3, { actorUsername: 'carol' }));

    await release({ items: [entry(3, { actorUsername: 'carol' }), entry(2, { actorUsername: 'bob' })], total: 2 });

    expect(entries().match(/dave/g)).toHaveLength(1);
    expect(entries().match(/carol/g)).toHaveLength(1);
    expect(entries()).toContain('bob');
  });
});

describe('Log viewer: Reconnect now', () => {
  it('loads the stored lines again, so that lines missed while it was down appear', async () => {
    await show('USER');
    for (let i = 0; i < 10; i++) act(() => client().onWebSocketClose?.());
    appLines = [
      { line_number: 1, content: 'first line', captured_at: '2026-03-01T11:00:00Z' },
      { line_number: 2, content: 'missed line', captured_at: '2026-03-01T11:00:05Z' },
    ];

    fireEvent.click(screen.getByRole('button', { name: 'Reconnect now' }));
    await flush();

    expect(logOutput().trim().split('\n')).toEqual(['first line', 'missed line']);
  });
});

describe('Log viewer: following the newest line', () => {
  const box = () => screen.getByLabelText('Application log output');
  const scrollTo = (top: number) => {
    Object.defineProperty(box(), 'scrollHeight', { configurable: true, value: 1000 });
    Object.defineProperty(box(), 'clientHeight', { configurable: true, value: 200 });
    box().scrollTop = top;
    fireEvent.scroll(box());
  };

  it('stops following when the reader scrolls up, and resumes with the button', async () => {
    await show('USER');
    await act(() => vi.advanceTimersByTimeAsync(300));

    scrollTo(100);
    expect(screen.getByRole('button', { name: 'Jump to latest' })).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Jump to latest' }));

    expect(screen.queryByRole('button', { name: 'Jump to latest' })).toBeNull();
  });

  it('follows again once another log is chosen', async () => {
    await show('USER');
    await act(() => vi.advanceTimersByTimeAsync(300));
    scrollTo(100);
    expect(screen.getByRole('button', { name: 'Jump to latest' })).toBeTruthy();

    fireEvent.change(screen.getByLabelText('Log source'), { target: { value: 'app-2' } });
    await flush();

    expect(screen.queryByRole('button', { name: 'Jump to latest' })).toBeNull();
  });

  it('keeps following while the reader is at the bottom', async () => {
    await show('USER');
    await act(() => vi.advanceTimersByTimeAsync(300));

    scrollTo(800);

    expect(screen.queryByRole('button', { name: 'Jump to latest' })).toBeNull();
  });

  it('ignores a scroll that the page caused itself a moment ago', async () => {
    await show('USER');

    scrollTo(100);

    expect(screen.queryByRole('button', { name: 'Jump to latest' })).toBeNull();
  });
});
