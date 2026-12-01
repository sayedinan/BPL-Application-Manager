// Live health of one application: first load, live readings, the safety-net poll, and the graph samples.
import { act, cleanup, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { useHealthLive } from './useHealthLive';
import type { HealthLatest } from './types';
import { ApiError, api } from '@/api/client';

vi.mock('@/api/client', () => {
  class FakeApiError extends Error {}
  return { ApiError: FakeApiError, api: { get: vi.fn() } };
});

let stateListener: (up: boolean) => void;
let pushReading: (health: HealthLatest) => void;
const stopped: string[] = [];
vi.mock('@/lib/liveStream', () => ({
  onLiveStreamState: (listener: (up: boolean) => void) => {
    stateListener = listener;
    listener(false);
    return () => stopped.push('state');
  },
  subscribeHealth: (id: number, handler: (health: HealthLatest) => void) => {
    pushReading = handler;
    return () => stopped.push(`health ${id}`);
  },
}));

const NOW = new Date('2026-03-01T12:00:00Z');
const reading = (seconds: number, more: Partial<HealthLatest> = {}): HealthLatest => ({
  monitored: true,
  checkedAt: new Date(NOW.getTime() - seconds * 1000).toISOString(),
  reachable: true,
  status: 'UP',
  responseMs: 12,
  snapshot: {
    schemaVersion: '1.0',
    status: 'UP',
    timestamp: 'x',
    resources: {
      cpu: { systemPercent: 11, processPercent: 99 },
      memory: { usedPercent: 22 },
      disk: { usedPercent: 33 },
    },
  },
  ...more,
});

const pass = (ms = 0) => act(() => vi.advanceTimersByTimeAsync(ms));
const calls = () => vi.mocked(api.get).mock.calls.length;

beforeEach(() => {
  vi.useFakeTimers();
  vi.setSystemTime(NOW);
  stopped.length = 0;
  vi.mocked(api.get).mockResolvedValue(reading(5) as never);
});
afterEach(() => {
  // This project has no automatic cleanup, so hooks from earlier tests would stay mounted.
  cleanup();
  vi.useRealTimers();
  vi.resetAllMocks();
});

describe('useHealthLive', () => {
  it('loads the latest reading once, then reports it', async () => {
    const { result } = renderHook(() => useHealthLive(7));
    expect(result.current.loading).toBe(true);

    await pass();

    expect(api.get).toHaveBeenCalledWith('/applications/7/health');
    expect(result.current.loading).toBe(false);
    expect(result.current.latest?.status).toBe('UP');
    expect(result.current.samples).toHaveLength(1);
  });

  it('does nothing while it is not enabled', async () => {
    const { result } = renderHook(() => useHealthLive(7, false));

    await pass(60_000);

    expect(calls()).toBe(0);
    expect(result.current.loading).toBe(true);
  });

  it('shows a live reading the moment it arrives, and keeps a sample of each new one', async () => {
    const { result } = renderHook(() => useHealthLive(7));
    await pass();

    act(() => pushReading(reading(1)));
    act(() => pushReading(reading(1)));

    expect(result.current.samples).toHaveLength(2);
    expect(result.current.samples[1]).toMatchObject({ cpu: 11, memory: 22, disk: 33, responseMs: 12 });
  });

  it('leaves out resource numbers of a failed check', async () => {
    const { result } = renderHook(() => useHealthLive(7));
    await pass();

    act(() => pushReading(reading(1, { reachable: false, status: null, responseMs: null })));

    expect(result.current.samples[1]).toMatchObject({ cpu: null, memory: null, disk: null, responseMs: null });
  });

  it('keeps the latest 60 samples', async () => {
    const { result } = renderHook(() => useHealthLive(7));
    await pass();

    act(() => {
      for (let i = 1; i <= 70; i++) pushReading(reading(100 - i));
    });

    expect(result.current.samples).toHaveLength(60);
  });

  it('polls every 10 seconds without a live connection and every 30 with one', async () => {
    renderHook(() => useHealthLive(7));
    await pass();
    expect(calls()).toBe(1);

    await pass(10_000);
    expect(calls()).toBe(2);
    act(() => stateListener(true));
    await pass(20_000);
    expect(calls()).toBe(2);
    await pass(10_000);

    expect(calls()).toBe(3);
  });

  it('says why the first load failed', async () => {
    vi.mocked(api.get).mockRejectedValue(new (ApiError as unknown as new (m: string) => Error)('Not allowed'));

    const { result } = renderHook(() => useHealthLive(7));
    await pass();

    expect(result.current.error).toBe('Not allowed');
    expect(result.current.loading).toBe(false);
  });

  it('starts over for another application, and stops following the old one', async () => {
    const { result, rerender } = renderHook(({ id }) => useHealthLive(id), { initialProps: { id: 7 } });
    await pass();

    rerender({ id: 8 });

    expect(stopped).toContain('health 7');
    expect(result.current.latest).toBeNull();
    expect(result.current.samples).toHaveLength(0);
    await pass();
    expect(api.get).toHaveBeenLastCalledWith('/applications/8/health');
  });

  it('stops everything when closed', async () => {
    const { unmount } = renderHook(() => useHealthLive(7));
    await pass();

    unmount();
    await pass(60_000);

    expect(stopped).toContain('health 7');
    expect(calls()).toBe(1);
  });
});
