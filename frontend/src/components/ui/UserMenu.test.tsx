// The user menu at the bottom of the sidebar, and the toasts that every page uses.
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ToastProvider, useToast } from './Toast';
import { UserMenu } from './UserMenu';
import { UiTextContext } from '@/lib/uiTextContext';

afterEach(cleanup);

describe('User menu', () => {
  const onLogout = vi.fn();
  const show = (more: object = {}, overrides: Record<string, string> = {}) =>
    render(
      <UiTextContext.Provider value={overrides}>
        <MemoryRouter>
          <UserMenu username="alice" role="SYS_ADMIN" onLogout={onLogout} {...more} />
          <p>outside</p>
        </MemoryRouter>
      </UiTextContext.Provider>,
    );
  const menuButton = () => screen.getByRole('button', { name: /alice/ });

  it('shows the initials and the role, with the menu closed', () => {
    show();

    expect(menuButton().textContent).toContain('AL');
    expect(menuButton().textContent).toContain('Sys.Admin');
    expect(menuButton().getAttribute('aria-expanded')).toBe('false');
    expect(screen.queryByRole('menu')).toBeNull();
  });

  it('opens with the contact details that are known', () => {
    show({ email: 'alice@example.com', phoneNumber: '8801712345678' });

    fireEvent.click(menuButton());

    const menu = screen.getByRole('menu').textContent!;
    expect(menu).toContain('alice@example.com');
    expect(menu).toContain('8801712345678');
    expect(menuButton().getAttribute('aria-expanded')).toBe('true');
  });

  it('leaves out contact details that are missing', () => {
    show({ email: null });

    fireEvent.click(menuButton());

    expect(screen.getByRole('menu').textContent).not.toContain('@');
  });

  it('closes on Escape and on a click elsewhere', () => {
    show();
    fireEvent.click(menuButton());
    fireEvent.keyDown(document, { key: 'Escape' });
    expect(screen.queryByRole('menu')).toBeNull();

    fireEvent.click(menuButton());
    fireEvent.mouseDown(screen.getByText('outside'));

    expect(screen.queryByRole('menu')).toBeNull();
  });

  it('stays open for a click inside it', () => {
    show();
    fireEvent.click(menuButton());

    fireEvent.mouseDown(screen.getByRole('menu'));

    expect(screen.getByRole('menu')).toBeTruthy();
  });

  it('links to the password change, and signs out', () => {
    show();
    fireEvent.click(menuButton());

    expect(screen.getByRole('menuitem', { name: /Change password/ }).getAttribute('href')).toBe('/change-password');
    fireEvent.click(screen.getByRole('menuitem', { name: /Sign out/ }));

    expect(onLogout).toHaveBeenCalledTimes(1);
  });

  it('describes the password change', () => {
    show();
    fireEvent.click(menuButton());

    expect(screen.getByText('Update your account password')).toBeTruthy();
  });

  it('keeps the link, the sign-out and the role name when the entries are renamed', () => {
    onLogout.mockClear();
    show(
      {},
      {
        'userMenu.changePassword': 'New secret',
        'userMenu.changePassword.description': 'Pick another one',
        'userMenu.signOut': 'Leave',
      },
    );
    fireEvent.click(menuButton());

    expect(screen.getByRole('menu').textContent).toContain('Pick another one');
    expect(screen.getByRole('menu').textContent).toContain('Sys.Admin');
    expect(screen.getByRole('menuitem', { name: /New secret/ }).getAttribute('href')).toBe('/change-password');
    fireEvent.click(screen.getByRole('menuitem', { name: 'Leave' }));

    expect(onLogout).toHaveBeenCalledTimes(1);
  });
});

describe('Toasts', () => {
  function Buttons() {
    const toast = useToast();
    return (
      <>
        <button onClick={() => toast.push('success', 'Saved.')}>ok</button>
        <button onClick={() => toast.push('error', 'Broke.')}>bad</button>
      </>
    );
  }
  const show = () =>
    render(
      <ToastProvider>
        <Buttons />
      </ToastProvider>,
    );

  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it('shows a success for 4 seconds and an error for 8', () => {
    show();

    fireEvent.click(screen.getByText('ok'));
    fireEvent.click(screen.getByText('bad'));
    expect(screen.getByRole('status').textContent).toContain('Saved.');
    expect(screen.getByRole('alert').textContent).toContain('Broke.');
    act(() => void vi.advanceTimersByTime(3999));
    expect(screen.getByRole('status')).toBeTruthy();
    act(() => void vi.advanceTimersByTime(1));
    expect(screen.queryByRole('status')).toBeNull();
    act(() => void vi.advanceTimersByTime(3999));
    expect(screen.getByRole('alert')).toBeTruthy();
    act(() => void vi.advanceTimersByTime(1));

    expect(screen.queryByRole('alert')).toBeNull();
  });

  it('can be dismissed', () => {
    show();
    fireEvent.click(screen.getByText('ok'));

    fireEvent.click(screen.getByRole('button', { name: 'Dismiss' }));

    expect(screen.queryByRole('status')).toBeNull();
  });

  it('keeps only the four newest', () => {
    show();

    for (let i = 0; i < 6; i++) fireEvent.click(screen.getByText('ok'));

    expect(screen.getAllByRole('status')).toHaveLength(4);
  });

  it('must be used inside the provider', () => {
    const quiet = vi.spyOn(console, 'error').mockImplementation(() => {});
    // jsdom also reports the throw as an uncaught window error; it is expected here.
    const swallow = (e: ErrorEvent) => e.preventDefault();
    window.addEventListener('error', swallow);

    expect(() => render(<Buttons />)).toThrow('useToast must be used inside <ToastProvider>');

    window.removeEventListener('error', swallow);
    quiet.mockRestore();
  });
});
