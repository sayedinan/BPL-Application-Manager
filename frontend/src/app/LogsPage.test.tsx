import { cleanup, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { LogsPage } from '@/app/LogsPage';

vi.mock('@/app/logs/AuditLogBox', () => ({
  AuditLogBox: ({ initialApp }: { initialApp?: string }) => <p>audit box [{initialApp}]</p>,
}));

afterEach(cleanup);

const open = (url: string) =>
  render(
    <MemoryRouter initialEntries={[url]}>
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
});
