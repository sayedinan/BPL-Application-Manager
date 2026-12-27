// When the database overrides are loaded, and that a failure leaves the defaults.
import { act, cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { api } from '@/api/client';
import { UiTextProvider, useUiText } from './uiTextContext';

let auth: { status: string; user: { mustChangePassword: boolean } | null };

vi.mock('@/api/client', () => ({ api: { get: vi.fn() } }));
vi.mock('@/auth/AuthContext', () => ({ useAuth: () => auth }));

function MenuName() {
  const t = useUiText();
  return (
    <>
      <p>{t('menu.auditLog')}</p>
      <p>{t('menu.users')}</p>
    </>
  );
}
const page = () => (
  <UiTextProvider>
    <MenuName />
  </UiTextProvider>
);
const signedIn = { status: 'authenticated', user: { mustChangePassword: false } };

beforeEach(() => {
  auth = signedIn;
  vi.mocked(api.get).mockResolvedValue({ 'menu.auditLog': 'History' });
});
afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});

describe('UiTextProvider', () => {
  it('shows the overrides, loaded once', async () => {
    const { rerender } = render(page());
    await act(async () => {});
    rerender(page());

    expect(screen.getByText('History')).toBeTruthy();
    expect(vi.mocked(api.get).mock.calls).toEqual([['/ui-overrides']]);
  });

  it.each([
    ['before sign-in', { status: 'unauthenticated', user: null }],
    ['while a password change is forced', { status: 'authenticated', user: { mustChangePassword: true } }],
  ])('asks only for the public texts %s, and loads all afterwards', async (_when, before) => {
    auth = before;
    const { rerender } = render(page());
    await act(async () => {});
    expect(vi.mocked(api.get).mock.calls).toEqual([['/public/ui-overrides', { skipAuthRedirect: true }]]);
    expect(screen.getByText('History')).toBeTruthy();

    auth = signedIn;
    rerender(page());
    await act(async () => {});
    expect(screen.getByText('History')).toBeTruthy();
  });

  it('shows the defaults when loading fails', async () => {
    vi.mocked(api.get).mockRejectedValue(new Error('down'));
    render(page());
    await act(async () => {});

    expect(screen.getByText('Audit log')).toBeTruthy();
  });
});

describe('UiTextProvider, public and full texts', () => {
  const signedOut = { status: 'unauthenticated', user: null };
  const forced = { status: 'authenticated', user: { mustChangePassword: true } };
  const PUBLIC = { 'menu.auditLog': 'Public log', 'menu.users': 'Public users' };
  const FULL = { 'menu.auditLog': 'History' };

  const answer = (publicTexts: Promise<unknown>, fullTexts: Promise<unknown>) =>
    vi
      .mocked(api.get)
      .mockImplementation((path: string) => (path === '/ui-overrides' ? fullTexts : publicTexts) as Promise<never>);
  const settle = () => act(async () => {});
  const failed = () => {
    const promise = Promise.reject(new Error('down'));
    promise.catch(() => {});
    return promise;
  };

  async function start(before: typeof auth) {
    auth = before;
    const view = render(page());
    await settle();
    return async (after: typeof auth) => {
      auth = after;
      view.rerender(page());
      await settle();
    };
  }

  it('asks nothing while it is unknown who is signed in', async () => {
    await start({ status: 'unknown', user: null });

    expect(api.get).not.toHaveBeenCalled();
  });

  it.each([
    ['sign-in', signedOut],
    ['a forced password change', forced],
  ])('replaces the public texts with the full set after %s', async (_when, before) => {
    answer(Promise.resolve(PUBLIC), Promise.resolve(FULL));
    const change = await start(before);
    expect(screen.getByText('Public users')).toBeTruthy();

    await change(signedIn);

    expect(screen.getByText('History')).toBeTruthy();
    expect(screen.getByText('Users')).toBeTruthy();
  });

  it('ignores a public answer that arrives after the full one', async () => {
    let arrive: (texts: unknown) => void = () => {};
    answer(new Promise((resolve) => (arrive = resolve)), Promise.resolve(FULL));
    const change = await start(signedOut);
    await change(signedIn);

    arrive(PUBLIC);
    await settle();

    expect(screen.getByText('History')).toBeTruthy();
    expect(screen.getByText('Users')).toBeTruthy();
  });

  it('loads the full set after the public request failed', async () => {
    answer(failed(), Promise.resolve(FULL));
    const change = await start(signedOut);
    expect(screen.getByText('Audit log')).toBeTruthy();

    await change(signedIn);

    expect(screen.getByText('History')).toBeTruthy();
  });

  it('keeps the public texts when the full request fails', async () => {
    answer(Promise.resolve(PUBLIC), failed());
    const change = await start(signedOut);

    await change(signedIn);

    expect(api.get).toHaveBeenCalledTimes(2);
    expect(screen.getByText('Public log')).toBeTruthy();
    expect(screen.getByText('Public users')).toBeTruthy();
  });

  it.each([
    ['signed out', signedOut],
    ['signed in', signedIn],
  ])('asks once when only the user object changes while %s', async (_when, state) => {
    const change = await start(state);

    await change({ status: state.status, user: state.user && { ...state.user } });

    expect(api.get).toHaveBeenCalledTimes(1);
  });
});
