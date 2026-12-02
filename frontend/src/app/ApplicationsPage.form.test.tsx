// What the Applications page shows and what it sends to the server.
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ApplicationsPage } from '@/app/ApplicationsPage';
import { ApiError, api } from '@/api/client';

vi.mock('@/api/client', () => {
  class FakeApiError extends Error {}
  return { ApiError: FakeApiError, api: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() } };
});
const push = vi.fn();
vi.mock('@/components/ui/Toast', () => ({ useToast: () => ({ push }) }));
vi.mock('@/health/HealthSettingsModal', () => ({
  HealthSettingsModal: ({ applicationName }: { applicationName: string }) => <p>health of {applicationName}</p>,
}));

const failure = (message: string) => new (ApiError as unknown as new (m: string) => Error)(message);

const apps = [
  { id: 1, name: 'Orders', online: false, startedAt: null, groupName: 'Shop' },
  { id: 2, name: 'Billing', online: true, startedAt: null, groupName: null },
];
const detail = {
  name: 'Orders',
  serverIp: '192.0.2.5',
  sshUsername: 'ops',
  startScript: 'start',
  stopScript: 'stop',
  logScript: 'logs',
  smsStopMessage: 'bye',
  emailStartMessage: null,
};
const emptyMessages = {
  emailStartMessage: '',
  emailStopMessage: '',
  emailExternalOnlineMessage: '',
  emailExternalOfflineMessage: '',
  smsStartMessage: '',
  smsStopMessage: '',
  smsExternalOnlineMessage: '',
  smsExternalOfflineMessage: '',
};

const flush = () =>
  act(async () => {
    await new Promise((r) => setTimeout(r, 0));
  });
const dialog = () => within(screen.getByRole('dialog'));
const press = async (element: HTMLElement) => {
  fireEvent.click(element);
  await flush();
};
const click = (name: string | RegExp, scope: ReturnType<typeof within> | typeof screen = screen) =>
  press(scope.getByRole('button', { name }));
const field = (label: string | RegExp) => dialog().getByLabelText<HTMLInputElement>(label);
const type = (label: string | RegExp, value: string) => fireEvent.change(field(label), { target: { value } });
const submitButton = () => dialog().getByRole<HTMLButtonElement>('button', { name: /^(Create|Creat|Sav)/ });

async function show() {
  render(<ApplicationsPage />);
  await flush();
}
async function openNew() {
  await show();
  await click('+ Add Application');
}
function fill() {
  type('Name', 'Shop front');
  type('Server IP', '192.0.2.9');
  type('SSH Username', 'deploy');
  type('SSH Password', 'secret');
  type('Start Script', 'a');
  type('Stop Script', 'b');
  type('Log Script', 'c');
}
/** Test Connection twice: first to see the server's key, then to sign in with it trusted. */
async function verify() {
  vi.mocked(api.post).mockResolvedValueOnce({ status: 'CONFIRM_HOST_KEY', fingerprint: 'SHA256:abc' } as never);
  await click('Test Connection', dialog());
  vi.mocked(api.post).mockResolvedValueOnce({ status: 'OK', fingerprint: 'SHA256:abc' } as never);
  await click('Trust key and sign in', dialog());
}

beforeEach(() => {
  vi.mocked(api.get).mockImplementation((path: string) =>
    Promise.resolve((path === '/applications' ? apps : detail) as never),
  );
  vi.mocked(api.post).mockResolvedValue(undefined as never);
  vi.mocked(api.put).mockResolvedValue(undefined as never);
  vi.mocked(api.delete).mockResolvedValue(undefined as never);
});

afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});

describe('Applications page: list', () => {
  const buttonFor = (name: string) => screen.getByRole<HTMLButtonElement>('button', { name });

  it('shows each application and its state', async () => {
    await show();

    expect(screen.getByRole('row', { name: /Orders/ }).textContent).toContain('Offline');
    expect(screen.getByRole('row', { name: /Billing/ }).textContent).toContain('Online');
    expect(buttonFor('Group for Orders').title).toBe('Shop');
    expect(buttonFor('Group for Billing').title).toBe('No group');
  });

  it('asks for the list once when opened', async () => {
    await show();

    expect(vi.mocked(api.get).mock.calls).toEqual([['/applications']]);
  });

  it('blocks editing and deleting while online', async () => {
    await show();

    expect(buttonFor('Edit Billing').disabled).toBe(true);
    expect(buttonFor('Delete Billing').disabled).toBe(true);
    expect(buttonFor('Edit Orders').disabled).toBe(false);
  });

  it('says when there are none', async () => {
    vi.mocked(api.get).mockResolvedValue([] as never);
    await show();

    expect(screen.getByText('No applications yet. Add one above.')).toBeTruthy();
  });

  it('shows why the list could not be loaded', async () => {
    vi.mocked(api.get).mockRejectedValue(failure('Server is busy'));
    await show();

    expect(screen.getByText('Server is busy')).toBeTruthy();
  });

  it('opens the health settings', async () => {
    await show();

    await click('Health settings for Orders');

    expect(screen.getByText('health of Orders')).toBeTruthy();
  });

  it('opens the group dialog with the stored group', async () => {
    await show();

    await click('Group for Orders');

    expect(field('Group name').value).toBe('Shop');
  });

  it('asks before deleting, then deletes', async () => {
    await show();
    await click('Delete Orders');
    expect(api.delete).not.toHaveBeenCalled();

    await click('Delete', dialog());

    expect(api.delete).toHaveBeenCalledWith('/applications/1');
  });

  it('shows why deleting failed', async () => {
    vi.mocked(api.delete).mockRejectedValue(failure('Still running'));
    await show();
    await click('Delete Orders');

    await click('Delete', dialog());

    expect(screen.getByText('Still running')).toBeTruthy();
  });
});

describe('Applications page: connection test', () => {
  it('needs an address, a username and a password', async () => {
    await openNew();
    const testButton = () => dialog().getByRole<HTMLButtonElement>('button', { name: 'Test Connection' });
    type('Server IP', '192.0.2.9');
    type('SSH Username', 'deploy');
    expect(testButton().disabled).toBe(true);

    type('SSH Password', 'secret');

    expect(testButton().disabled).toBe(false);
  });

  it('shows the key before the password is trusted to the server', async () => {
    await openNew();
    fill();
    vi.mocked(api.post).mockResolvedValueOnce({ status: 'CONFIRM_HOST_KEY', fingerprint: 'SHA256:abc' } as never);

    await click('Test Connection', dialog());

    expect(api.post).toHaveBeenCalledWith('/applications/test-connection', {
      serverIp: '192.0.2.9',
      sshUsername: 'deploy',
      sshPassword: 'secret',
      sshHostKeyFingerprint: undefined,
    });
    expect(field('SSH Host Key Fingerprint').value).toBe('SHA256:abc');
    expect(dialog().getByText(/The password has not been sent yet/)).toBeTruthy();
    expect(submitButton().disabled).toBe(true);
    expect(dialog().getByText('Run Test Connection first.')).toBeTruthy();
  });

  it('allows saving only once verified, and asks again after a change', async () => {
    await openNew();
    fill();
    await verify();
    expect(vi.mocked(api.post).mock.calls[1]![1]).toMatchObject({ sshHostKeyFingerprint: 'SHA256:abc' });
    expect(dialog().getByText('Verified — fingerprint captured')).toBeTruthy();
    expect(submitButton().disabled).toBe(false);

    type('SSH Password', 'other');

    expect(submitButton().disabled).toBe(true);
  });

  it('forgets the key when the address changes', async () => {
    await openNew();
    fill();
    await verify();

    type('Server IP', '192.0.2.10');

    expect(field('SSH Host Key Fingerprint').value).toBe('');
  });

  it('shows why the test failed', async () => {
    await openNew();
    fill();
    vi.mocked(api.post).mockRejectedValueOnce(failure('SSH host key fingerprint mismatch'));

    await click('Test Connection', dialog());

    expect(dialog().getByText('SSH host key fingerprint mismatch')).toBeTruthy();
    expect(submitButton().disabled).toBe(true);
  });
});

describe('Applications page: creating', () => {
  it('sends the whole form, closes and loads the list again', async () => {
    await openNew();
    fill();
    await verify();
    type(/^SMS — Start message/, 'hi');
    vi.mocked(api.get).mockClear();

    await press(submitButton());

    expect(vi.mocked(api.post).mock.calls[2]).toEqual([
      '/applications',
      {
        name: 'Shop front',
        serverIp: '192.0.2.9',
        sshUsername: 'deploy',
        sshPassword: 'secret',
        sshHostKeyFingerprint: 'SHA256:abc',
        startScript: 'a',
        stopScript: 'b',
        logScript: 'c',
        ...emptyMessages,
        smsStartMessage: 'hi',
      },
    ]);
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(api.get).toHaveBeenCalledWith('/applications');
    expect(push).not.toHaveBeenCalled();
  });

  it('counts the characters of a text message', async () => {
    await openNew();

    type(/^SMS — Stop message/, 'hello');

    expect(dialog().getByText('SMS — Stop message (5/160)')).toBeTruthy();
  });

  it('warns when the scripts could not be checked', async () => {
    await openNew();
    fill();
    await verify();
    vi.mocked(api.post).mockResolvedValueOnce({ warning: 'saved without checking' } as never);

    await press(submitButton());

    expect(push).toHaveBeenCalledWith('error', 'saved without checking');
  });

  it('needs a name', async () => {
    await openNew();
    fill();
    await verify();
    type('Name', ' ');

    await press(submitButton());

    expect(dialog().getByText('Name is required.')).toBeTruthy();
    expect(api.post).toHaveBeenCalledTimes(2);
  });

  it('stays open with the server error', async () => {
    await openNew();
    fill();
    await verify();
    vi.mocked(api.post).mockRejectedValueOnce(failure('Script failed ShellCheck validation'));

    await press(submitButton());

    expect(dialog().getByText('Script failed ShellCheck validation')).toBeTruthy();
    expect(field('Name').value).toBe('Shop front');
  });

  it('does not let a second one be sent after closing while the first is on its way', async () => {
    await openNew();
    fill();
    await verify();
    let answer: () => void = () => {};
    vi.mocked(api.post).mockImplementationOnce(() => new Promise((r) => (answer = () => r(undefined as never))));
    await press(submitButton());
    await click('Close', dialog());

    await click('+ Add Application');

    expect(submitButton().disabled).toBe(true);
    expect(submitButton().textContent).toContain('Creating…');
    answer();
    await flush();
  });
});

describe('Applications page: editing', () => {
  async function openEdit() {
    await show();
    await click('Edit Orders');
  }

  it('loads the stored values, with the password and key left blank', async () => {
    await openEdit();

    expect(api.get).toHaveBeenCalledWith('/applications/1');
    expect(dialog().getByText('Edit Application')).toBeTruthy();
    expect(field('Name').value).toBe('Orders');
    expect(field('SSH Password').value).toBe('');
    expect(field('SSH Host Key Fingerprint').value).toBe('');
    expect(field(/^SMS — Stop message/).value).toBe('bye');
    expect(field(/^Email — Start message/).value).toBe('');
  });

  it('sends the changes after a connection test', async () => {
    await openEdit();
    type('SSH Password', 'again');
    await verify();

    await press(submitButton());

    expect(api.put).toHaveBeenCalledWith('/applications/1', {
      name: 'Orders',
      serverIp: '192.0.2.5',
      sshUsername: 'ops',
      sshPassword: 'again',
      sshHostKeyFingerprint: 'SHA256:abc',
      startScript: 'start',
      stopScript: 'stop',
      logScript: 'logs',
      ...emptyMessages,
      smsStopMessage: 'bye',
    });
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('can be cancelled, and then adding starts empty', async () => {
    await openEdit();

    await click('Cancel', dialog());
    await click('+ Add Application');

    expect(dialog().getByText('New Application')).toBeTruthy();
    expect(field('Name').value).toBe('');
    expect(dialog().queryByRole('button', { name: 'Cancel' })).toBeNull();
  });

  it('says when the stored values cannot be loaded', async () => {
    await show();
    vi.mocked(api.get).mockRejectedValueOnce(failure('Gone'));

    await click('Edit Orders');

    expect(screen.getByText('Gone')).toBeTruthy();
    expect(screen.queryByRole('dialog')).toBeNull();
  });
});

// Bug #21: pressing Edit on one application and then on another must never leave the first one's data in
// the form that will be saved. Only the answer to the last press counts.
describe('Applications page: pressing Edit twice quickly', () => {
  const two = [
    { id: 1, name: 'Orders', online: false, startedAt: null, groupName: null },
    { id: 3, name: 'Shipping', online: false, startedAt: null, groupName: null },
  ];
  const answers: Record<number, { ok: (v: object) => void; fail: (e: Error) => void }> = {};

  async function showTwo() {
    vi.mocked(api.get).mockImplementation((path: string) => {
      if (path === '/applications') return Promise.resolve(two as never);
      const id = Number(path.split('/').pop());
      return new Promise((ok, fail) => (answers[id] = { ok: ok as (v: object) => void, fail }));
    });
    await show();
  }
  const stored = (name: string) => ({ ...detail, name, serverIp: '192.0.2.77' });
  const pressEdit = async (name: string) => {
    fireEvent.click(screen.getByRole('button', { name: `Edit ${name}` }));
    await flush();
  };
  const answer = async (id: number, body: object) => {
    answers[id]!.ok(body);
    await flush();
  };

  it('shows the application pressed last, even if the earlier answer arrives later', async () => {
    await showTwo();
    await pressEdit('Orders');
    await pressEdit('Shipping');

    await answer(3, stored('Shipping'));
    await answer(1, stored('Orders'));

    expect(field('Name').value).toBe('Shipping');
  });

  it('keeps the form of the application pressed last when the earlier one fails', async () => {
    await showTwo();
    await pressEdit('Orders');
    await pressEdit('Shipping');
    await answer(3, stored('Shipping'));

    answers[1]!.fail(new Error('Gone'));
    await flush();

    expect(field('Name').value).toBe('Shipping');
    expect(screen.queryByText('Failed to load Orders for editing.')).toBeNull();
  });

  it('saves to the application pressed last', async () => {
    await showTwo();
    await pressEdit('Orders');
    await pressEdit('Shipping');
    // The answer for the newest press comes first, the older one arrives late.
    await answer(3, stored('Shipping'));
    await answer(1, stored('Orders'));
    type('SSH Password', 'again');
    await verify();

    await press(submitButton());

    expect(vi.mocked(api.put).mock.calls[0]![0]).toBe('/applications/3');
    expect(vi.mocked(api.put).mock.calls[0]![1]).toMatchObject({ name: 'Shipping' });
  });

  it('does not open an edit that was left behind for a new application', async () => {
    await showTwo();
    await pressEdit('Orders');

    await click('+ Add Application');
    await answer(1, stored('Orders'));

    expect(dialog().getByText('New Application')).toBeTruthy();
    expect(field('Name').value).toBe('');
  });

  it('does not open an edit once the list is shown again', async () => {
    await showTwo();
    await pressEdit('Orders');
    await click('+ Add Application');
    await click('Close', dialog());

    await answer(1, stored('Orders'));

    expect(screen.queryByRole('dialog')).toBeNull();
    expect(screen.getByRole('button', { name: 'Edit Orders' })).toBeTruthy();
    // The late answer must not wait to fill the next New form.
    await click('+ Add Application');
    expect(field('Name').value).toBe('');
  });
});
