import { useState } from 'react';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { Link, MemoryRouter } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { LogsPage } from '@/app/LogsPage';

vi.mock('@/app/logs/AuditLogBox', () => ({
  // Keeps the filter in state like the real box, which only reads `initialApp` when it first mounts.
  AuditLogBox: ({ initialApp }: { initialApp?: string }) => {
    const [app] = useState(initialApp);
    return <p>audit box [{app}]</p>;
  },
}));

afterEach(cleanup);

const open = (url: string) =>
  render(
    <MemoryRouter initialEntries={[url]}>
      <Link to="/logs?app=B">go to B</Link>
      <LogsPage />
    </MemoryRouter>,
  );

describe('LogsPage', () => {
  it('is titled Audit log, with its description', () => {
    open('/logs');

    expect(screen.getByRole('heading', { name: 'Audit log' })).toBeTruthy();
    expect(screen.getByText('Who did what. Updates live.')).toBeTruthy();
  });

  it('passes the decoded app name from the URL on', () => {
    open('/logs?app=BPL%20Order%20Engine%20%26%20Co');

    expect(screen.getByText('audit box [BPL Order Engine & Co]')).toBeTruthy();
  });

  it('passes an empty app when there is none', () => {
    open('/logs');

    expect(screen.getByText('audit box []')).toBeTruthy();
  });

  it('changes the app filter when the URL goes from one app to another', () => {
    open('/logs?app=A');
    expect(screen.getByText('audit box [A]')).toBeTruthy();

    fireEvent.click(screen.getByText('go to B'));

    expect(screen.getByText('audit box [B]')).toBeTruthy();
  });
});
