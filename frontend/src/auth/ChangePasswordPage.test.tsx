// The password change page: the checks it makes before sending, and what it sends.
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { RealChangePasswordPage } from './ChangePasswordPage';
import { ThemeProvider } from '@/lib/theme';
import { ApiError, api } from '@/api/client';

vi.mock('@/api/client', () => {
  class FakeApiError extends Error {
    constructor(
      message: string,
      public status: number,
      public code: string | null,
    ) {
      super(message);
    }
  }
  return { ApiError: FakeApiError, api: { post: vi.fn() } };
});

let user: { username: string; mustChangePassword: boolean } | null;
const setUser = vi.fn();
vi.mock('@/auth/AuthContext', () => ({ useAuth: () => ({ user, setUser }) }));

const failure = (message: string, code: string | null = null) =>
  new (ApiError as unknown as new (m: string, s: number, c: string | null) => Error)(message, 400, code);

const flush = () =>
  act(async () => {
    await new Promise((r) => setTimeout(r, 0));
  });
const type = (label: string, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } });
const submit = async () => {
  fireEvent.click(screen.getByRole('button', { name: /Save new password|Saving/ }));
  await flush();
};
const alert = () => screen.queryByRole('alert')?.textContent;

function fill(oldPassword = 'Old-Password-1!', newPassword = 'New-Password-2@', confirm = newPassword) {
  type('Current password', oldPassword);
  type('New password', newPassword);
  type('Confirm new password', confirm);
}

function show() {
  render(
    <ThemeProvider>
      <MemoryRouter initialEntries={['/change-password']}>
        <Routes>
          <Route path="/change-password" element={<RealChangePasswordPage />} />
          <Route path="/" element={<p>home page</p>} />
        </Routes>
      </MemoryRouter>
    </ThemeProvider>,
  );
}

beforeEach(() => {
  user = { username: 'alice', mustChangePassword: true };
  vi.mocked(api.post).mockResolvedValue({ id: '1', username: 'alice', role: 'USER', mustChangePassword: false });
});
afterEach(() => {
  cleanup();
  vi.resetAllMocks();
  setUser.mockClear();
});

describe('Change password page', () => {
  it('says why it is shown', () => {
    show();
    expect(screen.getByText('You must set a new password before continuing.')).toBeTruthy();
    cleanup();

    user = { username: 'alice', mustChangePassword: false };
    show();

    expect(screen.getByText('Enter your current password, then choose a new one.')).toBeTruthy();
  });

  it.each([
    ['too short', 'Ab1!', 'New password must be at least 8 characters.'],
    ['one character short', 'Abcd12!', 'New password must be at least 8 characters.'],
    [
      'without a symbol',
      'Abcdefg12',
      'New password must include an uppercase letter, a lowercase letter, a number, and a symbol.',
    ],
    [
      'without a capital',
      'abcdefg1!',
      'New password must include an uppercase letter, a lowercase letter, a number, and a symbol.',
    ],
  ])('refuses a password %s', async (_name, password, message) => {
    show();
    fill('Old-Password-1!', password);

    await submit();

    expect(alert()).toBe(message);
    expect(api.post).not.toHaveBeenCalled();
  });

  it('refuses a confirmation that does not match', async () => {
    show();
    fill('Old-Password-1!', 'New-Password-2@', 'New-Password-3@');

    await submit();

    expect(alert()).toBe('New password and confirmation do not match.');
  });

  it('refuses the same password again', async () => {
    show();
    fill('Same-Password-1!', 'Same-Password-1!');

    await submit();

    expect(alert()).toBe('New password must differ from the current password.');
    expect(api.post).not.toHaveBeenCalled();
  });

  it('sends the change, clears the forced-change flag and goes to the Dashboard', async () => {
    show();
    fill();

    await submit();

    expect(api.post).toHaveBeenCalledWith(
      '/auth/change-password',
      { username: 'alice', oldPassword: 'Old-Password-1!', newPassword: 'New-Password-2@' },
      { skipAuthRedirect: true },
    );
    expect(setUser).toHaveBeenCalledWith({ username: 'alice', mustChangePassword: false });
    expect(screen.getByText('home page')).toBeTruthy();
  });

  it('says when the current password is wrong', async () => {
    vi.mocked(api.post).mockRejectedValue(failure('Invalid credentials', 'INVALID_CREDENTIALS'));
    show();
    fill();

    await submit();

    expect(alert()).toBe('Current password is incorrect.');
    expect(setUser).not.toHaveBeenCalled();
  });

  it('shows another server message, or a general one', async () => {
    vi.mocked(api.post).mockRejectedValueOnce(failure('New password must not contain your username'));
    show();
    fill();
    await submit();
    expect(alert()).toBe('New password must not contain your username');

    vi.mocked(api.post).mockRejectedValueOnce(new Error('network'));
    await submit();

    expect(alert()).toBe('Something went wrong. Please try again.');
  });

  it('needs to know who is signed in', async () => {
    user = null;
    show();
    fill();

    await submit();

    expect(alert()).toBe('Your session could not be verified. Please sign in again.');
  });
});
