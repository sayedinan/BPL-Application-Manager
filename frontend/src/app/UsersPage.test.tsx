// What the Users page shows and what it sends to the server.
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { UsersPage } from '@/app/UsersPage';
import { ApiError, api } from '@/api/client';
import { UiTextContext } from '@/lib/uiTextContext';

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
  return { ApiError: FakeApiError, api: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() } };
});

let viewer: { id: string; role: string };
vi.mock('@/auth/AuthContext', () => ({ useAuth: () => ({ user: viewer }) }));

const account = (id: string, username: string, role: string, more: object = {}) => ({
  id,
  username,
  full_name: `${username} Full`,
  role,
  email: `${username}@example.com`,
  phone_number: '8801712345678',
  must_change_password: false,
  created_at: '2026-01-02T03:04:05Z',
  assignedApplicationIds: [] as number[],
  online: false,
  ...more,
});

let users: ReturnType<typeof account>[];

const flush = () =>
  act(async () => {
    await new Promise((r) => setTimeout(r, 0));
  });

async function show(role = 'SYS_ADMIN', overrides: Record<string, string> = {}) {
  viewer = { id: 'me', role };
  render(
    <UiTextContext.Provider value={overrides}>
      <UsersPage />
    </UiTextContext.Provider>,
  );
  await flush();
}

const click = async (name: string | RegExp, scope: ReturnType<typeof within> | typeof screen = screen) => {
  fireEvent.click(scope.getByRole('button', { name }));
  await flush();
};
const dialog = () => within(screen.getByRole('dialog'));
const type = (label: string | RegExp, value: string) =>
  fireEvent.change(dialog().getByLabelText(label), { target: { value } });
const rowOf = (username: string) =>
  within(screen.getAllByRole('row').find((row) => row.textContent!.includes(username))!);

function fillNewUser() {
  type(/^Full name/, '  New Person ');
  type(/^Username/, ' newbie ');
  type(/^Email/, ' new@example.com ');
  type(/^Phone number/, '71-2345678abc9');
}

beforeEach(() => {
  users = [
    account('me', 'boss', 'SYS_ADMIN', { online: true }),
    account('u1', 'alice', 'USER', { assignedApplicationIds: [1, 99] }),
    account('u2', 'carol', 'ADMIN', { must_change_password: true, phone_number: null }),
    account('u3', 'dave', 'USER'),
  ];
  vi.mocked(api.get).mockImplementation((path: string) =>
    Promise.resolve(
      (path.includes('applications')
        ? [
            { id: 1, name: 'Orders' },
            { id: 2, name: 'Billing' },
          ]
        : users) as never,
    ),
  );
  vi.mocked(api.post).mockResolvedValue({ id: 'x', username: 'newbie', temporaryPassword: 'tmp-secret' } as never);
  vi.mocked(api.put).mockResolvedValue(undefined as never);
  vi.mocked(api.delete).mockResolvedValue(undefined as never);
});

afterEach(() => {
  // Here, so that a failing timer test cannot leave the fake clock on for the next one.
  vi.useRealTimers();
  cleanup();
  vi.clearAllMocks();
});

describe('Users page: list', () => {
  it('shows each account with its applications, role and state', async () => {
    await show();

    expect(rowOf('alice').getByText('Orders')).toBeTruthy();
    expect(rowOf('alice').getByText('#99')).toBeTruthy();
    expect(rowOf('alice').getByText('User')).toBeTruthy();
    expect(rowOf('dave').getByText('None assigned')).toBeTruthy();
    expect(rowOf('carol').getByText('All applications')).toBeTruthy();
    expect(rowOf('carol').getByText('Must change password')).toBeTruthy();
    expect(rowOf('boss').getByText('Sys.Admin')).toBeTruthy();
    expect(rowOf('boss').getByText('Online')).toBeTruthy();
    expect(rowOf('boss').getByText('(you)')).toBeTruthy();
  });

  it('does not let you delete yourself', async () => {
    await show();

    expect(rowOf('boss').getByRole<HTMLButtonElement>('button', { name: 'Delete boss' }).disabled).toBe(true);
  });

  it('offers an Admin no changes to Admin accounts', async () => {
    await show('ADMIN');

    expect(rowOf('carol').queryByRole('button', { name: 'Edit carol' })).toBeNull();
    expect(rowOf('boss').queryByRole('button', { name: 'Delete boss' })).toBeNull();
    expect(rowOf('alice').getByRole('button', { name: 'Edit alice' })).toBeTruthy();
  });

  it('says when there are no users', async () => {
    users = [];
    await show();

    expect(screen.getByText('No users yet.')).toBeTruthy();
  });

  it('shows why the list could not be loaded', async () => {
    vi.mocked(api.get).mockRejectedValue(new ApiError('Server is busy', 503, null, null));
    await show();

    expect(screen.getByText('Server is busy')).toBeTruthy();
  });

  it('loads the list again every 15 seconds', async () => {
    vi.useFakeTimers();
    viewer = { id: 'me', role: 'SYS_ADMIN' };
    render(<UsersPage />);
    const listCalls = () => vi.mocked(api.get).mock.calls.filter(([path]) => String(path).includes('users')).length;

    await act(() => vi.advanceTimersByTimeAsync(14_999));
    expect(listCalls()).toBe(1);
    await act(() => vi.advanceTimersByTimeAsync(1));
    expect(listCalls()).toBe(2);
    vi.useRealTimers();
  });

  it('shows the details of an account', async () => {
    await show();

    fireEvent.click(rowOf('carol').getByRole('button', { name: 'View details' }));
    await flush();

    const details = dialog();
    expect(details.getByText('User details')).toBeTruthy();
    expect(details.getByText('carol Full')).toBeTruthy();
    expect(details.getByText('carol@example.com')).toBeTruthy();
    expect(details.getByText('none')).toBeTruthy();
    expect(details.getByText('All applications')).toBeTruthy();
    expect(details.getByText('Offline')).toBeTruthy();
    expect(details.getByText('Must change password')).toBeTruthy();
  });
});

describe('Users page: new user', () => {
  async function open(role = 'SYS_ADMIN') {
    await show(role);
    await click('+ Add User');
  }

  it('asks for every field before sending anything', async () => {
    await open();

    await click('Create User', dialog());

    for (const message of [
      'Full name is required.',
      'Username is required.',
      'Email is required.',
      'Phone number is required — exactly 9 digits after 8801.',
    ]) {
      expect(dialog().getByText(message)).toBeTruthy();
    }
    expect(api.post).not.toHaveBeenCalled();
  });

  it('checks the shape of the email address', async () => {
    await open();
    fillNewUser();
    type(/^Email/, 'not-an-address');

    await click('Create User', dialog());

    expect(dialog().getByText('Enter a valid email address.')).toBeTruthy();
    expect(api.post).not.toHaveBeenCalled();
  });

  it('sends trimmed values and shows the temporary password once', async () => {
    await open();
    fillNewUser();

    await click('Create User', dialog());

    expect(api.post).toHaveBeenCalledWith('/users', {
      username: 'newbie',
      fullName: 'New Person',
      role: 'USER',
      email: 'new@example.com',
      phoneNumber: '8801712345678',
      assignedApplicationIds: [],
    });
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(screen.getByText('User "newbie" created.')).toBeTruthy();
    expect(screen.getByText('tmp-secret')).toBeTruthy();
    await click('Dismiss');
    expect(screen.queryByText('tmp-secret')).toBeNull();
  });

  it('copies the temporary password', async () => {
    const writeText = vi.fn(() => Promise.resolve());
    Object.assign(navigator, { clipboard: { writeText } });
    await open();
    fillNewUser();
    await click('Create User', dialog());

    await click('Copy password');

    expect(writeText).toHaveBeenCalledWith('tmp-secret');
    expect(screen.getByRole('button', { name: 'Copied ✓' })).toBeTruthy();
  });

  it('does not say "Copied" when the clipboard is blocked and the fallback fails', async () => {
    Object.assign(navigator, { clipboard: { writeText: vi.fn(() => Promise.reject(new Error('blocked'))) } });
    document.execCommand = vi.fn(() => false);
    await open();
    fillNewUser();
    await click('Create User', dialog());

    await click('Copy password');

    expect(screen.queryByRole('button', { name: 'Copied ✓' })).toBeNull();
    expect(screen.getByText(/Could not copy/)).toBeTruthy();
  });

  it('says "Copied" when the fallback works', async () => {
    Object.assign(navigator, { clipboard: { writeText: vi.fn(() => Promise.reject(new Error('blocked'))) } });
    document.execCommand = vi.fn(() => true);
    await open();
    fillNewUser();
    await click('Create User', dialog());

    await click('Copy password');

    expect(screen.getByRole('button', { name: 'Copied ✓' })).toBeTruthy();
  });

  it('creates Admins at their own address', async () => {
    await open();
    fillNewUser();
    type(/^Role/, 'ADMIN');

    await click('Create User', dialog());

    expect(vi.mocked(api.post).mock.calls[0]![0]).toBe('/users/create-admin');
  });

  it('offers an Admin only the User role', async () => {
    await open('ADMIN');

    expect(dialog().getAllByRole('option')).toHaveLength(1);
    expect(dialog().getByText('Only Sys.Admin can create Admin accounts.')).toBeTruthy();
  });

  it('puts server messages under their fields', async () => {
    vi.mocked(api.post).mockRejectedValue(
      new ApiError('Validation failed', 400, 'VALIDATION', {
        fullName: 'must not be blank',
        email: 'email must look like name@example.com',
      }),
    );
    await open();
    fillNewUser();

    await click('Create User', dialog());

    expect(dialog().getByText('Full name is required.')).toBeTruthy();
    expect(dialog().getByText('email must look like name@example.com')).toBeTruthy();
  });

  it('says when the username is taken', async () => {
    vi.mocked(api.post).mockRejectedValue(new ApiError('exists', 409, 'DUPLICATE_NAME', null));
    await open();
    fillNewUser();

    await click('Create User', dialog());

    expect(dialog().getByText('This username is already taken.')).toBeTruthy();
  });

  it('shows other server errors with their details', async () => {
    vi.mocked(api.post).mockRejectedValue(new ApiError('Refused', 400, null, { other: 'bad' }));
    await open();
    fillNewUser();

    await click('Create User', dialog());

    expect(dialog().getByText('Refused (other: bad)')).toBeTruthy();
  });

  it('forgets what was typed once closed', async () => {
    await open();
    fillNewUser();

    await click('Close', dialog());
    await click('+ Add User');

    expect(dialog().getByLabelText<HTMLInputElement>(/^Username/).value).toBe('');
  });
});

describe('Users page: editing', () => {
  async function edit(username: string, role = 'SYS_ADMIN') {
    await show(role);
    await click(`Edit ${username}`);
  }

  it('starts with the stored values and sends them all', async () => {
    await edit('alice');

    expect(dialog().getByLabelText<HTMLInputElement>(/^Phone number/).value).toBe('712345678');
    fireEvent.click(dialog().getByRole('checkbox', { name: 'Billing' }));
    fireEvent.click(dialog().getByRole('checkbox', { name: 'Orders' }));
    await click('Save', dialog());

    expect(api.put).toHaveBeenCalledWith('/users/u1', {
      username: 'alice',
      fullName: 'alice Full',
      email: 'alice@example.com',
      phoneNumber: '8801712345678',
      role: 'USER',
      assignedApplicationIds: [99, 2],
    });
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('sends an empty phone number to remove it', async () => {
    await edit('alice');
    type(/^Phone number/, '');

    await click('Save', dialog());

    expect(vi.mocked(api.put).mock.calls[0]![1]).toMatchObject({ phoneNumber: '' });
  });

  it('refuses empty fields and a short phone number', async () => {
    await edit('alice');
    type(/^Full name/, ' ');
    type(/^Username/, ' ');
    type(/^Email/, 'x');
    type(/^Phone number/, '123');

    await click('Save', dialog());

    for (const message of [
      'Full name is required.',
      'Username is required.',
      'Enter a valid email address.',
      'Phone number must be exactly 9 digits after 8801.',
    ]) {
      expect(dialog().getByText(message)).toBeTruthy();
    }
    expect(api.put).not.toHaveBeenCalled();
  });

  it('hides the applications when the role sees them all', async () => {
    await edit('alice');

    type(/^Role/, 'ADMIN');

    expect(dialog().queryByRole('checkbox')).toBeNull();
    expect(dialog().getByText('Admin and Sys.Admin see all applications — no assignment needed.')).toBeTruthy();
  });

  it('shows a server error and stays open', async () => {
    vi.mocked(api.put).mockRejectedValue(new ApiError('At least one Sys.Admin must remain.', 409, null, null));
    await edit('alice');

    await click('Save', dialog());

    expect(dialog().getByText('At least one Sys.Admin must remain.')).toBeTruthy();
  });
});

// Closing a dialog does not cancel its request, so nothing else may be sent until it has finished.
describe('Users page: a dialog closed while sending', () => {
  /** A request that stays unanswered until `answer` is called. */
  function unanswered(request: typeof api.post | typeof api.put) {
    let answer: () => void = () => {};
    vi.mocked(request).mockImplementation(
      () =>
        new Promise((resolve) => {
          answer = () => resolve({ username: 'newbie', temporaryPassword: 'tmp-secret' } as never);
        }),
    );
    return async () => {
      answer();
      await flush();
    };
  }
  const button = (name: RegExp) => dialog().getByRole<HTMLButtonElement>('button', { name });

  it('does not let a second account be created', async () => {
    const answer = unanswered(api.post);
    await show();
    await click('+ Add User');
    fillNewUser();
    await click('Create User', dialog());
    await click('Close', dialog());

    await click('+ Add User');

    expect(button(/Creat/).disabled).toBe(true);
    await answer();
    await click('+ Add User');
    expect(button(/Create User/).disabled).toBe(false);
  });

  it('does not let a second account be saved', async () => {
    const answer = unanswered(api.put);
    await show();
    await click('Edit alice');
    await click('Save', dialog());
    await click('Cancel', dialog());

    await click('Edit dave');

    expect(button(/Sav/).disabled).toBe(true);
    await answer();
    await click('Edit dave');
    expect(button(/Save/).disabled).toBe(false);
  });
});

describe('Users page: a late answer and a dialog opened since', () => {
  function unanswered(request: typeof api.post | typeof api.put) {
    let answer: () => void = () => {};
    vi.mocked(request).mockImplementation(
      () =>
        new Promise((resolve) => {
          answer = () => resolve({ username: 'newbie', temporaryPassword: 'tmp-secret' } as never);
        }),
    );
    return async () => {
      answer();
      await flush();
    };
  }

  it('keeps a reopened new-user dialog open, with what was typed', async () => {
    const answer = unanswered(api.post);
    await show();
    await click('+ Add User');
    fillNewUser();
    await click('Create User', dialog());
    await click('Close', dialog());
    await click('+ Add User');
    type(/^Full name/, 'Second Person');

    await answer();

    expect((dialog().getByLabelText(/^Full name/) as HTMLInputElement).value).toBe('Second Person');
    // The first account was created, and its password is still shown.
    expect(screen.getByText('tmp-secret')).toBeTruthy();
  });

  it('keeps a dialog for another account open when an earlier save finishes', async () => {
    const answer = unanswered(api.put);
    await show();
    await click('Edit alice');
    await click('Save', dialog());
    await click('Cancel', dialog());
    await click('Edit dave');

    await answer();

    expect(dialog().getByText(/Edit "dave"/)).toBeTruthy();
  });
});

describe('Users page: deleting', () => {
  it('asks first, then deletes and reloads', async () => {
    await show();
    await click('Delete alice');
    expect(api.delete).not.toHaveBeenCalled();
    expect(dialog().getByText('Delete user?')).toBeTruthy();

    await click('Delete', dialog());

    expect(api.delete).toHaveBeenCalledWith('/users/u1');
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('does nothing when cancelled', async () => {
    await show();
    await click('Delete alice');

    await click('Cancel', dialog());

    expect(api.delete).not.toHaveBeenCalled();
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('shows why a deletion failed', async () => {
    vi.mocked(api.delete).mockRejectedValue(new ApiError('Not allowed', 403, null, null));
    await show();
    await click('Delete alice');

    await click('Delete', dialog());

    expect(screen.getByText('Not allowed')).toBeTruthy();
  });

  it('keeps showing why a deletion failed when the list reloads', async () => {
    vi.mocked(api.delete).mockRejectedValue(new ApiError('Not allowed', 403, null, null));
    // Only the repeating reload is faked, so that the other waits in this test stay real.
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] });
    await show();
    await click('Delete alice');
    await click('Delete', dialog());

    act(() => vi.advanceTimersByTime(15_000));
    await flush();

    expect(screen.getByText('Not allowed')).toBeTruthy();
  });

  it('clears the message of a failed deletion when the next one is tried', async () => {
    vi.mocked(api.delete).mockRejectedValueOnce(new ApiError('Not allowed', 403, null, null));
    await show();
    await click('Delete alice');
    await click('Delete', dialog());

    await click('Delete dave');
    await click('Delete', dialog());

    expect(screen.queryByText('Not allowed')).toBeNull();
  });
});

describe('Users page: default texts', () => {
  const never = () => new Promise<never>(() => {});

  it('names the columns and the row controls', async () => {
    await show();

    for (const name of ['Username', 'Applications', 'Role', 'Status', 'Actions']) {
      expect(screen.getByRole('columnheader', { name })).toBeTruthy();
    }
    expect(rowOf('alice').getByRole('button', { name: 'View details' }).title).toBe('View details');
    expect(rowOf('boss').getByRole('button', { name: 'Edit boss' }).title).toBe(
      'Can edit assignments only (cannot delete self)',
    );
    expect(rowOf('boss').getByRole('button', { name: 'Delete boss' }).title).toBe('Cannot delete your own account');
    expect(rowOf('alice').getByRole('button', { name: 'Edit alice' }).textContent).toBe('Edit');
    expect(rowOf('alice').getByRole('button', { name: 'Delete alice' }).textContent).toBe('Delete');
  });

  it('says that it is loading', () => {
    vi.mocked(api.get).mockImplementation(never);
    viewer = { id: 'me', role: 'SYS_ADMIN' };
    render(<UsersPage />);

    expect(screen.getByText('Loading…')).toBeTruthy();
  });

  it('labels the new-user dialog and says that it is creating', async () => {
    vi.mocked(api.post).mockImplementation(never);
    await show();
    await click('+ Add User');

    for (const name of ['New User', 'Full name', 'Username', 'Email', 'Phone number', 'Role']) {
      expect(dialog().getByText(name)).toBeTruthy();
    }
    fillNewUser();
    await click('Create User', dialog());
    expect(dialog().getByRole('button', { name: /Creating…/ })).toBeTruthy();
  });

  it('labels the edit dialog and its applications, and says that it is saving', async () => {
    vi.mocked(api.put).mockImplementation(never);
    await show();
    await click('Edit alice');

    for (const name of [
      'Edit "alice"',
      'Full name',
      'Username',
      'Email',
      'Phone number (optional — for SMS alerts)',
      'Role',
      'Assigned Applications',
      'Click an application to assign it, click again to remove it.',
    ]) {
      expect(dialog().getByText(name)).toBeTruthy();
    }
    expect(dialog().getByRole('button', { name: 'Cancel' })).toBeTruthy();
    await click('Save', dialog());
    expect(dialog().getByRole('button', { name: /Saving…/ })).toBeTruthy();
  });

  it('says when there are no applications to assign', async () => {
    vi.mocked(api.get).mockImplementation((path: string) =>
      Promise.resolve((path.includes('applications') ? [] : users) as never),
    );
    await show();
    await click('Edit alice');

    expect(dialog().getByText('No applications available.')).toBeTruthy();
  });

  it('labels the details of an account', async () => {
    users = [account('u9', 'erin', 'USER', { full_name: null, email: null })];
    await show();
    await click('View details');

    const terms = dialog()
      .getAllByRole('term')
      .map((term) => term.textContent);
    expect(terms).toEqual(['Full name', 'Username', 'Email', 'Phone', 'Role', 'Status', 'Created', 'Applications']);
    expect(dialog().getByText('Not set')).toBeTruthy();
    expect(dialog().getByText('none')).toBeTruthy();
    expect(dialog().getByText('None assigned')).toBeTruthy();
    expect(dialog().getAllByRole('button', { name: 'Close' })).toHaveLength(2);
  });

  it('warns that the temporary password is shown once', async () => {
    await show();
    await click('+ Add User');
    fillNewUser();
    await click('Create User', dialog());

    expect(
      screen.getByText('Temporary password (shown once — deliver this out-of-band; it cannot be retrieved again):'),
    ).toBeTruthy();
  });
});

describe('Users page: renamed texts', () => {
  const list = {
    'userList.button.add': 'Invite',
    'userList.column.username': 'Login',
    'userList.column.applications': 'Apps',
    'userList.column.role': 'Kind',
    'userList.column.status': 'State',
    'userList.column.actions': 'Do',
    'userList.you': '(me)',
    'userList.applications.all': 'Every app',
    'userList.applications.none': 'No apps',
    'userList.button.view': 'Show account',
    'userList.button.edit': 'Change',
    'userList.button.edit.label': 'Change {name}',
    'userList.button.delete': 'Remove',
    'userList.button.delete.label': 'Remove {name}',
  };
  const form = {
    'userForm.title.new': 'Fresh account',
    'userForm.title.edit': 'Changing {name}',
    'userForm.label.fullName': 'Real name',
    'userForm.label.username': 'Login name',
    'userForm.label.email': 'Mail',
    'userForm.label.phone': 'Mobile',
    'userForm.label.phoneOptional': 'Mobile if any',
    'userForm.label.role': 'Kind of account',
    'userForm.button.creating': 'Making',
    'userForm.button.create': 'Make account',
    'userForm.button.saving': 'Storing',
    'userForm.button.save': 'Store',
    'userForm.button.cancel': 'Abort',
    'userForm.applications.title': 'Their apps',
    'userForm.applications.none': 'Nothing to assign.',
    'userForm.applications.hint': 'Press to toggle.',
  };

  async function openNew(role = 'SYS_ADMIN') {
    await show(role, { ...list, ...form });
    await click('+ Invite');
  }
  const create = () => click('Make account', dialog());
  function fill() {
    type(/^Real name/, '  New Person ');
    type(/^Login name/, ' newbie ');
    type(/^Mail/, ' new@example.com ');
    type(/^Mobile/, '71-2345678abc9');
  }

  it('renames the loading and empty texts', async () => {
    users = [];
    await show('SYS_ADMIN', { 'userList.none': 'Nobody here.' });
    expect(screen.getByText('Nobody here.')).toBeTruthy();
    cleanup();

    vi.mocked(api.get).mockImplementation(() => new Promise<never>(() => {}));
    await show('SYS_ADMIN', { 'userList.loading': 'Fetching' });
    expect(screen.getByText('Fetching')).toBeTruthy();
  });

  it('renames the list and opens the right dialog for the right account', async () => {
    await show('SYS_ADMIN', list);

    for (const name of ['Login', 'Apps', 'Kind', 'State', 'Do']) {
      expect(screen.getByRole('columnheader', { name })).toBeTruthy();
    }
    expect(rowOf('boss').getByText('(me)')).toBeTruthy();
    expect(rowOf('carol').getByText('Every app')).toBeTruthy();
    expect(rowOf('dave').getByText('No apps')).toBeTruthy();
    expect(rowOf('boss').getByText('Sys.Admin')).toBeTruthy();
    expect(rowOf('carol').getByText('Must change password')).toBeTruthy();

    const view = rowOf('dave').getByRole('button', { name: 'Show account' });
    expect(view.title).toBe('Show account');
    fireEvent.click(view);
    await flush();
    expect(dialog().getByText('dave Full')).toBeTruthy();
  });

  it('keeps the rules on the renamed row buttons', async () => {
    await show('SYS_ADMIN', list);

    const mine = rowOf('boss').getByRole<HTMLButtonElement>('button', { name: 'Remove boss' });
    expect(mine.disabled).toBe(true);
    expect(mine.title).toBe('Cannot delete your own account');
    expect(rowOf('boss').getByRole('button', { name: 'Change boss' }).title).toBe(
      'Can edit assignments only (cannot delete self)',
    );
    expect(rowOf('alice').getByRole('button', { name: 'Change alice' }).textContent).toBe('Change');
    expect(rowOf('alice').getByRole('button', { name: 'Remove alice' }).textContent).toBe('Remove');
    await click('Change alice');
    expect(dialog().getByText('Edit "alice"')).toBeTruthy();
  });

  it('offers an Admin no renamed buttons for Admin accounts', async () => {
    await show('ADMIN', list);

    expect(rowOf('carol').queryByRole('button', { name: /Change|Remove/ })).toBeNull();
    expect(rowOf('boss').queryByRole('button', { name: /Change|Remove/ })).toBeNull();
  });

  it('shows the default when the spoken name loses its placeholder', async () => {
    await show('SYS_ADMIN', { 'userList.button.edit.label': 'Change' });

    expect(rowOf('alice').getByRole('button', { name: 'Edit alice' })).toBeTruthy();
  });

  it('leaves the delete dialog as it is', async () => {
    await show('SYS_ADMIN', { ...list, ...form });

    await click('Remove alice');

    expect(dialog().getByText('Delete user?')).toBeTruthy();
    expect(dialog().getByRole('button', { name: 'Cancel' })).toBeTruthy();
    expect(api.delete).not.toHaveBeenCalled();
    await click('Delete', dialog());
    expect(api.delete).toHaveBeenCalledWith('/users/u1');
  });

  it('creates an account with the same body', async () => {
    await openNew();
    expect(dialog().getByText('Fresh account')).toBeTruthy();
    expect(
      dialog()
        .getAllByRole<HTMLOptionElement>('option')
        .map((o) => [o.value, o.textContent]),
    ).toEqual([
      ['USER', 'User'],
      ['ADMIN', 'Admin'],
      ['SYS_ADMIN', 'Sys.Admin'],
    ]);
    fill();

    await create();

    expect(api.post).toHaveBeenCalledWith('/users', {
      username: 'newbie',
      fullName: 'New Person',
      role: 'USER',
      email: 'new@example.com',
      phoneNumber: '8801712345678',
      assignedApplicationIds: [],
    });
  });

  it('still creates Admins at their own address, and says that it is creating', async () => {
    vi.mocked(api.post).mockImplementation(() => new Promise<never>(() => {}));
    await openNew();
    fill();
    type(/^Kind of account/, 'ADMIN');

    await create();

    expect(vi.mocked(api.post).mock.calls[0]![0]).toBe('/users/create-admin');
    expect(dialog().getByRole('button', { name: /Making/ })).toBeTruthy();
  });

  it('keeps the validation messages and permission hints', async () => {
    await openNew('ADMIN');
    expect(dialog().getByText('Only Sys.Admin can create Admin accounts.')).toBeTruthy();

    await create();

    for (const message of [
      'Full name is required.',
      'Username is required.',
      'Email is required.',
      'Phone number is required — exactly 9 digits after 8801.',
    ]) {
      expect(dialog().getByText(message)).toBeTruthy();
    }
    await click('Close', dialog());
    await click('Change alice');
    expect(dialog().getByText('Only Sys.Admin can change roles to/from Admin or Sys.Admin.')).toBeTruthy();
    type(/^Login name/, ' ');
    await click('Store', dialog());
    expect(dialog().getByText('Username is required.')).toBeTruthy();
    expect(api.put).not.toHaveBeenCalled();
  });

  it('saves an account with the same body', async () => {
    await show('SYS_ADMIN', { ...list, ...form });
    await click('Change alice');
    for (const name of [
      'Changing alice',
      'Real name',
      'Login name',
      'Mail',
      'Mobile if any',
      'Kind of account',
      'Their apps',
      'Press to toggle.',
    ]) {
      expect(dialog().getByText(name)).toBeTruthy();
    }
    expect(dialog().getByRole('button', { name: 'Abort' })).toBeTruthy();
    fireEvent.click(dialog().getByRole('checkbox', { name: 'Billing' }));
    fireEvent.click(dialog().getByRole('checkbox', { name: 'Orders' }));

    await click('Store', dialog());

    expect(api.put).toHaveBeenCalledWith('/users/u1', {
      username: 'alice',
      fullName: 'alice Full',
      email: 'alice@example.com',
      phoneNumber: '8801712345678',
      role: 'USER',
      assignedApplicationIds: [99, 2],
    });
  });

  it('says that it is saving, and cancels, in the new words', async () => {
    vi.mocked(api.put).mockImplementation(() => new Promise<never>(() => {}));
    await show('SYS_ADMIN', { ...list, ...form });
    await click('Change alice');
    await click('Store', dialog());
    expect(dialog().getByRole('button', { name: /Storing/ })).toBeTruthy();

    await click('Abort', dialog());

    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('renames the text for no applications', async () => {
    vi.mocked(api.get).mockImplementation((path: string) =>
      Promise.resolve((path.includes('applications') ? [] : users) as never),
    );
    await show('SYS_ADMIN', { ...list, ...form });
    await click('Change alice');

    expect(dialog().getByText('Nothing to assign.')).toBeTruthy();
  });

  it('renames the details labels around the same values', async () => {
    users = [account('u9', 'erin', 'USER', { full_name: null, email: null })];
    await show('SYS_ADMIN', {
      ...list,
      'userDetails.title': 'About',
      'userDetails.label.fullName': 'Real name',
      'userDetails.notSet': 'Blank',
      'userDetails.label.username': 'Login',
      'userDetails.label.email': 'Mail',
      'userDetails.none': 'nothing',
      'userDetails.label.phone': 'Mobile',
      'userDetails.label.role': 'Kind',
      'userDetails.label.status': 'State',
      'userDetails.label.created': 'Since',
      'userDetails.label.applications': 'Apps',
      'userDetails.button.close': 'Done',
    });
    expect(rowOf('erin').getByText('No apps')).toBeTruthy();
    await click('Show account');

    expect(dialog().getByText('About')).toBeTruthy();
    expect(
      dialog()
        .getAllByRole('term')
        .map((term) => term.textContent),
    ).toEqual(['Real name', 'Login', 'Mail', 'Mobile', 'Kind', 'State', 'Since', 'Apps']);
    const values = dialog()
      .getAllByRole('definition')
      .map((value) => value.textContent);
    expect(values.slice(0, 5)).toEqual(['Blank', 'erin', 'nothing', '8801712345678', 'User']);
    expect(values[7]).toBe('No apps');

    await click('Done', dialog());
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('renames the password card, and copies only the password', async () => {
    const writeText = vi.fn(() => Promise.resolve());
    Object.assign(navigator, { clipboard: { writeText } });
    await show('SYS_ADMIN', {
      'userCreated.title': 'Made {name}',
      'userCreated.button.copied': 'Taken',
      'userCreated.button.copy': 'Take it',
      'userCreated.button.dismiss': 'Hide card',
    });
    await click('+ Add User');
    fillNewUser();
    await click('Create User', dialog());
    expect(screen.getByText('Made newbie')).toBeTruthy();
    expect(
      screen.getByText('Temporary password (shown once — deliver this out-of-band; it cannot be retrieved again):'),
    ).toBeTruthy();

    await click('Take it');

    expect(writeText).toHaveBeenCalledWith('tmp-secret');
    expect(screen.getByRole('button', { name: 'Taken' })).toBeTruthy();
    await click('Hide card');
    expect(screen.queryByText('tmp-secret')).toBeNull();
  });

  it('keeps the message for a failed copy', async () => {
    Object.assign(navigator, { clipboard: { writeText: vi.fn(() => Promise.reject(new Error('blocked'))) } });
    document.execCommand = vi.fn(() => false);
    await show('SYS_ADMIN', { 'userCreated.button.copy': 'Take it' });
    await click('+ Add User');
    fillNewUser();
    await click('Create User', dialog());

    await click('Take it');

    expect(screen.getByText('Could not copy. Select the password above and copy it by hand.')).toBeTruthy();
  });

  it('asks the server for nothing more', async () => {
    await show();
    const plain = vi.mocked(api.get).mock.calls.map(([path]) => path);
    cleanup();
    vi.mocked(api.get).mockClear();

    await show('SYS_ADMIN', { ...list, ...form });

    expect(vi.mocked(api.get).mock.calls.map(([path]) => path)).toEqual(plain);
  });
});
