// What the maintenance dialog shows and what it sends to the server.
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { MaintenanceModal } from './MaintenanceModal';
import { ApiError, api } from '@/api/client';

vi.mock('@/api/client', () => {
  class FakeApiError extends Error {}
  return { ApiError: FakeApiError, api: { get: vi.fn(), put: vi.fn(), delete: vi.fn() } };
});

const NOW = new Date(2026, 2, 1, 12, 0, 0); // local time, because the inputs are in local time
const onClose = vi.fn();
const MAINTENANCE = '/applications/7/maintenance';

type Current = { startsAt: string | null; endsAt: string; active: boolean; note: string | null } | null;

const dialog = () => within(screen.getByRole('dialog'));
const field = (label: string | RegExp) => dialog().getByLabelText<HTMLInputElement>(label);
const type = (label: string | RegExp, value: string) => fireEvent.change(field(label), { target: { value } });
const flush = () => act(() => vi.advanceTimersByTimeAsync(0));
const press = async (name: string | RegExp) => {
  fireEvent.click(dialog().getByRole('button', { name }));
  await flush();
};

async function show(current: Current = null) {
  render(<MaintenanceModal applicationId={7} applicationName="Orders" current={current} onClose={onClose} />);
  await flush();
}

beforeEach(() => {
  vi.useFakeTimers();
  vi.setSystemTime(NOW);
  vi.mocked(api.get).mockResolvedValue([] as never);
  vi.mocked(api.put).mockResolvedValue(undefined as never);
  vi.mocked(api.delete).mockResolvedValue(undefined as never);
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.resetAllMocks();
});

describe('Maintenance dialog: a new window', () => {
  it('starts now and ends in an hour', async () => {
    await show();

    expect(field('From').value).toBe('2026-03-01T12:00');
    expect(field('To').value).toBe('2026-03-01T13:00');
    expect(dialog().queryByRole('button', { name: /Cancel scheduled|End maintenance/ })).toBeNull();
  });

  it('sends the times as UTC and a trimmed note', async () => {
    await show();
    type('From', '2026-03-02T09:00');
    type('To', '2026-03-02T10:30');
    type('Note (optional)', '  patching  ');

    await press('Save maintenance');

    expect(api.put).toHaveBeenCalledWith(MAINTENANCE, {
      startsAt: new Date(2026, 2, 2, 9, 0).toISOString(),
      endsAt: new Date(2026, 2, 2, 10, 30).toISOString(),
      note: 'patching',
    });
    expect(onClose).toHaveBeenCalled();
  });

  it('sends a note picked from the server list', async () => {
    vi.mocked(api.get).mockResolvedValue(['Monthly update', 'Security patch'] as never);
    await show();

    await press('Show suggestions');
    fireEvent.click(dialog().getByRole('option', { name: 'Security patch' }));
    await press('Save maintenance');

    expect(api.get).toHaveBeenCalledWith('/maintenance-notes');
    expect(vi.mocked(api.put).mock.calls[0]![1]).toMatchObject({ note: 'Security patch' });
  });

  it('leaves a blank note out', async () => {
    await show();

    await press('Save maintenance');

    expect(vi.mocked(api.put).mock.calls[0]![1]).toMatchObject({ note: undefined });
  });

  it('refuses an end that is not after the start', async () => {
    await show();
    type('To', '2026-03-01T12:00');

    await press('Save maintenance');

    expect(dialog().getByText('The end must be after the start.')).toBeTruthy();
    expect(api.put).not.toHaveBeenCalled();
  });

  it('refuses a missing time', async () => {
    await show();
    type('From', '');

    await press('Save maintenance');

    expect(dialog().getByText('Choose both a start and an end time.')).toBeTruthy();
    expect(api.put).not.toHaveBeenCalled();
  });

  it('shows why saving failed and stays open', async () => {
    vi.mocked(api.put).mockRejectedValue(new (ApiError as unknown as new (m: string) => Error)('Not allowed'));
    await show();

    await press('Save maintenance');

    expect(dialog().getByText('Not allowed')).toBeTruthy();
    expect(onClose).not.toHaveBeenCalled();
  });

  it('closes without saving', async () => {
    await show();

    await press('Cancel');

    expect(onClose).toHaveBeenCalled();
    expect(api.put).not.toHaveBeenCalled();
  });
});

describe('Maintenance dialog: a window that is already set', () => {
  const scheduled: Current = {
    startsAt: new Date(2026, 2, 2, 9, 0).toISOString(),
    endsAt: new Date(2026, 2, 2, 10, 0).toISOString(),
    active: false,
    note: null,
  };
  const running: Current = {
    startsAt: new Date(2026, 2, 1, 11, 0).toISOString(),
    endsAt: new Date(2026, 2, 1, 14, 0).toISOString(),
    active: true,
    note: 'patching',
  };

  it('shows a scheduled window and can change or cancel it', async () => {
    await show(scheduled);

    expect(dialog().getByText(/Maintenance is scheduled from/)).toBeTruthy();
    expect(field('From').value).toBe('2026-03-02T09:00');
    expect(field('To').value).toBe('2026-03-02T10:00');
    await press('Update');
    expect(vi.mocked(api.put).mock.calls[0]![1]).toMatchObject({ startsAt: scheduled!.startsAt });

    await press('Cancel scheduled maintenance');
    expect(api.delete).toHaveBeenCalledWith(MAINTENANCE);
  });

  it('keeps a running window running, and its note, when only the end changes', async () => {
    await show(running);

    expect(dialog().getByText(/Maintenance is on until/)).toBeTruthy();
    expect(dialog().queryByLabelText('From')).toBeNull();
    type('To', '2026-03-01T15:00');
    await press('Update');

    expect(api.put).toHaveBeenCalledWith(MAINTENANCE, {
      startsAt: undefined,
      endsAt: new Date(2026, 2, 1, 15, 0).toISOString(),
      note: 'patching',
    });
  });

  it('shows the saved note, and clearing it removes it', async () => {
    await show(running);
    expect(field('Note (optional)').value).toBe('patching');

    type('Note (optional)', '');
    await press('Update');

    expect(vi.mocked(api.put).mock.calls[0]![1]).toMatchObject({ note: undefined });
  });

  it('refuses an end that is already past, for a running window', async () => {
    await show(running);
    type('To', '2026-03-01T11:59');

    await press('Update');

    expect(dialog().getByText('The end must be after the start.')).toBeTruthy();
  });

  it('can end a running window now', async () => {
    await show(running);

    await press('End maintenance now');

    expect(api.delete).toHaveBeenCalledWith(MAINTENANCE);
    expect(onClose).toHaveBeenCalled();
  });

  it('shows why ending failed', async () => {
    vi.mocked(api.delete).mockRejectedValue(new Error('plain'));
    await show(running);

    await press('End maintenance now');

    expect(dialog().getByText('The change could not be saved.')).toBeTruthy();
  });
});

describe('Maintenance dialog: text from the database', () => {
  /** Answers the two requests the dialog makes when it opens. */
  function answer(overrides: () => Promise<unknown>, notes: string[] = []) {
    const get = (path: string) => (path === '/maintenance-notes' ? Promise.resolve(notes) : overrides());
    vi.mocked(api.get).mockImplementation(get as never);
  }

  it('shows the overrides, and a renamed button does the same thing', async () => {
    answer(() =>
      Promise.resolve({
        'maintenance.title': 'Planned work',
        'maintenance.icon': 'wrench',
        'maintenance.label.to': 'Ends',
        'maintenance.button.save': 'Start it',
      }),
    );
    await show();

    expect(dialog().getByRole('heading', { name: 'Planned work' }).querySelector('svg')).toBeTruthy();
    expect(field('Ends').value).toBe('2026-03-01T13:00');
    expect(field('From')).toBeTruthy();

    await press('Start it');
    expect(api.get).toHaveBeenCalledWith('/ui-overrides');
    expect(api.put).toHaveBeenCalledWith(MAINTENANCE, expect.anything());
  });

  it('shows HTML as plain text', async () => {
    answer(() => Promise.resolve({ 'maintenance.title': '<b>Bold</b>' }));
    await show();

    const heading = dialog().getByRole('heading');
    expect(heading.textContent).toBe('<b>Bold</b>');
    expect(heading.querySelector('b')).toBeNull();
  });

  it('shows the defaults, without an icon, when the overrides cannot be loaded', async () => {
    answer(() => Promise.reject(new Error('down')), ['Monthly update']);
    await show();

    expect(dialog().getByRole('heading', { name: 'Maintenance' }).querySelector('svg')).toBeNull();
    expect(dialog().getByRole('button', { name: 'Save maintenance' })).toBeTruthy();
    expect(dialog().getByRole('button', { name: 'Show suggestions' })).toBeTruthy();
  });
});
