import { afterEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';

import { ForgotPasswordPage, FORGOT_PASSWORD_MESSAGE } from './ForgotPasswordPage';
import { LoginPage } from './LoginPage';
import { ThemeProvider } from '@/lib/theme';
import { UiTextContext } from '@/lib/uiTextContext';
import type { UiOverrides } from '@/lib/uiText';

vi.mock('@/auth/AuthContext', () => ({
  useAuth: () => ({ setUser: vi.fn(), setStatus: vi.fn() }),
}));

function wrap(ui: JSX.Element, overrides: UiOverrides = {}) {
  return render(
    <UiTextContext.Provider value={overrides}>
      <ThemeProvider>
        <MemoryRouter>{ui}</MemoryRouter>
      </ThemeProvider>
    </UiTextContext.Provider>,
  );
}

describe('forgot password', () => {
  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
  });

  it('shows the default texts, also while sending', () => {
    vi.spyOn(globalThis, 'fetch').mockReturnValue(new Promise(() => {}));
    wrap(<ForgotPasswordPage />);
    expect(screen.getByRole('heading', { name: 'Forgot password' })).toBeTruthy();
    expect(screen.getByText('Enter your username or email and we will send a reset link.')).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Back to sign in' }).getAttribute('href')).toBe('/login');

    fireEvent.change(screen.getByLabelText('Username or email'), { target: { value: 'ops' } });
    fireEvent.click(screen.getByRole('button', { name: 'Send reset link' }));

    expect(screen.getByRole('button', { name: 'Sending…' })).toBeTruthy();
  });

  it('login has Forgot password link', () => {
    wrap(<LoginPage />);
    expect(screen.getByRole('link', { name: 'Forgot password?' }).getAttribute('href')).toBe(
      '/forgot-password',
    );
  });

  it('forgot submits and shows the fixed message whatever the answer', async () => {
    const spy = vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('network'));
    wrap(<ForgotPasswordPage />);
    fireEvent.change(screen.getByLabelText('Username or email'), { target: { value: 'ops' } });
    fireEvent.click(screen.getByRole('button', { name: 'Send reset link' }));

    expect(await screen.findByText(FORGOT_PASSWORD_MESSAGE)).toBeTruthy();
    const [url, init] = spy.mock.calls[0] as [string, RequestInit];
    expect(url).toContain('/auth/forgot-password');
    expect(JSON.parse(init.body as string)).toEqual({ usernameOrEmail: 'ops' });
    expect((init.headers as Record<string, string>)['X-WATCHTOWER-CSRF']).toBe('1');
  });

  it('forgot shows the rate-limit text on 429', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response(JSON.stringify({ code: 'RATE_LIMITED', detail: 'Too many requests.' }), {
        status: 429,
        headers: { 'Content-Type': 'application/json' },
      }),
    );
    wrap(<ForgotPasswordPage />);
    fireEvent.change(screen.getByLabelText('Username or email'), { target: { value: 'ops' } });
    fireEvent.click(screen.getByRole('button', { name: 'Send reset link' }));

    expect(await screen.findByText('Too many requests. Wait a minute and try again.')).toBeTruthy();
  });
});

describe('forgot password, renamed', () => {
  const RENAMED: UiOverrides = {
    'forgotPassword.title': 'Lost password',
    'forgotPassword.intro': 'Tell us who you are.',
    'forgotPassword.label.usernameOrEmail': 'Who are you?',
    'forgotPassword.button.sending': 'Posting…',
    'forgotPassword.button.send': 'Post link',
    'forgotPassword.link.back': 'Return',
  };
  const send = (value: string) => {
    fireEvent.change(screen.getByLabelText('Who are you?'), { target: { value } });
    fireEvent.click(screen.getByRole('button', { name: 'Post link' }));
  };

  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
  });

  it.each([
    ['a success', () => Promise.resolve(new Response(null, { status: 204 }))],
    ['a failure', () => Promise.reject(new TypeError('network'))],
  ])('sends the same body and shows the fixed message after %s', async (_name, answer) => {
    const spy = vi.spyOn(globalThis, 'fetch').mockImplementation(answer);
    wrap(<ForgotPasswordPage />, RENAMED);
    expect(screen.getByRole('heading', { name: 'Lost password' })).toBeTruthy();
    expect(screen.getByText('Tell us who you are.')).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Return' }).getAttribute('href')).toBe('/login');

    send(' ops ');

    expect((await screen.findByRole('status')).textContent).toBe(FORGOT_PASSWORD_MESSAGE);
    const [, init] = spy.mock.calls[0] as [string, RequestInit];
    expect(JSON.parse(init.body as string)).toEqual({ usernameOrEmail: 'ops' });
  });

  it('keeps the empty-field and rate-limit messages', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(null, { status: 429 }));
    wrap(<ForgotPasswordPage />, RENAMED);

    send('  ');
    expect(screen.getByRole('alert').textContent).toBe('Enter your username or email.');

    send('ops');
    expect(await screen.findByText('Too many requests. Wait a minute and try again.')).toBeTruthy();
  });

  it('shows the renamed text while sending', () => {
    vi.spyOn(globalThis, 'fetch').mockReturnValue(new Promise(() => {}));
    wrap(<ForgotPasswordPage />, RENAMED);

    send('ops');

    expect(screen.getByRole('button', { name: 'Posting…' })).toBeTruthy();
  });
});
