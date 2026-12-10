import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';

import { ResetPasswordPage } from './ResetPasswordPage';
import { LoginPage } from './LoginPage';
import { ThemeProvider } from '@/lib/theme';

vi.mock('@/auth/AuthContext', () => ({
  useAuth: () => ({ setUser: vi.fn(), setStatus: vi.fn() }),
}));

const STRONG = 'Str0ng!Passw0rd';

function wrap() {
  return render(
    <ThemeProvider>
      <MemoryRouter initialEntries={['/reset-password']}>
        <Routes>
          <Route path="/reset-password" element={<ResetPasswordPage />} />
          <Route path="/login" element={<LoginPage />} />
        </Routes>
      </MemoryRouter>
    </ThemeProvider>,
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
