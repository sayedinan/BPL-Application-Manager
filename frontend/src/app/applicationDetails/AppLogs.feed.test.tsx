// What one application's log loads, shows and subscribes to, with the real feed hook.
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { AppLogs } from '@/app/applicationDetails/AppLogs';
import { api } from '@/api/client';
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

type Row = { line_number: number; content: string; captured_at: string };
let appLines: Row[];

const client = () => clients[clients.length - 1]!;
const flush = () => act(() => vi.advanceTimersByTimeAsync(0));
const connect = () => act(() => client().onConnect?.());
const live = (body: unknown) => act(() => client().deliver?.(typeof body === 'string' ? body : JSON.stringify(body)));
const logOutput = () => screen.getByLabelText('Application log output').textContent!;
const lineList = () => logOutput().trim().split('\n');

async function show(applicationId = 1, overrides: Record<string, string> = {}) {
  const view = render(<AppLogs applicationId={applicationId} />, {
    wrapper: ({ children }) => <UiTextContext.Provider value={overrides}>{children}</UiTextContext.Provider>,
  });
  await flush();
  return view;
}

beforeEach(() => {
  vi.useFakeTimers();
  vi.setSystemTime(NOW);
  clients.length = 0;
  appLines = [{ line_number: 1, content: 'first line', captured_at: '2026-03-01T11:00:00Z' }];
  vi.mocked(api.get).mockImplementation(() => Promise.resolve(appLines as never));
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.resetAllMocks();
});

describe('Application log', () => {
  it('shows the stored lines, and adds new ones from the topic', async () => {
    await show();
    connect();

    expect(vi.mocked(api.get)).toHaveBeenCalledWith('/applications/1/logs');
    expect(client().topic).toBe('/topic/application-logs/1');
    expect(logOutput()).toContain('first line');
    live({ content: 'second line' });
    live('plain text');

    expect(lineList()).toEqual(['first line', 'second line', 'plain text']);
  });

  it('says when there are no lines yet', async () => {
    appLines = [];
    await show();

    expect(logOutput()).toContain('No log lines yet.');
  });

  it('closes the old connection when the application changes, and drops its lines', async () => {
    const { rerender } = await show(1);
    const first = client();
    expect(logOutput()).toContain('first line');
    appLines = [{ line_number: 1, content: 'other app line', captured_at: '2026-03-01T11:00:00Z' }];

    rerender(<AppLogs applicationId={2} />);
    await flush();

    expect(first.deactivated).toBe(true);
    expect(clients).toHaveLength(2);
    expect(vi.mocked(api.get)).toHaveBeenCalledWith('/applications/2/logs');
    expect(logOutput()).toContain('other app line');
    expect(logOutput()).not.toContain('first line');
  });

  it('copies the lines', async () => {
    const writeText = vi.fn(() => Promise.resolve());
    Object.assign(navigator, { clipboard: { writeText } });
    await show();

    fireEvent.click(screen.getByRole('button', { name: 'Copy log' }));
    await flush();

    expect(writeText).toHaveBeenCalledWith('first line');
    expect(push).toHaveBeenCalledWith('success', 'Copied 1 log line.');
  });

  it('says when copying is not possible', async () => {
    Object.assign(navigator, { clipboard: { writeText: () => Promise.reject(new Error('blocked')) } });
    await show();

    fireEvent.click(screen.getByRole('button', { name: 'Copy log' }));
    await flush();

    expect(push).toHaveBeenCalledWith('error', "Couldn't copy to the clipboard. Select the text and copy it instead.");
  });

  it('gives up showing "Reconnecting…" at the tenth failed attempt, not before', async () => {
    await show();
    const status = () => screen.getAllByRole('status')[0]!.textContent;

    for (let i = 0; i < 9; i++) act(() => client().onWebSocketClose?.());
    expect(status()).toBe('Reconnecting…');
    act(() => client().onWebSocketClose?.());

    expect(status()).toBe('Disconnected');
  });

  it('reconnects on request once it has given up', async () => {
    await show();
    for (let i = 0; i < 10; i++) act(() => client().onWebSocketClose?.());
    expect(screen.getByRole('alert').textContent).toContain('WebSocket disconnected');

    fireEvent.click(screen.getByRole('button', { name: 'Reconnect now' }));
    await flush();

    expect(clients).toHaveLength(2);
    expect(client().deactivated).toBe(false);
    expect(clients[0]!.deactivated).toBe(true);
  });

  it('loads the stored lines again on reconnect, so that lines missed while it was down appear', async () => {
    await show();
    for (let i = 0; i < 10; i++) act(() => client().onWebSocketClose?.());
    appLines = [
      { line_number: 1, content: 'first line', captured_at: '2026-03-01T11:00:00Z' },
      { line_number: 2, content: 'missed line', captured_at: '2026-03-01T11:00:05Z' },
    ];

    fireEvent.click(screen.getByRole('button', { name: 'Reconnect now' }));
    await flush();

    expect(lineList()).toEqual(['first line', 'missed line']);
  });

  it('keeps only the latest 500 lines', async () => {
    appLines = Array.from({ length: 600 }, (_, i) => ({
      line_number: i + 1,
      content: `line ${i + 1}`,
      captured_at: '2026-03-01T11:00:00Z',
    }));
    await show();

    const lines = lineList();
    expect(lines).toHaveLength(500);
    expect(lines[0]).toBe('line 101');
    expect(lines[499]).toBe('line 600');
  });
});

describe('Application log: lines that arrive while the history loads', () => {
  it('keeps a live line that came before the stored lines, and does not repeat one that is in both', async () => {
    let release: (rows: unknown) => void = () => {};
    vi.mocked(api.get).mockImplementation(() => new Promise((resolve) => (release = resolve)));
    await show();
    connect();
    live({ lineNumber: 2, content: 'second line' });
    live({ lineNumber: 3, content: 'third line' });

    await act(async () =>
      release([
        { line_number: 1, content: 'first line', captured_at: '2026-03-01T11:00:00Z' },
        { line_number: 2, content: 'second line', captured_at: '2026-03-01T11:00:01Z' },
      ]),
    );

    expect(lineList()).toEqual(['first line', 'second line', 'third line']);
  });
});

describe('Application log: following the newest line', () => {
  const box = () => screen.getByLabelText('Application log output');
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
});

describe('Application log: default text', () => {
  it('counts more than one copied line', async () => {
    Object.assign(navigator, { clipboard: { writeText: () => Promise.resolve() } });
    appLines = [
      { line_number: 1, content: 'first line', captured_at: '2026-03-01T11:00:00Z' },
      { line_number: 2, content: 'second line', captured_at: '2026-03-01T11:00:05Z' },
    ];
    await show();

    fireEvent.click(screen.getByRole('button', { name: 'Copy log' }));
    await flush();

    expect(push).toHaveBeenCalledWith('success', 'Copied 2 log lines.');
  });

  it('says that the log is loading', async () => {
    vi.mocked(api.get).mockImplementation(() => new Promise<never>(() => {}));

    await show();

    expect(logOutput()).toBe('Loading log…');
  });
});

describe('Application log: renamed text', () => {
  const names = {
    'application.logs.button.copy': 'Take a copy',
    'application.logs.output.label': 'Output',
    'application.logs.loading': 'Fetching',
    'application.logs.none': 'Nothing logged.',
    'application.logs.toast.copied.one': 'One line taken.',
    'application.logs.toast.copied.many': '{count} lines taken.',
  };
  const button = () => screen.getByRole<HTMLButtonElement>('button', { name: 'Take a copy' });

  it.each([
    [1, 'first line', 'One line taken.'],
    [2, 'first line\nsecond line', '2 lines taken.'],
  ])('copies only the log lines (%i)', async (count, copied, toast) => {
    const writeText = vi.fn(() => Promise.resolve());
    Object.assign(navigator, { clipboard: { writeText } });
    appLines = ['first line', 'second line']
      .slice(0, count)
      .map((content, i) => ({ line_number: i + 1, content, captured_at: '2026-03-01T11:00:00Z' }));
    await show(1, names);

    fireEvent.click(button());
    await flush();

    expect(writeText).toHaveBeenCalledWith(copied);
    expect(push).toHaveBeenCalledWith('success', toast);
  });

  it('cannot copy the text shown while there are no lines', async () => {
    appLines = [];
    await show(1, names);

    expect(screen.getByLabelText('Output').textContent).toBe('Nothing logged.');
    expect(button().disabled).toBe(true);
  });

  it('cannot copy the text shown while loading', async () => {
    vi.mocked(api.get).mockImplementation(() => new Promise<never>(() => {}));
    await show(1, names);

    expect(screen.getByLabelText('Output').textContent).toBe('Fetching');
    expect(button().disabled).toBe(true);
  });

  it('leaves the failure message as it is', async () => {
    Object.assign(navigator, { clipboard: { writeText: () => Promise.reject(new Error('blocked')) } });
    await show(1, names);

    fireEvent.click(button());
    await flush();

    expect(push).toHaveBeenCalledWith('error', "Couldn't copy to the clipboard. Select the text and copy it instead.");
  });

  it('makes no extra requests', async () => {
    await show(1, names);

    expect(vi.mocked(api.get)).toHaveBeenCalledTimes(1);
  });
});

describe('Application log: default connection text', () => {
  it('says that it is live, and has this whole banner sentence', async () => {
    await show();
    const status = () => screen.getAllByRole('status')[0]!.textContent;
    expect(status()).toBe('Live');

    for (let i = 0; i < 10; i++) act(() => client().onWebSocketClose?.());

    expect(screen.getByRole('alert').querySelector('span')!.textContent).toBe(
      'WebSocket disconnected — still retrying every 30s.',
    );
  });
});

describe('Application log: renamed connection text', () => {
  const names = {
    'logFeed.disconnected': 'Gone',
    'logFeed.reconnecting': 'Retrying',
    'logFeed.live': 'On air',
    'logFeed.button.reconnect': 'Try again',
    'logFeed.button.latest': 'Newest',
  };

  it('shows the renamed states at the same attempts, and reconnects once', async () => {
    await show(1, names);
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
    await show(1, names);
    await act(() => vi.advanceTimersByTimeAsync(300));
    const box = screen.getByLabelText('Application log output');
    Object.defineProperty(box, 'scrollHeight', { configurable: true, value: 1000 });
    Object.defineProperty(box, 'clientHeight', { configurable: true, value: 200 });
    box.scrollTop = 100;
    fireEvent.scroll(box);

    fireEvent.click(screen.getByRole('button', { name: 'Newest' }));

    expect(screen.queryByRole('button', { name: 'Newest' })).toBeNull();
    expect(box.scrollTop).toBe(1000);
  });
});
