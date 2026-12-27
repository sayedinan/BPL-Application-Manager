// The sign-in layout: the texts beside the form.
import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';

import { AuthLayout } from './AuthLayout';
import { ThemeProvider } from '@/lib/theme';
import { UiTextContext } from '@/lib/uiTextContext';
import type { UiOverrides } from '@/lib/uiText';

function show(overrides: UiOverrides = {}) {
  render(
    <UiTextContext.Provider value={overrides}>
      <ThemeProvider>
        <AuthLayout>form</AuthLayout>
      </ThemeProvider>
    </UiTextContext.Provider>,
  );
}

afterEach(cleanup);

describe('Sign-in layout', () => {
  it('shows the default headline on two lines, and the tagline', () => {
    show();

    expect(screen.getByText(/Every application,/).innerHTML).toBe('Every application,<br>one control room.');
    expect(screen.getByText('Start, stop and monitor your services from one place.')).toBeTruthy();
  });
});

describe('Sign-in layout, renamed', () => {
  it('shows the overrides, keeping the line break', () => {
    show({
      'authPage.headline.first': 'All services,',
      'authPage.headline.second': 'one place.',
      'authPage.tagline': 'Run them here.',
    });

    expect(screen.getByText(/All services,/).innerHTML).toBe('All services,<br>one place.');
    expect(screen.getByText('Run them here.')).toBeTruthy();
  });
});
