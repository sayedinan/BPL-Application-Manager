// Which page each address shows, and who is kept out. The pages themselves are stand-ins here.
import { act, cleanup, render, screen } from '@testing-library/react';
import { useEffect } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { App } from '@/app/App';
import { useAuth, type CurrentUser } from '@/auth/AuthContext';

let signedIn: Partial<CurrentUser> | null;
let outcome: 'authenticated' | 'unauthenticated' | 'unknown';

// Stands in for the call that asks the server who is signed in.
vi.mock('@/app/AuthHydrator', () => ({
  AuthHydrator: function Hydrator() {
    const { setUser, setStatus } = useAuth();
    // Once only: the functions change every time the user is set, which would loop.
    useEffect(() => {
      if (outcome === 'unknown') return;
      setUser(signedIn as CurrentUser | null);
      setStatus(outcome);
      // eslint-disable-next-line react-hooks/exhaustive-deps
    }, []);
    return null;
  },
}));
vi.mock('@/app/PresenceConnection', () => ({ PresenceConnection: () => null }));
vi.mock('@/app/Shell', () => ({ Shell: ({ children }: { children: React.ReactNode }) => <>{children}</> }));
vi.mock('@/app/Dashboard', () => ({ Dashboard: () => <p>dashboard page</p> }));
vi.mock('@/app/ApplicationDetailsPage', () => ({ ApplicationDetailsPage: () => <p>application page</p> }));
vi.mock('@/app/ApplicationsPage', () => ({ ApplicationsPage: () => <p>applications page</p> }));
vi.mock('@/app/UsersPage', () => ({ UsersPage: () => <p>users page</p> }));
vi.mock('@/app/LogsPage', () => ({ LogsPage: () => <p>logs page</p> }));
vi.mock('@/auth/LoginPage', () => ({ LoginPage: () => <p>login page</p> }));
vi.mock('@/auth/ChangePasswordPage', () => ({ RealChangePasswordPage: () => <p>change password page</p> }));

const user = (role: CurrentUser['role'], mustChangePassword = false) => ({
  id: '1',
  username: 'u',
  role,
  mustChangePassword,
  assignedApplicationIds: [],
});

async function open(path: string, who: Partial<CurrentUser> | null, status: typeof outcome = 'authenticated') {
  signedIn = who;
  outcome = status;
  window.history.pushState({}, '', path);
  render(<App />);
  await act(async () => {});
}
const here = () => window.location.pathname;
const text = () => document.body.textContent!;

afterEach(cleanup);

describe('Routes', () => {
  it.each([
    ['/', 'dashboard page'],
    ['/apps/Orders', 'application page'],
    ['/change-password', 'change password page'],
  ])('shows %s to any signed-in user', async (path, page) => {
    await open(path, user('USER'));

    expect(text()).toContain(page);
  });

  it.each([
    ['/applications', 'SYS_ADMIN', 'applications page'],
    ['/applications', 'ADMIN', '403 — Access Denied'],
    ['/applications', 'USER', '403 — Access Denied'],
    ['/users', 'SYS_ADMIN', 'users page'],
    ['/users', 'ADMIN', 'users page'],
    ['/users', 'USER', '403 — Access Denied'],
    ['/logs', 'SYS_ADMIN', 'logs page'],
    ['/logs', 'ADMIN', 'logs page'],
    ['/logs', 'USER', '403 — Access Denied'],
  ] as const)('%s for a %s shows: %s', async (path, role, shown) => {
    await open(path, user(role));

    expect(text()).toContain(shown);
    expect(here()).toBe(path);
  });

  it('offers the way back from the access-denied page', async () => {
    await open('/users', user('USER'));

    expect(screen.getByRole('link', { name: 'Back to dashboard' }).getAttribute('href')).toBe('/');
  });

  it('sends someone who is not signed in to the sign-in page', async () => {
    await open('/users', null, 'unauthenticated');

    expect(here()).toBe('/login');
    expect(text()).toContain('login page');
  });

  it('waits while it is still finding out who is signed in', async () => {
    await open('/users', null, 'unknown');

    expect(text()).not.toContain('users page');
    expect(here()).toBe('/users');
  });

  it('keeps someone who must change their password on that page', async () => {
    await open('/users', user('SYS_ADMIN', true));

    expect(here()).toBe('/change-password');
    expect(text()).toContain('change password page');
  });

  it('turns the old forced-change address into the change-password page', async () => {
    await open('/force-change-password', user('USER'));

    expect(here()).toBe('/change-password');
  });

  it('sends an unknown address to the Dashboard', async () => {
    await open('/nothing-here', user('USER'));

    expect(here()).toBe('/');
    expect(text()).toContain('dashboard page');
  });

  it('shows the sign-in page to anyone', async () => {
    await open('/login', null, 'unauthenticated');

    expect(text()).toContain('login page');
  });
});
