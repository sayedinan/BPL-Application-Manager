import { afterEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';

import { ForgotPasswordPage, FORGOT_PASSWORD_MESSAGE } from './ForgotPasswordPage';
import { LoginPage } from './LoginPage';
import { ThemeProvider } from '@/lib/theme';

vi.mock('@/auth/AuthContext', () => ({
  useAuth: () => ({ setUser: vi.fn(), setStatus: vi.fn() }),
}));

function wrap(ui: JSX.Element) {
  return render(
    <ThemeProvider>
      <MemoryRouter>{ui}</MemoryRouter>
    </ThemeProvider>,
  );
}

describe('forgot password', () => {
  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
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
