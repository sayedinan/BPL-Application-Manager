// What the Applications page shows and what it sends to the server.
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ApplicationsPage } from '@/app/ApplicationsPage';
import { ApiError, api } from '@/api/client';
import { UiTextContext } from '@/lib/uiTextContext';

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

async function show(overrides = {}) {
  render(
    <UiTextContext.Provider value={overrides}>
      <ApplicationsPage />
    </UiTextContext.Provider>,
  );
  await flush();
}
/** Add Application now asks for the server type first. */
async function addApp(os: 'Linux' | 'Windows' = 'Linux') {
  await click('+ Add Application');
  await click(`${os} server`, dialog());
}
async function openNew(os: 'Linux' | 'Windows' = 'Linux') {
  await show();
  await addApp(os);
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
        scriptType: 'BASH',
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

    await addApp();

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
      sshPort: '22',
      scriptType: 'BASH',
      startScript: 'start',
      stopScript: 'stop',
      logScript: 'logs',
      ...emptyMessages,
      smsStopMessage: 'bye',
    });
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  // Bug #25: the server keeps the stored password when none is sent, so nothing needs testing again
  // while the address, the username and the password are left as they are.
  describe('without retyping the password', () => {
    const save = () => dialog().getByRole<HTMLButtonElement>('button', { name: /^Save/ });

    it('saves changes that do not touch the connection, sending no password', async () => {
      await openEdit();
      type('Start Script', 'start v2');

      expect(save().disabled).toBe(false);
      await press(save());

      expect(api.post).not.toHaveBeenCalled();
      expect(api.put).toHaveBeenCalledWith(
        '/applications/1',
        expect.objectContaining({ startScript: 'start v2', sshPassword: undefined, sshHostKeyFingerprint: undefined }),
      );
    });

    it('asks for a test again once the address is changed', async () => {
      await openEdit();
      type('Server IP', '192.0.2.77');

      expect(save().disabled).toBe(true);
    });

    it('asks for a test again once the username is changed', async () => {
      await openEdit();
      type('SSH Username', 'someone-else');

      expect(save().disabled).toBe(true);
    });

    it('asks for a test again once a password is typed', async () => {
      await openEdit();
      type('SSH Password', 'new-secret');

      expect(save().disabled).toBe(true);
    });

    it('is allowed again when the address is put back and the password cleared', async () => {
      await openEdit();
      type('Server IP', '192.0.2.77');
      type('Server IP', '192.0.2.5');

      expect(save().disabled).toBe(false);
    });
  });

  it('can be cancelled, and then adding starts empty', async () => {
    await openEdit();

    await click('Cancel', dialog());
    await addApp();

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

describe('Applications page: SSH port', () => {
  it('sends the typed SSH port on create and test-connection', async () => {
    await openNew();
    fill();
    type('SSH Port', '10023');
    await verify();

    await press(submitButton());

    expect(vi.mocked(api.post).mock.calls[0]).toEqual([
      '/applications/test-connection',
      expect.objectContaining({ sshPort: '10023' }),
    ]);
    expect(vi.mocked(api.post).mock.calls[2]).toEqual(['/applications', expect.objectContaining({ sshPort: '10023' })]);
  });

  it('leaves the port out when empty', async () => {
    await openNew();
    fill();
    await verify();

    await press(submitButton());

    // What goes over the wire: an undefined value is dropped from the JSON body.
    const sent = (call: unknown[]) => JSON.parse(JSON.stringify(call[1])) as Record<string, unknown>;
    expect(sent(vi.mocked(api.post).mock.calls[0]!)).not.toHaveProperty('sshPort');
    expect(sent(vi.mocked(api.post).mock.calls[2]!)).not.toHaveProperty('sshPort');
  });

  it('shows the stored port when editing', async () => {
    vi.mocked(api.get).mockImplementation((path: string) =>
      Promise.resolve((path === '/applications' ? apps : { ...detail, sshPort: 22 }) as never),
    );
    await show();
    await click('Edit Orders');

    expect(field('SSH Port').value).toBe('22');
    expect(field('SSH Password').required).toBe(false);
    const save = dialog().getByRole<HTMLButtonElement>('button', { name: /^Save/ });
    expect(save.disabled).toBe(false);
    await press(save);

    expect(api.put).toHaveBeenCalledWith('/applications/1', expect.objectContaining({ sshPort: '22' }));
  });

  it('changing the port asks for a new connection test', async () => {
    await show();
    await click('Edit Orders');
    type('SSH Password', 'again');
    await verify();
    type('SSH Password', '');
    expect(field('SSH Host Key Fingerprint').value).toBe('SHA256:abc');
    expect(field('SSH Password').required).toBe(false);

    type('SSH Port', '2222');

    expect(field('SSH Host Key Fingerprint').value).toBe('');
    expect(field('SSH Password').required).toBe(true);
    expect(dialog().getByRole<HTMLButtonElement>('button', { name: /^Save/ }).disabled).toBe(true);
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

    await addApp();
    await answer(1, stored('Orders'));

    expect(dialog().getByText('New Application')).toBeTruthy();
    expect(field('Name').value).toBe('');
  });

  it('does not open an edit once the list is shown again', async () => {
    await showTwo();
    await pressEdit('Orders');
    await addApp();
    await click('Close', dialog());

    await answer(1, stored('Orders'));

    expect(screen.queryByRole('dialog')).toBeNull();
    expect(screen.getByRole('button', { name: 'Edit Orders' })).toBeTruthy();
    // The late answer must not wait to fill the next New form.
    await addApp();
    expect(field('Name').value).toBe('');
  });
});

// Bugs #22 and #23: an answer that arrives after the form has changed or closed must not touch the form
// that is open by then.
describe('Applications page: two list loads at once', () => {
  it('shows the list of the newer load, even when the older answer arrives last', async () => {
    const listCalls: Array<(list: unknown) => void> = [];
    vi.mocked(api.get).mockImplementation((path: string) => {
      if (path !== '/applications') return Promise.resolve(detail as never);
      // The first load (opening the page) is answered at once, the second one (after saving a group)
      // is held back, and the third one (after the deletion) is answered at once with the newest list.
      const call = listCalls.length + 1;
      listCalls.push(() => {});
      if (call === 1) return Promise.resolve(apps as never);
      if (call === 2) return new Promise((resolve) => (listCalls[1] = resolve));
      return Promise.resolve([apps[1]] as never);
    });
    await show();
    await click('Group for Orders');
    type('Group name', 'Retail');
    await click('Save', dialog());
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    await click('Delete Orders');
    await click('Delete', dialog());

    await act(async () => listCalls[1]!(apps));

    expect(screen.queryByRole('button', { name: 'Delete Orders' })).toBeNull();
    expect(screen.getByRole('button', { name: 'Delete Billing' })).toBeTruthy();
  });
});

describe('Applications page: answers that arrive late', () => {
  /** The next request to Watchtower is held back until the test answers it. */
  function holdNextPost() {
    let ok: (v: object) => void = () => {};
    let fail: (e: Error) => void = () => {};
    vi.mocked(api.post).mockImplementationOnce(
      () =>
        new Promise((resolve, reject) => {
          ok = resolve as (v: object) => void;
          fail = reject;
        }),
    );
    return {
      ok: async (value: object = {}) => {
        ok(value);
        await flush();
      },
      fail: async (message: string) => {
        fail(failure(message));
        await flush();
      },
    };
  }
  const holdNextPut = () => {
    let ok: () => void = () => {};
    let fail: (e: Error) => void = () => {};
    vi.mocked(api.put).mockImplementationOnce(
      () =>
        new Promise((resolve, reject) => {
          ok = () => resolve(undefined as never);
          fail = reject;
        }),
    );
    return {
      ok: async () => {
        ok();
        await flush();
      },
      fail: async (message: string) => {
        fail(failure(message));
        await flush();
      },
    };
  };
  const listLoads = () => vi.mocked(api.get).mock.calls.filter(([path]) => path === '/applications').length;
  const needsTest = () => dialog().queryByText('Run Test Connection first.');

  describe('the connection test', () => {
    it('is ignored once the address was changed', async () => {
      await openNew();
      fill();
      const test = holdNextPost();
      await click('Test Connection', dialog());

      type('Server IP', '192.0.2.50');
      await test.ok({ status: 'CONFIRM_HOST_KEY', fingerprint: 'SHA256:old-server' });

      expect(field('SSH Host Key Fingerprint').value).toBe('');
      expect(needsTest()).toBeTruthy();
      expect(dialog().getByRole('button', { name: 'Test Connection' })).toBeTruthy();
    });

    it('is ignored once the password was changed', async () => {
      await openNew();
      fill();
      const test = holdNextPost();
      await click('Test Connection', dialog());

      type('SSH Password', 'another');
      await test.ok({ status: 'OK', fingerprint: 'SHA256:abc' });

      expect(dialog().queryByText('Verified — fingerprint captured')).toBeNull();
      expect(submitButton().disabled).toBe(true);
    });

    it('is ignored once the username was changed', async () => {
      await openNew();
      fill();
      const test = holdNextPost();
      await click('Test Connection', dialog());

      type('SSH Username', 'someone-else');
      await test.ok({ status: 'OK', fingerprint: 'SHA256:abc' });

      expect(dialog().queryByText('Verified — fingerprint captured')).toBeNull();
      expect(needsTest()).toBeTruthy();
    });

    it('counts the second test after a change, not the first', async () => {
      await openNew();
      fill();
      const first = holdNextPost();
      await click('Test Connection', dialog());
      type('SSH Username', 'someone-else');
      const second = holdNextPost();
      await click('Test Connection', dialog());

      await second.ok({ status: 'CONFIRM_HOST_KEY', fingerprint: 'SHA256:second' });
      await first.ok({ status: 'CONFIRM_HOST_KEY', fingerprint: 'SHA256:first' });

      expect(field('SSH Host Key Fingerprint').value).toBe('SHA256:second');
    });

    it('is ignored once the form was closed, and the next form starts untested', async () => {
      await openNew();
      fill();
      const test = holdNextPost();
      await click('Test Connection', dialog());
      await click('Close', dialog());

      await test.ok({ status: 'CONFIRM_HOST_KEY', fingerprint: 'SHA256:old-server' });
      await addApp();

      expect(field('SSH Host Key Fingerprint').value).toBe('');
      expect(needsTest()).toBeTruthy();
    });

    it('does not show the failure of a form that was closed', async () => {
      await openNew();
      fill();
      const test = holdNextPost();
      await click('Test Connection', dialog());
      await click('Close', dialog());

      await test.fail('Connection refused');
      await addApp();

      expect(dialog().queryByText('Connection refused')).toBeNull();
      expect(needsTest()).toBeTruthy();
    });

    it('is ignored once an application was opened for editing', async () => {
      await openNew();
      fill();
      const test = holdNextPost();
      await click('Test Connection', dialog());
      await click('Close', dialog());
      await click('Edit Orders');

      await test.ok({ status: 'CONFIRM_HOST_KEY', fingerprint: 'SHA256:old-server' });

      // The late answer was for the New form: the Edit form shows no result of it. (Saving without a test
      // is allowed there for another reason: the connection is the stored one.)
      expect(field('SSH Host Key Fingerprint').value).toBe('');
      expect(dialog().queryByText(/Verified/)).toBeNull();
    });
  });

  describe('a save', () => {
    async function submitCreate() {
      await openNew();
      fill();
      await verify();
      const save = holdNextPost();
      await press(submitButton());
      return save;
    }

    it('that finishes after the form was closed leaves the next form alone, but reloads the list', async () => {
      const save = await submitCreate();
      await click('Close', dialog());
      await addApp();
      type('Name', 'Second form');
      const before = listLoads();

      await save.ok();

      expect(dialog().getByText('New Application')).toBeTruthy();
      expect(field('Name').value).toBe('Second form');
      expect(listLoads()).toBe(before + 1);
    });

    it('that fails after the form was closed does not show its error in the next form', async () => {
      const save = await submitCreate();
      await click('Close', dialog());
      await addApp();

      await save.fail('Name already taken');

      expect(dialog().queryByText('Name already taken')).toBeNull();
    });

    it('still closes its own form and reloads the list when nothing changed meanwhile', async () => {
      const save = await submitCreate();
      const before = listLoads();

      await save.ok();

      expect(screen.queryByRole('dialog')).toBeNull();
      expect(listLoads()).toBe(before + 1);
    });

    it('of an edit, finishing after Cancel, leaves the form opened next alone', async () => {
      await show();
      await click('Edit Orders');
      type('SSH Password', 'again');
      await verify();
      const save = holdNextPut();
      await press(submitButton());
      await click('Cancel', dialog());
      await click('Edit Orders');
      type('Name', 'Second look');
      const before = listLoads();

      await save.ok();

      expect(dialog().getByText('Edit Application')).toBeTruthy();
      expect(field('Name').value).toBe('Second look');
      expect(listLoads()).toBe(before + 1);
    });

    it('of an edit, failing after Cancel, does not show its error in the form opened next', async () => {
      await show();
      await click('Edit Orders');
      type('SSH Password', 'again');
      await verify();
      const save = holdNextPut();
      await press(submitButton());
      await click('Cancel', dialog());
      await click('Edit Orders');

      await save.fail('Application is online');

      expect(dialog().queryByText('Application is online')).toBeNull();
    });
  });
});

describe('Applications page: server OS note', () => {
  const WINDOWS_NOTE = 'This server runs Windows, but Linux is selected.';
  const LINUX_NOTE = 'This server runs Linux or Unix, but Windows is selected.';
  const test = async (serverOs: string) => {
    vi.mocked(api.post).mockResolvedValueOnce({ status: 'OK', fingerprint: 'SHA256:abc', serverOs } as never);
    await click('Test Connection', dialog());
  };
  const note = () => dialog().queryByRole('status');

  it('offers a switch to Windows when a Windows server is tested on a Linux form', async () => {
    await openNew();
    fill();
    await test('WINDOWS');

    expect(note()?.textContent).toContain(WINDOWS_NOTE);
    expect(within(note()!).getByRole('button', { name: 'Switch to Windows' })).toBeTruthy();
  });

  it('offers a switch to Linux when a Linux server is tested on a Windows form', async () => {
    await openNew('Windows');
    fill();
    await test('LINUX');

    expect(note()?.textContent).toContain(LINUX_NOTE);
    expect(within(note()!).getByRole('button', { name: 'Switch to Linux' })).toBeTruthy();
  });

  it('shows no note for a match, UNKNOWN or before a test', async () => {
    await openNew();
    fill();
    expect(note()).toBeNull();

    await test('UNKNOWN');
    expect(note()).toBeNull();

    await test('LINUX');
    expect(note()).toBeNull();
  });

  it.each([
    ['Server IP', '192.0.2.10'],
    ['SSH Port', '2222'],
    ['SSH Username', 'other'],
    ['SSH Password', 'other'],
  ])('the note goes away when %s changes', async (label, value) => {
    await openNew();
    fill();
    await test('WINDOWS');
    expect(note()).not.toBeNull();

    type(label, value);

    expect(note()).toBeNull();
  });

  it('shows no note for an unrecognised server OS', async () => {
    await openNew();
    fill();
    await test('FREEBSD');

    expect(note()).toBeNull();
  });

  it('shows no note when the answer is only the host key', async () => {
    await openNew();
    fill();
    vi.mocked(api.post).mockResolvedValueOnce({
      status: 'CONFIRM_HOST_KEY',
      fingerprint: 'SHA256:abc',
      serverOs: 'WINDOWS',
    } as never);
    await click('Test Connection', dialog());

    expect(note()).toBeNull();
  });

  it('a second test that fails removes the note', async () => {
    await openNew();
    fill();
    await test('WINDOWS');
    expect(note()).not.toBeNull();
    vi.mocked(api.post).mockRejectedValueOnce(failure('boom'));

    await click('Test Connection', dialog());

    expect(note()).toBeNull();
  });

  it('the note alone never changes the script type', async () => {
    await openNew();
    fill();
    await verify();
    await test('WINDOWS');

    expect(shownType()).toBe('Bash');
    expect(dialog().getByText('Server: Linux')).toBeTruthy();
    await press(submitButton());

    expect(vi.mocked(api.post).mock.calls.at(-1)![1]).toHaveProperty('scriptType', 'BASH');
  });

  it('the Switch button changes the server type, keeps the test, and the POST sends the new type', async () => {
    await openNew();
    fill();
    await test('WINDOWS');

    await click('Switch to Windows', dialog());

    expect(note()).toBeNull();
    expect(dialog().getByText('Server: Windows')).toBeTruthy();
    expect(shownType()).toBe('PowerShell');
    expect(submitButton().disabled).toBe(false);
    await press(submitButton());
    expect(vi.mocked(api.post).mock.calls.at(-1)![1]).toHaveProperty('scriptType', 'POWERSHELL');
  });
});

const shownType = () => (field('Script type') as unknown as HTMLSelectElement).selectedOptions[0]!.textContent;
const optionLabels = () =>
  [...(field('Script type') as unknown as HTMLSelectElement).options].map((o) => o.textContent);

describe('Applications page: server type chooser', () => {
  const sentBody = (call: unknown[]) => call[1] as Record<string, unknown>;
  const storedAs = (scriptType: string) =>
    vi
      .mocked(api.get)
      .mockImplementation((path: string) =>
        Promise.resolve((path === '/applications' ? apps : { ...detail, scriptType }) as never),
      );

  it('asks for the server type first, and Cancel closes it', async () => {
    await show();
    await click('+ Add Application');

    expect(dialog().getByRole('heading')).toBeTruthy();
    expect(dialog().getByRole('button', { name: 'Linux server' })).toBeTruthy();
    expect(dialog().getByRole('button', { name: 'Windows server' })).toBeTruthy();
    expect(screen.queryByLabelText('Server IP')).toBeNull();

    await click('Cancel', dialog());

    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('Linux offers Bash only and sends BASH', async () => {
    await openNew('Linux');
    fill();
    expect(optionLabels()).toEqual(['Bash']);
    expect(dialog().getByText('Server: Linux')).toBeTruthy();
    await verify();

    await press(submitButton());

    expect(sentBody(vi.mocked(api.post).mock.calls[2]!)).toHaveProperty('scriptType', 'BASH');
  });

  it('Windows offers PowerShell and cmd, sends POWERSHELL by default', async () => {
    await openNew('Windows');
    fill();
    expect(optionLabels()).toEqual(['PowerShell', 'cmd']);
    expect(shownType()).toBe('PowerShell');
    await verify();

    await press(submitButton());

    expect(sentBody(vi.mocked(api.post).mock.calls[2]!)).toHaveProperty('scriptType', 'POWERSHELL');
  });

  it('Windows sends CMD when chosen', async () => {
    await openNew('Windows');
    fill();
    type('Script type', 'CMD');
    await verify();

    await press(submitButton());

    expect(sentBody(vi.mocked(api.post).mock.calls[2]!)).toHaveProperty('scriptType', 'CMD');
  });

  it('editing a PowerShell application shows Windows options and no chooser', async () => {
    storedAs('POWERSHELL');
    await show();
    await click('Edit Orders');

    expect(dialog().queryByRole('button', { name: 'Linux server' })).toBeNull();
    expect(dialog().getByText('Server: Windows')).toBeTruthy();
    expect(optionLabels()).toEqual(['PowerShell', 'cmd']);
    expect(shownType()).toBe('PowerShell');
  });

  it('editing a Bash application shows Linux', async () => {
    storedAs('BASH');
    await show();
    await click('Edit Orders');

    expect(dialog().getByText('Server: Linux')).toBeTruthy();
    expect(optionLabels()).toEqual(['Bash']);
  });

  it('Change switches the options and type, and keeps the connection test', async () => {
    await openNew();
    fill();
    await verify();

    await click('Change', dialog());

    expect(dialog().getByText('Server: Windows')).toBeTruthy();
    expect(optionLabels()).toEqual(['PowerShell', 'cmd']);
    expect(shownType()).toBe('PowerShell');
    expect(submitButton().disabled).toBe(false);
    expect(field('SSH Host Key Fingerprint').value).toBe('SHA256:abc');

    type('Script type', 'CMD');
    await click('Change', dialog());

    expect(dialog().getByText('Server: Linux')).toBeTruthy();
    expect(shownType()).toBe('Bash');
  });
});

describe('Applications page: stored script type', () => {
  const storedAs = (scriptType: string) =>
    vi
      .mocked(api.get)
      .mockImplementation((path: string) =>
        Promise.resolve((path === '/applications' ? apps : { ...detail, scriptType }) as never),
      );

  it('keeps the stored script type when editing', async () => {
    storedAs('CMD');
    await show();
    await click('Edit Orders');

    expect(shownType()).toBe('cmd');
    await press(dialog().getByRole<HTMLButtonElement>('button', { name: /^Save/ }));

    expect(api.put).toHaveBeenCalledWith('/applications/1', expect.objectContaining({ scriptType: 'CMD' }));
  });

  it('an unknown stored script type shows Bash', async () => {
    storedAs('ZSH');
    await show();
    await click('Edit Orders');

    expect(shownType()).toBe('Bash');
    await press(dialog().getByRole<HTMLButtonElement>('button', { name: /^Save/ }));

    expect(api.put).toHaveBeenCalledWith('/applications/1', expect.objectContaining({ scriptType: 'BASH' }));
  });
});

describe('Setup guide link', () => {
  const guide = () => dialog().getByRole<HTMLAnchorElement>('link', { name: 'Setup guide' });

  it('opens the Linux guide in a new tab for a Linux server', async () => {
    await openNew('Linux');
    expect(guide().getAttribute('href')).toBe('/guides/linux');
    expect(guide().getAttribute('target')).toBe('_blank');
    expect(guide().getAttribute('rel')).toContain('noopener');
  });

  it('opens the Windows guide for a Windows server and follows Change', async () => {
    await openNew('Windows');
    expect(guide().getAttribute('href')).toBe('/guides/windows');
    expect(guide().getAttribute('target')).toBe('_blank');
    expect(guide().getAttribute('rel')).toContain('noopener');

    await click('Change', dialog());
    expect(guide().getAttribute('href')).toBe('/guides/linux');
  });
});

describe('Applications page: check scripts', () => {
  const checkButton = () => dialog().getByRole<HTMLButtonElement>('button', { name: /^Check/ });

  it('checks scripts of a new application', async () => {
    await openNew();
    fill();
    vi.mocked(api.post).mockResolvedValueOnce({ findings: [], warning: null } as never);

    await press(checkButton());

    expect(api.post).toHaveBeenCalledWith(
      '/applications/check-scripts',
      expect.objectContaining({ startScript: 'a', stopScript: 'b', logScript: 'c', sshPort: undefined }),
    );
    expect(dialog().getByText('No problems found.')).toBeTruthy();
  });

  it('shows each finding', async () => {
    await openNew();
    fill();
    vi.mocked(api.post).mockResolvedValueOnce({
      findings: [{ script: 'stop', line: '4', message: "Missing closing '}'." }],
      warning: null,
    } as never);

    await press(checkButton());

    expect(dialog().getByText(/stop script, line 4: Missing closing '}'\./)).toBeTruthy();
    expect(dialog().queryByText('No problems found.')).toBeNull();
  });

  it('shows the warning', async () => {
    await openNew();
    fill();
    vi.mocked(api.post).mockResolvedValueOnce({ findings: [], warning: 'Script validation unavailable: not checked.' } as never);

    await press(checkButton());

    expect(dialog().getByText('Script validation unavailable: not checked.')).toBeTruthy();
    expect(dialog().queryByText('No problems found.')).toBeNull();
  });

  it('checks an existing application by id', async () => {
    await show();
    await click('Edit Orders');
    vi.mocked(api.post).mockResolvedValueOnce({ findings: [], warning: null } as never);

    await press(checkButton());

    const [path, body] = vi.mocked(api.post).mock.calls[0]!;
    expect(path).toBe('/applications/1/check-scripts');
    expect((body as Record<string, unknown>).sshPassword).toBeUndefined();
    expect((body as Record<string, unknown>).sshHostKeyFingerprint).toBeUndefined();
    expect(dialog().getByText('No problems found.')).toBeTruthy();
  });

  it('editing a script clears the result', async () => {
    await openNew();
    fill();
    vi.mocked(api.post).mockResolvedValueOnce({ findings: [], warning: null } as never);
    await press(checkButton());
    expect(dialog().getByText('No problems found.')).toBeTruthy();

    type('Stop Script', 'b2');

    expect(dialog().queryByText('No problems found.')).toBeNull();
  });

  it('drops an answer that arrives after the script was edited', async () => {
    await openNew();
    fill();
    let answer: (v: unknown) => void = () => {};
    vi.mocked(api.post).mockImplementationOnce(() => new Promise((r) => (answer = r as (v: unknown) => void)));
    await press(checkButton());
    type('Start Script', 'a2');

    answer({ findings: [], warning: null });
    await flush();

    expect(dialog().queryByText('No problems found.')).toBeNull();
  });

  it('drops an answer that arrives after the form closed', async () => {
    await openNew();
    fill();
    let answer: (v: unknown) => void = () => {};
    vi.mocked(api.post).mockImplementationOnce(() => new Promise((r) => (answer = r as (v: unknown) => void)));
    await press(checkButton());
    await click('Close', dialog());
    await addApp();
    fill();

    answer({ findings: [], warning: null });
    await flush();

    expect(dialog().queryByText('No problems found.')).toBeNull();
  });

  it('shows the error message when the check fails', async () => {
    await openNew();
    fill();
    vi.mocked(api.post).mockRejectedValueOnce(failure('SSH host key fingerprint is required: run Test Connection first'));

    await press(checkButton());

    expect(dialog().getByText('SSH host key fingerprint is required: run Test Connection first')).toBeTruthy();
  });

  it('needs all three scripts, and a tested connection for PowerShell', async () => {
    await openNew('Windows');
    fill();
    expect(checkButton().disabled).toBe(true); // PowerShell, not verified
    await verify();
    expect(checkButton().disabled).toBe(false);
    type('Log Script', '  ');
    expect(checkButton().disabled).toBe(true);
  });
});

describe('Applications page: default text', () => {
  const never = () => new Promise<never>(() => {});

  it('names the columns and says why a button is blocked', async () => {
    await show();

    expect(screen.getAllByRole('columnheader').map((c) => c.textContent)).toEqual(['Name', 'Status', 'Actions']);
    expect(screen.getByRole('button', { name: 'Edit Billing' }).title).toBe('Must be Offline to edit');
    expect(screen.getByRole('button', { name: 'Delete Billing' }).title).toBe('Must be Offline to delete');
  });

  it('says it is loading', async () => {
    vi.mocked(api.get).mockImplementation(never);
    await show();

    expect(screen.getByRole('status').textContent).toBe('Loading…');
  });

  it('says it is deleting, under the same spoken name', async () => {
    vi.mocked(api.delete).mockImplementation(never);
    await show();
    await click('Delete Orders');

    await click('Delete', dialog());

    expect(screen.getByRole('button', { name: 'Delete Orders', hidden: true }).textContent).toBe('Deleting…');
  });

  it('words the server type chooser', async () => {
    await show();
    await click('+ Add Application');

    expect(dialog().getByRole('heading').textContent).toBe('Add Application');
    expect(dialog().getByText('Which kind of server does the application run on?')).toBeTruthy();
  });

  it('says it is testing and checking', async () => {
    await openNew();
    fill();
    vi.mocked(api.post).mockImplementation(never);

    await click('Test Connection', dialog());
    await click('Check scripts', dialog());

    expect(dialog().getByRole('button', { name: 'Testing…' })).toBeTruthy();
    expect(dialog().getByRole('button', { name: 'Checking…' })).toBeTruthy();
  });

  it('says it is saving, and words the blank password and fingerprint', async () => {
    vi.mocked(api.put).mockImplementation(never);
    await show();
    await click('Edit Orders');
    expect(field('SSH Password').placeholder).toBe('Leave empty to keep the saved password');
    expect(field('SSH Host Key Fingerprint').placeholder).toBe('Captured after a successful Test Connection');

    await press(submitButton());

    expect(submitButton().textContent).toBe('Saving…');
  });

  it('labels the messages and explains them', async () => {
    await openNew();

    const labels = [...screen.getByRole('dialog').querySelectorAll('textarea')].slice(-8);
    expect(labels.map((t) => t.closest('label')!.textContent)).toEqual([
      'Email — Start message',
      'Email — Stop message',
      'Email — External online (⚠️ alert)',
      'Email — External offline (⚠️ alert)',
      'SMS — Start message (0/160)',
      'SMS — Stop message (0/160)',
      'SMS — External online (0/160)',
      'SMS — External offline (0/160)',
    ]);
    const heading = dialog().getByRole('heading', { name: 'Custom notification messages' });
    expect(heading.nextElementSibling!.textContent).toBe(
      'Optional. Leave blank to use the default wording. Placeholders: {appName}, {actor}, {role}, {timestamp} ' +
        '({actor}/{role} only apply to Start/Stop — external events have no logged-in actor).',
    );
  });
});

describe('Applications page: renamed text', () => {
  const list = {
    'applicationList.button.add': 'New app',
    'applicationList.column.name': 'App',
    'applicationList.column.status': 'State',
    'applicationList.column.actions': 'Do',
    'applicationList.button.health': 'Checks',
    'applicationList.button.health.label': 'Checks of {name}',
    'applicationList.button.group': 'Team',
    'applicationList.button.group.label': 'Team of {name}',
    'applicationList.button.group.none': 'No team',
    'applicationList.button.edit': 'Change it',
    'applicationList.button.edit.label': 'Change {name}',
    'applicationList.button.delete': 'Remove',
    'applicationList.button.deleting': 'Removing…',
    'applicationList.button.delete.label': 'Remove {name}',
  };
  const form = {
    'applicationForm.os.title': 'Pick a server',
    'applicationForm.os.question': 'Where does it run?',
    'applicationForm.os.linux': 'Penguin',
    'applicationForm.os.windows': 'Panes',
    'applicationForm.button.cancel': 'Back',
    'applicationForm.title.edit': 'Changing',
    'applicationForm.title.new': 'Adding',
    'applicationForm.link.guide': 'How to',
    'applicationForm.label.name': 'Title',
    'applicationForm.label.serverIp': 'Host',
    'applicationForm.label.sshPort': 'Port',
    'applicationForm.label.sshUsername': 'Login',
    'applicationForm.label.sshPassword': 'Secret',
    'applicationForm.os.current': 'Machine: {os}',
    'applicationForm.button.changeOs': 'Other',
    'applicationForm.label.scriptType': 'Shell',
    'applicationForm.label.startScript': 'Run',
    'applicationForm.label.stopScript': 'Halt',
    'applicationForm.label.logScript': 'Tail',
    'applicationForm.button.saving': 'Keeping…',
    'applicationForm.button.creating': 'Making…',
    'applicationForm.button.save': 'Keep',
    'applicationForm.button.create': 'Make',
    'applicationForm.button.test': 'Probe',
    'applicationForm.button.testing': 'Probing…',
    'applicationForm.button.check': 'Lint',
    'applicationForm.button.checking': 'Linting…',
  };
  const all = { ...list, ...form };

  const submit = () => document.querySelector<HTMLButtonElement>('[role="dialog"] button[type="submit"]')!;
  const named = (name: string) => screen.getByRole<HTMLButtonElement>('button', { name });
  async function openRenamed(os = 'Penguin') {
    await show(all);
    await click('+ New app');
    await click(os, dialog());
  }
  function fillRenamed() {
    type('Title', 'Shop front');
    type('Host', '192.0.2.9');
    type('Login', 'deploy');
    type('Secret', 'secret');
    type('Run', 'a');
    type('Halt', 'b');
    type('Tail', 'c');
  }
  async function verifyRenamed() {
    vi.mocked(api.post).mockResolvedValueOnce({ status: 'CONFIRM_HOST_KEY', fingerprint: 'SHA256:abc' } as never);
    await click('Probe', dialog());
    vi.mocked(api.post).mockResolvedValueOnce({ status: 'OK', fingerprint: 'SHA256:abc' } as never);
    await click('Trust key and sign in', dialog());
  }

  it('renames the list, and each button still opens its own application', async () => {
    await show(list);

    expect(screen.getAllByRole('columnheader').map((c) => c.textContent)).toEqual(['App', 'State', 'Do']);
    expect(named('+ New app')).toBeTruthy();
    expect(named('Checks of Billing').textContent).toBe('Checks');
    expect(named('Team of Billing').textContent).toBe('Team');
    expect(named('Team of Billing').title).toBe('No team');
    expect(named('Change Orders').textContent).toBe('Change it');
    expect(named('Remove Orders').textContent).toBe('Remove');
    expect(named('Change Billing').disabled).toBe(true);
    expect(named('Change Billing').title).toBe('Must be Offline to edit');
    expect(named('Remove Billing').disabled).toBe(true);
    expect(named('Remove Billing').title).toBe('Must be Offline to delete');

    await click('Checks of Billing');
    expect(screen.getByText('health of Billing')).toBeTruthy();
    await click('Team of Orders');
    expect(field('Group name').value).toBe('Shop');
    await click('Close', dialog());
    await click('Change Orders');
    expect(api.get).toHaveBeenLastCalledWith('/applications/1');
    expect(field('Name').value).toBe('Orders');
  });

  it('shows the default spoken name when the override has no {name}', async () => {
    await show({ 'applicationList.button.edit.label': 'Change it' });

    expect(named('Edit Orders')).toBeTruthy();
  });

  it('renames the loading and empty texts', async () => {
    const texts = { 'applicationList.loading': 'Fetching…', 'applicationList.none': 'Nothing here.' };
    vi.mocked(api.get).mockImplementationOnce(() => new Promise<never>(() => {}));
    await show(texts);
    expect(screen.getByRole('status').textContent).toBe('Fetching…');
    cleanup();

    vi.mocked(api.get).mockResolvedValue([] as never);
    await show(texts);
    expect(screen.getByText('Nothing here.')).toBeTruthy();
  });

  it('deletes only after the unchanged dialog is confirmed', async () => {
    vi.mocked(api.delete).mockImplementation(() => new Promise<never>(() => {}));
    await show(list);

    await click('Remove Orders');
    expect(dialog().getByText('Delete application?')).toBeTruthy();
    expect(dialog().getByRole('button', { name: 'Cancel' })).toBeTruthy();
    expect(api.delete).not.toHaveBeenCalled();
    await click('Delete', dialog());

    expect(api.delete).toHaveBeenCalledWith('/applications/1');
    expect(screen.getByRole('button', { name: 'Remove Orders', hidden: true }).textContent).toBe('Removing…');
  });

  it.each([
    ['Penguin', 'BASH', ['Bash']],
    ['Panes', 'POWERSHELL', ['PowerShell', 'cmd']],
  ])('the renamed %s button gives %s', async (button, scriptType, options) => {
    await show(all);
    await click('+ New app');
    expect(dialog().getByRole('heading').textContent).toBe('Pick a server');
    expect(dialog().getByText('Where does it run?')).toBeTruthy();
    await click(button, dialog());

    const select = field('Shell') as unknown as HTMLSelectElement;
    expect(select.value).toBe(scriptType);
    expect([...select.options].map((o) => o.textContent)).toEqual(options);
    expect(dialog().getByText(`Machine: ${scriptType === 'BASH' ? 'Linux' : 'Windows'}`)).toBeTruthy();
  });

  it('closes the chooser with the renamed Cancel', async () => {
    await show(all);
    await click('+ New app');

    await click('Back', dialog());

    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('creates with the same body', async () => {
    await openRenamed();
    expect(dialog().getByText('Adding')).toBeTruthy();
    expect(dialog().getByRole('link', { name: 'How to' }).getAttribute('href')).toBe('/guides/linux');
    fillRenamed();
    type('Port', '10023');
    await verifyRenamed();
    expect(submit().textContent).toBe('Make');
    vi.mocked(api.post).mockImplementationOnce(() => new Promise<never>(() => {}));

    await press(submit());

    expect(submit().textContent).toBe('Making…');
    expect(vi.mocked(api.post).mock.calls[2]).toEqual([
      '/applications',
      {
        name: 'Shop front',
        serverIp: '192.0.2.9',
        sshPort: '10023',
        sshUsername: 'deploy',
        sshPassword: 'secret',
        sshHostKeyFingerprint: 'SHA256:abc',
        scriptType: 'BASH',
        startScript: 'a',
        stopScript: 'b',
        logScript: 'c',
        ...emptyMessages,
      },
    ]);
  });

  it('saves an edit with the same body, leaving out a blank password', async () => {
    vi.mocked(api.put).mockImplementationOnce(() => new Promise<never>(() => {}));
    await show(all);
    await click('Change Orders');
    expect(dialog().getByText('Changing')).toBeTruthy();
    expect(dialog().getByRole('button', { name: 'Back' })).toBeTruthy();
    expect(submit().textContent).toBe('Keep');

    await press(submit());

    expect(submit().textContent).toBe('Keeping…');
    expect(vi.mocked(api.put).mock.calls[0]).toEqual([
      '/applications/1',
      {
        name: 'Orders',
        serverIp: '192.0.2.5',
        sshPort: '22',
        sshUsername: 'ops',
        sshPassword: undefined,
        sshHostKeyFingerprint: undefined,
        scriptType: 'BASH',
        startScript: 'start',
        stopScript: 'stop',
        logScript: 'logs',
        ...emptyMessages,
        smsStopMessage: 'bye',
      },
    ]);
  });

  it('keeps the validation message', async () => {
    await openRenamed();
    fillRenamed();
    await verifyRenamed();
    type('Title', ' ');

    await press(submit());

    expect(dialog().getByText('Name is required.')).toBeTruthy();
    expect(api.post).toHaveBeenCalledTimes(2);
  });

  it('tests the connection the same way under the new button name', async () => {
    await openRenamed();
    fillRenamed();
    expect(dialog().getByText('Run Probe first.')).toBeTruthy();
    expect(field('SSH Host Key Fingerprint').placeholder).toBe('Captured after a successful Probe');
    expect(submit().disabled).toBe(true);

    await verifyRenamed();

    const request = { serverIp: '192.0.2.9', sshUsername: 'deploy', sshPassword: 'secret' };
    expect(vi.mocked(api.post).mock.calls).toEqual([
      ['/applications/test-connection', { ...request, sshHostKeyFingerprint: undefined }],
      ['/applications/test-connection', { ...request, sshHostKeyFingerprint: 'SHA256:abc' }],
    ]);
    expect(dialog().getByText('Verified — fingerprint captured')).toBeTruthy();
    expect(submit().disabled).toBe(false);
  });

  it('keeps the key warning and the server OS note', async () => {
    await openRenamed();
    fillRenamed();
    vi.mocked(api.post).mockResolvedValueOnce({ status: 'CONFIRM_HOST_KEY', fingerprint: 'SHA256:abc' } as never);
    await click('Probe', dialog());
    expect(dialog().getByText(/The password has not been sent yet/)).toBeTruthy();
    vi.mocked(api.post).mockResolvedValueOnce({ status: 'OK', serverOs: 'WINDOWS' } as never);
    await click('Trust key and sign in', dialog());

    expect(dialog().getByRole('status').textContent).toContain('This server runs Windows, but Linux is selected.');
    await click('Switch to Windows', dialog());
    expect(dialog().getByText('Machine: Windows')).toBeTruthy();
    await click('Other', dialog());
    expect(dialog().getByText('Machine: Linux')).toBeTruthy();
  });

  it('shows the renamed testing text', async () => {
    await openRenamed();
    fillRenamed();
    vi.mocked(api.post).mockImplementation(() => new Promise<never>(() => {}));

    await click('Probe', dialog());
    await click('Lint', dialog());

    expect(dialog().getByRole('button', { name: 'Probing…' })).toBeTruthy();
    expect(dialog().getByRole('button', { name: 'Linting…' })).toBeTruthy();
  });

  it.each([
    [[], 'No problems found.'],
    [[{ script: 'stop', line: '4', message: 'Bad.' }], 'stop script, line 4: Bad.'],
  ])('checks the scripts the same way, result %#', async (findings, result) => {
    await openRenamed();
    fillRenamed();
    vi.mocked(api.post).mockResolvedValueOnce({ findings, warning: null } as never);

    await click('Lint', dialog());

    expect(api.post).toHaveBeenCalledWith(
      '/applications/check-scripts',
      expect.objectContaining({ startScript: 'a', stopScript: 'b', logScript: 'c', sshPort: undefined }),
    );
    expect(dialog().getByText(result)).toBeTruthy();
  });

  const messages = {
    'applicationForm.messages.title': 'Own words',
    'applicationForm.messages.emailStart': 'Mail up',
    'applicationForm.messages.emailStop': 'Mail down',
    'applicationForm.messages.emailOnline': 'Mail reachable',
    'applicationForm.messages.emailOffline': 'Mail unreachable',
    'applicationForm.messages.smsStart': 'Text up',
    'applicationForm.messages.smsStop': 'Text down',
    'applicationForm.messages.smsOnline': 'Text reachable',
    'applicationForm.messages.smsOffline': 'Text unreachable',
  };

  it('renames the message labels, which still fill the same fields', async () => {
    await show(messages);
    await addApp();
    const labels = [...screen.getByRole('dialog').querySelectorAll('textarea')].slice(-8);
    expect(labels.map((t) => t.closest('label')!.textContent)).toEqual([
      'Mail up',
      'Mail down',
      'Mail reachable',
      'Mail unreachable',
      'Text up (0/160)',
      'Text down (0/160)',
      'Text reachable (0/160)',
      'Text unreachable (0/160)',
    ]);
    expect(dialog().getByRole('heading', { name: 'Own words' })).toBeTruthy();
    fill();
    await verify();
    type(/^Text down/, 'hello');
    expect(dialog().getByText('Text down (5/160)')).toBeTruthy();
    expect(field(/^Text down/).maxLength).toBe(160);

    await press(submitButton());

    expect(vi.mocked(api.post).mock.calls[2]![1]).toMatchObject({ ...emptyMessages, smsStopMessage: 'hello' });
  });

  it('sends empty messages from an untouched form, never a label', async () => {
    await show(messages);
    await addApp();
    fill();
    await verify();

    await press(submitButton());

    expect(vi.mocked(api.post).mock.calls[2]![1]).toMatchObject(emptyMessages);
  });

  it('makes no extra requests', async () => {
    await show({ ...all, ...messages });
    await click('Change Orders');

    expect(vi.mocked(api.get).mock.calls).toEqual([['/applications'], ['/applications/1']]);
    expect(api.post).not.toHaveBeenCalled();
    expect(api.put).not.toHaveBeenCalled();
    expect(api.delete).not.toHaveBeenCalled();
  });
});
