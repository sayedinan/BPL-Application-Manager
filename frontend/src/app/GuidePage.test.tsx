// The setup guides are bundled markdown files shown at /guides/:os.
import { cleanup, render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, describe, expect, it } from 'vitest';

import { GuidePage } from '@/app/GuidePage';
import { renderGuide } from '@/app/guideMarkdown';

afterEach(cleanup);

function showAt(path: string) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/guides/:os" element={<GuidePage />} />
      </Routes>
    </MemoryRouter>,
  );
}

describe('GuidePage', () => {
  it('renders the Windows guide heading, a table and a code block', () => {
    const { container } = showAt('/guides/windows');
    expect(screen.getByRole('heading', { level: 1, name: /Windows Server/ })).toBeTruthy();
    expect(container.querySelector('table')).not.toBeNull();
    expect(container.querySelector('pre code')).not.toBeNull();
  });

  it('renders the Linux guide', () => {
    showAt('/guides/linux');
    expect(screen.getByRole('heading', { level: 1, name: 'Linux server setup' })).toBeTruthy();
  });

  it('renders the health endpoint guide with its PDF download link', () => {
    showAt('/guides/health');
    expect(screen.getByRole('heading', { level: 1, name: 'Application Health Endpoint: Template' })).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Download as PDF' }).getAttribute('href')).toBe(
      '/downloads/watchtower-health-endpoint.pdf',
    );
  });

  it('says so for an unknown guide', () => {
    showAt('/guides/macos');
    expect(screen.getByText('Guide not found')).toBeTruthy();
  });

  it('opens http links in a new tab and keeps local links in the same tab', () => {
    const box = document.createElement('div');
    box.innerHTML = renderGuide('[out](https://example.com) [in](/applications)');
    const [outside, inside] = Array.from(box.querySelectorAll('a'));
    expect(outside.getAttribute('target')).toBe('_blank');
    expect(outside.getAttribute('rel')).toBe('noopener noreferrer');
    expect(inside.getAttribute('target')).toBeNull();
  });
});
