import { cleanup, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { Shell } from './Shell';
import { ThemeProvider } from '@/lib/theme';
import { UiTextContext } from '@/lib/uiTextContext';

let user: { username: string; role: string; mustChangePassword: boolean };

vi.mock('@/auth/AuthContext', () => ({
  useAuth: () => ({ status: 'authenticated', user, setUser: () => {}, setStatus: () => {} }),
}));

function show(role: string, mustChangePassword = false, path = '/', overrides = {}) {
  user = { username: 'tester', role, mustChangePassword };
  render(
    <ThemeProvider>
      <UiTextContext.Provider value={overrides}>
        <MemoryRouter initialEntries={[path]}>
          <Shell>
            <p>page body</p>
          </Shell>
        </MemoryRouter>
      </UiTextContext.Provider>
    </ThemeProvider>,
  );
}

const linkNames = () =>
  Array.from(screen.getByRole('navigation', { name: 'Main' }).querySelectorAll('a')).map((a) => a.textContent);

afterEach(cleanup);

describe('Shell', () => {
  it('shows every section to a Sys.Admin', () => {
    show('SYS_ADMIN');
    expect(linkNames()).toEqual(['Dashboard', 'Audit log', 'Applications', 'Users']);
  });

  it('hides Applications from an Admin', () => {
    show('ADMIN');
    expect(linkNames()).toEqual(['Dashboard', 'Audit log', 'Users']);
  });

  it('shows a User only the Dashboard, with no empty Manage heading', () => {
    show('USER');
    expect(linkNames()).toEqual(['Dashboard']);
    expect(screen.queryByText('Manage')).toBeNull();
  });

  it('has no navigation while a password change is forced', () => {
    show('SYS_ADMIN', true, '/change-password');
    expect(screen.queryByRole('navigation')).toBeNull();
    expect(screen.getByText('page body')).toBeTruthy();
  });

  it('shows the names and icons from the database, with the same links', () => {
    const icon = (name: string) => screen.getByRole('link', { name }).querySelector('path')?.getAttribute('d');
    show('SYS_ADMIN');
    const usersIcon = icon('Users');
    const applicationsIcon = icon('Applications');
    cleanup();

    show('SYS_ADMIN', false, '/', {
      'app.name': 'Tower',
      'menu.section.monitor': 'Same',
      'menu.section.manage': 'Same',
      'menu.auditLog': 'History',
      'menu.users': '<b>People</b>',
      'icon.menu.auditLog': 'users',
      'icon.menu.applications': 'no-such-icon',
    });

    expect(linkNames()).toEqual(['Dashboard', 'History', 'Applications', '<b>People</b>']);
    expect(screen.getByRole('link', { name: 'History' }).getAttribute('href')).toBe('/logs');
    expect(screen.getAllByText('Same')).toHaveLength(2);
    expect(screen.getAllByRole('link', { name: 'Tower home' })[0].textContent).toBe('Tower');
    expect(icon('History')).toBe(usersIcon);
    expect(icon('Applications')).toBe(applicationsIcon);
  });

  it('gives a role no extra link when a name is overridden', () => {
    show('USER', false, '/', { 'menu.users': 'People', 'menu.section.manage': 'Admin' });
    expect(linkNames()).toEqual(['Dashboard']);
    expect(screen.queryByText('Admin')).toBeNull();
  });

  it('offers a skip link to the content', () => {
    show('USER');
    expect(screen.getByRole('link', { name: 'Skip to content' }).getAttribute('href')).toBe('#content');
    expect(document.getElementById('content')).toBeTruthy();
  });
});
