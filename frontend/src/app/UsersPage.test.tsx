// What the Users page shows and what it sends to the server.
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { UsersPage } from '@/app/UsersPage';
import { ApiError, api } from '@/api/client';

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

async function show(role = 'SYS_ADMIN') {
  viewer = { id: 'me', role };
  render(<UsersPage />);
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
