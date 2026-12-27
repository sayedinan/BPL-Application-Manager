// The theme button, the dialog close button and the password field.
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import type { ReactElement } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { Modal } from './Modal';
import { PasswordInput } from './PasswordInput';
import { ThemeToggle } from './ThemeToggle';
import { ThemeProvider } from '@/lib/theme';
import { UiTextContext } from '@/lib/uiTextContext';

afterEach(() => {
  cleanup();
  window.localStorage.clear();
  document.documentElement.classList.remove('dark');
});

const show = (ui: ReactElement, overrides: Record<string, string> = {}) =>
  render(<UiTextContext.Provider value={overrides}>{ui}</UiTextContext.Provider>);

const toggle = (
  <ThemeProvider>
    <ThemeToggle />
  </ThemeProvider>
);
const dialog = (onClose: () => void) => (
  <Modal onClose={onClose}>
    <h2>Heading</h2>
  </Modal>
);
const password = (
  <>
    <PasswordInput aria-label="Secret" />
    <button type="button">elsewhere</button>
  </>
);

describe('Shared controls: default text', () => {
  it('names both theme states', () => {
    show(toggle);

    fireEvent.click(screen.getByRole('button', { name: 'Switch to dark mode' }));

    expect(screen.getByRole('button', { name: 'Switch to light mode' })).toBeTruthy();
  });

  it('names the close button of a dialog', () => {
    show(dialog(() => {}));

    expect(screen.getByRole('button', { name: 'Close' })).toBeTruthy();
  });

  it('names both states of the password eye', () => {
    show(password);

    fireEvent.click(screen.getByRole('button', { name: 'Show password' }));

    expect(screen.getByRole('button', { name: 'Hide password' })).toBeTruthy();
  });
});

describe('Shared controls: renamed text', () => {
  const names = {
    'theme.toLight': 'Day',
    'theme.toDark': 'Night',
    'dialog.close': 'Shut',
    'passwordField.show': 'Reveal',
    'passwordField.hide': 'Cover',
  };

  it('still switches the theme, and then shows the other name', () => {
    show(toggle, names);

    fireEvent.click(screen.getByRole('button', { name: 'Night' }));

    expect(document.documentElement.classList.contains('dark')).toBe(true);
    fireEvent.click(screen.getByRole('button', { name: 'Day' }));
    expect(document.documentElement.classList.contains('dark')).toBe(false);
  });

  it('still closes the dialog, which keeps its heading as its name', () => {
    const onClose = vi.fn();
    show(dialog(onClose), names);

    expect(screen.getByRole('dialog', { name: 'Heading' })).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Shut' }));

    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it('still shows the password, and masks it when focus leaves', () => {
    show(password, names);
    const input = screen.getByLabelText<HTMLInputElement>('Secret');
    const eye = screen.getByRole('button', { name: 'Reveal' });
    act(() => eye.focus());

    fireEvent.click(eye);
    expect(input.type).toBe('text');
    expect(screen.getByRole('button', { name: 'Cover' }).getAttribute('aria-pressed')).toBe('true');
    act(() => screen.getByRole('button', { name: 'elsewhere' }).focus());

    expect(input.type).toBe('password');
    expect(eye.getAttribute('aria-pressed')).toBe('false');
  });
});

describe('Shared controls: no provider', () => {
  it('shows the defaults', () => {
    render(
      <>
        {toggle}
        {password}
      </>,
    );
    expect(screen.getByRole('button', { name: 'Switch to dark mode' })).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Show password' })).toBeTruthy();
    cleanup();

    render(dialog(() => {}));

    expect(screen.getByRole('button', { name: 'Close' })).toBeTruthy();
  });
});
