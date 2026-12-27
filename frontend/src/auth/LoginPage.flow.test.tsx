// The sign-in page: what it checks, sends and does next.
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { LoginPage } from './LoginPage';
import { ThemeProvider } from '@/lib/theme';
import { ApiError, apiFetch } from '@/api/client';
import { UiTextContext } from '@/lib/uiTextContext';
import type { UiOverrides } from '@/lib/uiText';

vi.mock('@/api/client', () => {
  class FakeApiError extends Error {
    constructor(
      message: string,
      public status: number,
    ) {
      super(message);
    }
  }
  return { ApiError: FakeApiError, apiFetch: vi.fn() };
});
const setUser = vi.fn();
const setStatus = vi.fn();
vi.mock('@/auth/AuthContext', () => ({ useAuth: () => ({ setUser, setStatus }) }));

const ME = { id: '1', username: 'ops', role: 'ADMIN', mustChangePassword: false, assignedApplicationIds: [] };

const flush = () =>
  act(async () => {
    await new Promise((r) => setTimeout(r, 0));
  });
const type = (label: string, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } });
const signIn = async () => {
  fireEvent.click(screen.getByRole('button', { name: /Sign in$|Signing in/ }));
  await flush();
};

function show(overrides: UiOverrides = {}) {
  render(
    <UiTextContext.Provider value={overrides}>
      <ThemeProvider>
        <MemoryRouter initialEntries={['/login']}>
          <Routes>
            <Route path="/login" element={<LoginPage />} />
            <Route path="/" element={<p>home page</p>} />
            <Route path="/change-password" element={<p>change password page</p>} />
          </Routes>
        </MemoryRouter>
      </ThemeProvider>
    </UiTextContext.Provider>,
  );
}

beforeEach(() => {
  vi.mocked(apiFetch).mockImplementation((path: string) =>
    Promise.resolve((path === '/auth/me' ? ME : { ...ME, mustChangePassword: false }) as never),
  );
});
afterEach(() => {
  cleanup();
  vi.resetAllMocks();
  setUser.mockClear();
  setStatus.mockClear();
});

describe('Sign-in page', () => {
  it('shows the default texts', () => {
    show();

    expect(screen.getByRole('heading', { name: 'Sign in to Watchtower' })).toBeTruthy();
    expect(screen.getByText('Use your account username and password.')).toBeTruthy();
    expect(screen.getByLabelText('Username').id).toBe('username');
    expect(screen.getByLabelText('Password').id).toBe('password');
    expect((screen.getByLabelText('Remember me') as HTMLInputElement).type).toBe('checkbox');
    expect(screen.getByRole('button', { name: 'Sign in' })).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Forgot password?' }).getAttribute('href')).toBe('/forgot-password');
  });

  it('needs a username and a password', async () => {
    show();

    await signIn();
    type('Username', '   ');
    type('Password', 'x');
    await signIn();

    expect(screen.getByRole('alert').textContent).toBe('Username and password are required.');
    expect(apiFetch).not.toHaveBeenCalled();
  });

  it('sends the trimmed name with remember-me, then loads who is signed in', async () => {
    show();
    type('Username', '  ops ');
    type('Password', 'secret');
    fireEvent.click(screen.getByLabelText('Remember me'));

    await signIn();

    expect(apiFetch).toHaveBeenNthCalledWith(1, '/auth/login', {
      method: 'POST',
      body: { username: 'ops', password: 'secret', rememberMe: true },
      skipAuthRedirect: true,
    });
    expect(apiFetch).toHaveBeenNthCalledWith(2, '/auth/me');
    expect(setUser).toHaveBeenCalledWith(ME);
    expect(setStatus).toHaveBeenCalledWith('authenticated');
    expect(screen.getByText('home page')).toBeTruthy();
  });

  it('goes to the password change when the server asks for it', async () => {
    vi.mocked(apiFetch).mockImplementation((path: string) =>
      Promise.resolve((path === '/auth/me' ? ME : { ...ME, mustChangePassword: true }) as never),
    );
    show();
    type('Username', 'ops');
    type('Password', 'secret');

    await signIn();

    expect(screen.getByText('change password page')).toBeTruthy();
  });

  it.each([
    [401, 'Incorrect username or password.'],
    [429, 'Too many sign-in attempts. Please wait a few minutes and try again.'],
    [500, 'Something went wrong. Please try again.'],
  ])('shows the answer for a %i', async (status, message) => {
    vi.mocked(apiFetch).mockRejectedValue(
      new (ApiError as unknown as new (m: string, s: number) => Error)('x', status),
    );
    show();
    type('Username', 'ops');
    type('Password', 'secret');

    await signIn();

    expect(screen.getByRole('alert').textContent).toBe(message);
    expect(setUser).not.toHaveBeenCalled();
  });

  it('locks the form while signing in', async () => {
    vi.mocked(apiFetch).mockReturnValue(new Promise(() => {}));
    show();
    type('Username', 'ops');
    type('Password', 'secret');

    await signIn();

    expect((screen.getByLabelText('Username') as HTMLInputElement).disabled).toBe(true);
    expect(screen.getByRole('button', { name: 'Signing in…' })).toBeTruthy();
  });
});

describe('Sign-in page, renamed', () => {
  const RENAMED: UiOverrides = {
    'signIn.title': 'Welcome',
    'signIn.intro': 'Who are you?',
    'signIn.label.username': 'Login name',
    'signIn.label.password': 'Secret word',
    'signIn.label.rememberMe': 'Stay signed in',
    'signIn.button.signingIn': 'Checking…',
    'signIn.button.signIn': 'Enter',
    'signIn.link.forgotPassword': 'Lost it?',
  };
  const enter = async () => {
    fireEvent.click(screen.getByRole('button', { name: 'Enter' }));
    await flush();
  };
  const fill = () => {
    type('Login name', '  ops ');
    type('Secret word', 'secret');
  };

  it('sends the same two requests in the same order', async () => {
    show(RENAMED);
    expect(screen.getByRole('heading', { name: 'Welcome' })).toBeTruthy();
    expect(screen.getByText('Who are you?')).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Lost it?' }).getAttribute('href')).toBe('/forgot-password');
    fill();
    fireEvent.click(screen.getByLabelText('Stay signed in'));

    await enter();

    expect(vi.mocked(apiFetch).mock.calls).toEqual([
      [
        '/auth/login',
        { method: 'POST', body: { username: 'ops', password: 'secret', rememberMe: true }, skipAuthRedirect: true },
      ],
      ['/auth/me'],
    ]);
    expect(screen.getByText('home page')).toBeTruthy();
  });

  it('keeps the message for an empty form', async () => {
    show(RENAMED);

    await enter();

    expect(screen.getByRole('alert').textContent).toBe('Username and password are required.');
  });

  it.each([
    [401, 'Incorrect username or password.'],
    [429, 'Too many sign-in attempts. Please wait a few minutes and try again.'],
    [500, 'Something went wrong. Please try again.'],
  ])('keeps the message for a %i', async (status, message) => {
    vi.mocked(apiFetch).mockRejectedValue(
      new (ApiError as unknown as new (m: string, s: number) => Error)('x', status),
    );
    show(RENAMED);
    fill();

    await enter();

    expect(screen.getByRole('alert').textContent).toBe(message);
  });

  it('shows the renamed text while signing in', async () => {
    vi.mocked(apiFetch).mockReturnValue(new Promise(() => {}));
    show(RENAMED);
    fill();

    await enter();

    expect(screen.getByRole('button', { name: 'Checking…' })).toBeTruthy();
  });
});
