// One application's live log on its page: what it shows, and that it follows the application it is given.
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { AppLogs } from '@/app/applicationDetails/AppLogs';
import { useLogFeed } from '@/app/logs/useLogFeed';

vi.mock('@/app/logs/useLogFeed', () => ({ useLogFeed: vi.fn() }));
vi.mock('@/components/ui/Toast', () => ({ useToast: () => ({ push: vi.fn() }) }));

let lines: string[];
let historyLoading: boolean;

beforeEach(() => {
  lines = ['a', 'b'];
  historyLoading = false;
  vi.mocked(useLogFeed).mockImplementation(() => ({
    lines,
    auditRows: [],
    auditTotal: 0,
    historyError: null,
    historyLoading,
    reconnectAttempt: 0,
  }));
});
afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});

describe('AppLogs', () => {
  it("shows the application's lines", () => {
    render(<AppLogs applicationId={1} />);

    expect(screen.getByLabelText('Application log output').textContent).toBe('a\nb');
  });

  it('shows empty state', () => {
    lines = [];
    render(<AppLogs applicationId={1} />);

    expect(screen.getByLabelText('Application log output').textContent).toContain('No log lines yet.');
  });

  it('loads the new app when applicationId changes', () => {
    const { rerender } = render(<AppLogs applicationId={1} />);

    rerender(<AppLogs applicationId={2} />);

    expect(vi.mocked(useLogFeed).mock.lastCall?.slice(0, 2)).toEqual(['application', 2]);
  });

  it('copy log copies all lines', () => {
    const writeText = vi.fn(() => Promise.resolve());
    Object.assign(navigator, { clipboard: { writeText } });
    render(<AppLogs applicationId={1} />);

    fireEvent.click(screen.getByRole('button', { name: 'Copy log' }));

    expect(writeText).toHaveBeenCalledWith('a\nb');
  });
});
