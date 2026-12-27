import { StrictMode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, type RenderOptions } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';

import { ResetPasswordPage } from './ResetPasswordPage';
import { LoginPage } from './LoginPage';
import { ThemeProvider } from '@/lib/theme';
import { UiTextContext } from '@/lib/uiTextContext';
import type { UiOverrides } from '@/lib/uiText';

vi.mock('@/auth/AuthContext', () => ({
  useAuth: () => ({ setUser: vi.fn(), setStatus: vi.fn() }),
}));

const STRONG = 'Str0ng!Passw0rd';

function wrap(overrides: UiOverrides = {}, options?: RenderOptions) {
  return render(
    <UiTextContext.Provider value={overrides}>
      <ThemeProvider>
        <MemoryRouter initialEntries={['/reset-password']}>
          <Routes>
            <Route path="/reset-password" element={<ResetPasswordPage />} />
            <Route path="/login" element={<LoginPage />} />
          </Routes>
        </MemoryRouter>
      </ThemeProvider>
    </UiTextContext.Provider>,
    options,
  );
}

function fill(pw: string, confirm: string) {
  fireEvent.change(screen.getByLabelText('New password'), { target: { value: pw } });
  fireEvent.change(screen.getByLabelText('Confirm new password'), { target: { value: confirm } });
  fireEvent.click(screen.getByRole('button', { name: 'Set new password' }));
}

describe('reset password', () => {
  beforeEach(() => {
    window.location.hash = '#token=abc123';
  });
  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
    window.history.replaceState(null, '', '/');
  });

  it('shows the default texts, also while saving', () => {
    vi.spyOn(globalThis, 'fetch').mockReturnValue(new Promise(() => {}));
    wrap();
    expect(screen.getByRole('heading', { name: 'Reset password' })).toBeTruthy();
    expect(screen.getByText('Choose a new password for your account.')).toBeTruthy();

    fill(STRONG, STRONG);

    expect(screen.getByRole('button', { name: 'Saving…' })).toBeTruthy();
  });

  it('shows the default title and link without a token', () => {
    window.history.replaceState(null, '', '/reset-password');
    wrap();
    expect(screen.getByRole('heading', { name: 'Reset password' })).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Request a new link' }).getAttribute('href')).toBe('/forgot-password');
  });

  it('reset reads token from hash and removes it from the URL', async () => {
    const spy = vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(null, { status: 204 }));
    wrap();
    expect(window.location.hash).toBe('');
    fill(STRONG, STRONG);
    await screen.findByText('Password changed. Sign in with your new password.');
    const [url, init] = spy.mock.calls[0] as [string, RequestInit];
    expect(url).toContain('/auth/reset-password');
    expect(JSON.parse(init.body as string)).toEqual({ token: 'abc123', newPassword: STRONG });
    expect((init.headers as Record<string, string>)['X-WATCHTOWER-CSRF']).toBe('1');
  });

  it('reset keeps the history state when removing the token from the URL', () => {
    window.history.replaceState({ idx: 7 }, '', '/reset-password#token=abc123');
    wrap();
    expect(window.location.hash).toBe('');
    expect(window.history.state).toEqual({ idx: 7 });
  });

  it('reset keeps the token in StrictMode, which runs the initialiser twice', async () => {
    const spy = vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(null, { status: 204 }));
    window.history.replaceState({ idx: 7 }, '', '/reset-password#token=abc123');
    const length = window.history.length;

    wrap({}, { wrapper: StrictMode });

    expect(screen.queryByText(/This link is invalid/)).toBeNull();
    expect(screen.getByLabelText('New password')).toBeTruthy();
    expect(window.location.hash).toBe('');
    expect(window.history.state).toEqual({ idx: 7 });
    expect(window.history.length).toBe(length);

    fill(STRONG, STRONG);
    await screen.findByText('Password changed. Sign in with your new password.');
    const [, init] = spy.mock.calls[0] as [string, RequestInit];
    expect(JSON.parse(init.body as string)).toEqual({ token: 'abc123', newPassword: STRONG });
  });

  it('reset mismatched confirm shows error, no request', () => {
    const spy = vi.spyOn(globalThis, 'fetch');
    wrap();
    fill(STRONG, STRONG + 'x');
    expect(screen.getByRole('alert').textContent).toContain('do not match');
    expect(spy).not.toHaveBeenCalled();
  });

  it('reset 400 shows the server message with a link back to /forgot-password', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response(
        JSON.stringify({ code: 'INVALID_RESET_TOKEN', detail: 'This link is invalid or has expired. Request a new one.' }),
        { status: 400, headers: { 'Content-Type': 'application/problem+json' } },
      ),
    );
    wrap();
    fill(STRONG, STRONG);
    expect((await screen.findByRole('alert')).textContent).toContain('This link is invalid or has expired.');
    expect(screen.getByRole('link', { name: 'Request a new link' }).getAttribute('href')).toBe(
      '/forgot-password',
    );
  });

  it('reset success navigates to /login', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(null, { status: 204 }));
    wrap();
    fill(STRONG, STRONG);
    expect(await screen.findByText('Sign in to Watchtower')).toBeTruthy();
    expect(screen.getByText('Password changed. Sign in with your new password.')).toBeTruthy();
  });

  it('reset without token shows "This link is invalid…"', () => {
    window.history.replaceState(null, '', '/reset-password');
    wrap();
    expect(screen.getByText(/This link is invalid/)).toBeTruthy();
    expect(screen.queryByLabelText('New password')).toBeNull();
  });
});

describe('reset password, renamed', () => {
  const RENAMED: UiOverrides = {
    'resetPassword.title': 'New secret',
    'resetPassword.intro': 'Pick one.',
    'resetPassword.label.newPassword': 'Secret',
    'resetPassword.label.confirmPassword': 'Secret again',
    'resetPassword.button.saving': 'Storing…',
    'resetPassword.button.save': 'Store',
    'resetPassword.link.newLink': 'Another link',
  };
  const store = (pw: string, confirm = pw) => {
    fireEvent.change(screen.getByLabelText('Secret'), { target: { value: pw } });
    fireEvent.change(screen.getByLabelText('Secret again'), { target: { value: confirm } });
    fireEvent.click(screen.getByRole('button', { name: 'Store' }));
  };

  beforeEach(() => {
    window.location.hash = '#token=abc123';
  });
  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
    window.history.replaceState(null, '', '/');
  });

  it('sends the same body and leaves the same notice on the sign-in page', async () => {
    const spy = vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(null, { status: 204 }));
    wrap(RENAMED);
    expect(screen.getByRole('heading', { name: 'New secret' })).toBeTruthy();
    expect(screen.getByText('Pick one.')).toBeTruthy();

    store(STRONG);

    expect((await screen.findByRole('status')).textContent).toBe('Password changed. Sign in with your new password.');
    const [, init] = spy.mock.calls[0] as [string, RequestInit];
    expect(JSON.parse(init.body as string)).toEqual({ token: 'abc123', newPassword: STRONG });
  });

  it.each([
    ['Ab1!', 'Ab1!', 'New password must be at least 8 characters.'],
    [
      'Abcdefg12',
      'Abcdefg12',
      'New password must include an uppercase letter, a lowercase letter, a number, and a symbol.',
    ],
    [STRONG, STRONG + 'x', 'New password and confirmation do not match.'],
  ])('keeps the rule message for %s', (pw, confirm, message) => {
    wrap(RENAMED);

    store(pw, confirm);

    expect(screen.getByRole('alert').textContent).toBe(message);
  });

  it('shows the renamed text while saving', () => {
    vi.spyOn(globalThis, 'fetch').mockReturnValue(new Promise(() => {}));
    wrap(RENAMED);

    store(STRONG);

    expect(screen.getByRole('button', { name: 'Storing…' })).toBeTruthy();
  });

  it('keeps the invalid-link sentence without a token', () => {
    window.history.replaceState(null, '', '/reset-password');
    wrap(RENAMED);

    expect(screen.getByRole('heading', { name: 'New secret' })).toBeTruthy();
    expect(screen.getByText('This link is invalid or has expired. Request a new one.')).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Another link' }).getAttribute('href')).toBe('/forgot-password');
  });
});
