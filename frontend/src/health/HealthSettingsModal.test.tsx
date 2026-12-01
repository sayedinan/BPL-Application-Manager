// What the health settings dialog shows and what it sends to the server.
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { HealthSettingsModal } from './HealthSettingsModal';
import type { HealthConfig, HealthTestResult } from './types';
import { ApiError, api } from '@/api/client';

vi.mock('@/api/client', () => {
  class FakeApiError extends Error {}
  return { ApiError: FakeApiError, api: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() } };
});

const failure = (message: string) => new (ApiError as unknown as new (m: string) => Error)(message);
const onClose = vi.fn();
const CONFIG = '/applications/7/health/config';
const TEST = '/applications/7/health/test';

const saved: HealthConfig = {
  configured: true,
  enabled: true,
  url: 'https://10.0.0.5:8443/health',
  hasApiKey: true,
  tlsPinSha256: 'ab'.repeat(32),
  pollIntervalSeconds: 20,
};
const passed = (more: Partial<HealthTestResult> = {}): HealthTestResult => ({
  ok: true,
  httpStatus: 200,
  responseMs: 31,
  status: 'UP',
  error: null,
  sslNotAfter: null,
  sslDaysRemaining: 60,
  snapshot: null,
  ...more,
});

const flush = () =>
  act(async () => {
    await new Promise((r) => setTimeout(r, 0));
  });
const dialog = () => within(screen.getByRole('dialog'));
const press = async (name: string | RegExp) => {
  fireEvent.click(dialog().getByRole('button', { name }));
  await flush();
};
const field = (label: string | RegExp) => dialog().getByLabelText<HTMLInputElement>(label);
const type = (label: string | RegExp, value: string) => fireEvent.change(field(label), { target: { value } });
const button = (name: string | RegExp) => dialog().getByRole<HTMLButtonElement>('button', { name });

async function show(config: HealthConfig = { configured: false }) {
  vi.mocked(api.get).mockResolvedValue(config as never);
  render(<HealthSettingsModal applicationId={7} applicationName="Orders" onClose={onClose} />);
  await flush();
}

beforeEach(() => {
  vi.mocked(api.post).mockResolvedValue(passed() as never);
  vi.mocked(api.put).mockResolvedValue(undefined as never);
  vi.mocked(api.delete).mockResolvedValue(undefined as never);
});
afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});

describe('Health settings: loading', () => {
  it('starts empty for an application without monitoring', async () => {
    await show();

    expect(api.get).toHaveBeenCalledWith(CONFIG);
    expect(dialog().getByText('Orders')).toBeTruthy();
    expect(field('Health URL').value).toBe('');
    expect(field('Check interval (seconds)').value).toBe('10');
    expect(dialog().queryByRole('button', { name: 'Remove monitoring' })).toBeNull();
    expect(dialog().queryByLabelText('Certificate fingerprint (self-signed only)')).toBeNull();
  });

  it('shows the saved values, but never the key', async () => {
    await show(saved);

    expect(field('Health URL').value).toBe(saved.url);
    expect(field('API key').value).toBe('');
    expect(field('API key').placeholder).toBe('A key is saved — leave blank to keep it');
    expect(field('Certificate fingerprint (self-signed only)').value).toBe(saved.tlsPinSha256);
    expect(field('Check interval (seconds)').value).toBe('20');
    expect(dialog().getByRole('button', { name: 'Remove monitoring' })).toBeTruthy();
  });

  it('shows why the settings could not be loaded', async () => {
    vi.mocked(api.get).mockRejectedValue(failure('Not allowed'));
    render(<HealthSettingsModal applicationId={7} applicationName="Orders" onClose={onClose} />);
    await flush();

    expect(dialog().getByText('Not allowed')).toBeTruthy();
    expect(dialog().queryByRole('button', { name: 'Save' })).toBeNull();
  });
});

describe('Health settings: testing', () => {
  it('needs the address first', async () => {
    await show();

    await press('Test connection');

    expect(dialog().getByText('Enter the health URL first.')).toBeTruthy();
    expect(api.post).not.toHaveBeenCalled();
  });

  it('sends what is typed, without a key left blank, and shows the result', async () => {
    await show();
    type('Health URL', ' http://10.0.0.5/health ');

    await press('Test connection');

    expect(api.post).toHaveBeenCalledWith(TEST, { url: 'http://10.0.0.5/health', apiKey: undefined, tlsPinSha256: '' });
    expect(dialog().getByText(/Connected\. The application reports/).textContent).toBe(
      'Connected. The application reports UP (HTTP 200, 31 ms). Certificate valid for 60 more days.',
    );
  });

  it('sends the fingerprint only for an https address', async () => {
    await show(saved);

    await press('Test connection');
    type('Health URL', 'http://10.0.0.5/health');
    await press('Test connection');

    expect(vi.mocked(api.post).mock.calls.map(([, body]) => (body as { tlsPinSha256: string }).tlsPinSha256)).toEqual([
      'ab'.repeat(32),
      '',
    ]);
  });

  it('shows a failed test and a problem the test could not run', async () => {
    vi.mocked(api.post).mockResolvedValueOnce(
      passed({ ok: false, error: 'Timed out', httpStatus: null, status: null }) as never,
    );
    await show(saved);

    await press('Test connection');
    expect(dialog().getByText('Test failed: Timed out')).toBeTruthy();

    vi.mocked(api.post).mockRejectedValueOnce(failure('Not allowed'));
    await press('Test connection');
    expect(dialog().getByText('Not allowed')).toBeTruthy();
  });
});

describe('Health settings: saving', () => {
  it('needs a passing test, which stops counting once something changes', async () => {
    await show(saved);
    expect(button('Save').disabled).toBe(true);

    await press('Test connection');
    expect(button('Save').disabled).toBe(false);

    type('Health URL', 'https://10.0.0.6:8443/health');
    expect(button('Save').disabled).toBe(true);
  });

  it('can be saved without a test when ticked', async () => {
    await show(saved);

    fireEvent.click(dialog().getByLabelText(/Save without a successful test/));

    expect(button('Save').disabled).toBe(false);
  });

  it('needs no test when monitoring is switched off', async () => {
    await show(saved);

    fireEvent.click(dialog().getByLabelText('Monitor this application through its health endpoint'));

    expect(button('Save').disabled).toBe(false);
    expect(dialog().queryByLabelText(/Save without a successful test/)).toBeNull();
  });

  it('sends the values, keeping the saved key, and closes', async () => {
    await show(saved);
    await press('Test connection');

    await press('Save');

    expect(api.put).toHaveBeenCalledWith(CONFIG, {
      enabled: true,
      url: saved.url,
      apiKey: undefined,
      tlsPinSha256: saved.tlsPinSha256,
      pollIntervalSeconds: 20,
    });
    expect(onClose).toHaveBeenCalled();
  });

  it('sends a new key, or an empty one to remove it', async () => {
    await show(saved);
    type('API key', 'new-secret');
    await press('Test connection');
    await press('Save');
    expect(vi.mocked(api.put).mock.calls[0]![1]).toMatchObject({ apiKey: 'new-secret' });

    fireEvent.click(dialog().getByLabelText('Remove the saved key'));
    expect(field('API key').value).toBe('');
    await press('Test connection');
    await press('Save');
    expect(vi.mocked(api.put).mock.calls[1]![1]).toMatchObject({ apiKey: '' });
  });

  it.each(['2', '301', '1.5', 'abc'])('refuses the interval %s', async (value) => {
    await show(saved);
    await press('Test connection');
    type('Check interval (seconds)', value);

    await press('Save');

    expect(dialog().getByText('Check interval must be a whole number between 3 and 300 seconds.')).toBeTruthy();
    expect(api.put).not.toHaveBeenCalled();
  });

  it('shows why saving failed', async () => {
    vi.mocked(api.put).mockRejectedValue(failure('url is required'));
    await show(saved);
    await press('Test connection');

    await press('Save');

    expect(dialog().getByText('url is required')).toBeTruthy();
    expect(onClose).not.toHaveBeenCalled();
  });
});

describe('Health settings: the key', () => {
  it('makes a random key that can be copied, and hides it again when edited', async () => {
    const writeText = vi.fn(() => Promise.resolve());
    Object.assign(navigator, { clipboard: { writeText } });
    await show();

    await press('Generate a random key');

    const key = field('API key').value;
    expect(key).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(dialog().getByText(key)).toBeTruthy();
    await press('Copy');
    expect(writeText).toHaveBeenCalledWith(key);
    expect(button('Copied')).toBeTruthy();
    type('API key', 'typed');
    expect(dialog().queryByText(key)).toBeNull();
  });

  it('says when copying is not possible', async () => {
    Object.assign(navigator, { clipboard: { writeText: () => Promise.reject(new Error('blocked')) } });
    await show();
    await press('Generate a random key');

    await press('Copy');

    expect(dialog().getByText('Copying failed. Select the key and copy it by hand.')).toBeTruthy();
  });
});

describe('Health settings: removing', () => {
  it('asks to confirm, then deletes and closes', async () => {
    await show(saved);
    await press('Remove monitoring');
    expect(dialog().getByText(/this application has no status checks/)).toBeTruthy();
    expect(api.delete).not.toHaveBeenCalled();

    await press('Confirm remove');

    expect(api.delete).toHaveBeenCalledWith(CONFIG);
    expect(onClose).toHaveBeenCalled();
  });

  it('can be cancelled', async () => {
    await show(saved);
    await press('Remove monitoring');

    await press('Cancel');

    expect(dialog().getByRole('button', { name: 'Remove monitoring' })).toBeTruthy();
    expect(api.delete).not.toHaveBeenCalled();
  });

  it('shows why removing failed and goes back to the first step', async () => {
    vi.mocked(api.delete).mockRejectedValue(failure('Stop the application first'));
    await show(saved);
    await press('Remove monitoring');

    await press('Confirm remove');

    expect(dialog().getByText('Stop the application first')).toBeTruthy();
    expect(dialog().getByRole('button', { name: 'Remove monitoring' })).toBeTruthy();
    expect(onClose).not.toHaveBeenCalled();
  });
});
