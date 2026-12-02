// How the page finds its application, and what a late answer may change.
import { act, renderHook } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { api } from '@/api/client';
import { useApplicationByName } from './useApplicationByName';

vi.mock('@/api/client', () => ({
  ApiError: class extends Error {},
  api: { get: vi.fn() },
}));

const alpha = { id: 1, name: 'Alpha', online: true, startedAt: null };
const beta = { id: 2, name: 'Beta', online: false, startedAt: null };

afterEach(() => {
  vi.resetAllMocks();
});

describe('useApplicationByName', () => {
  it('finds the application by name, in any letter case', async () => {
    vi.mocked(api.get).mockResolvedValue([alpha, beta] as never);

    const { result } = renderHook(() => useApplicationByName('beta'));
    await act(async () => {});

    expect(result.current.app).toEqual(beta);
  });

  it('says null when the list does not have it', async () => {
    vi.mocked(api.get).mockResolvedValue([alpha] as never);

    const { result } = renderHook(() => useApplicationByName('Beta'));
    await act(async () => {});

    expect(result.current.app).toBeNull();
  });

  it('does not show the previous application when its answer arrives late', async () => {
    let answerForAlpha: (list: unknown) => void = () => {};
    vi.mocked(api.get).mockImplementationOnce(
      () => new Promise((resolve) => (answerForAlpha = resolve as (list: unknown) => void)),
    );
    vi.mocked(api.get).mockImplementation(() => new Promise(() => {}));
    const { result, rerender } = renderHook(({ name }) => useApplicationByName(name), {
      initialProps: { name: 'Alpha' },
    });

    rerender({ name: 'Beta' });
    await act(async () => answerForAlpha([alpha, beta]));

    // Still loading the page of Beta: nothing may be shown from the list that was asked for Alpha.
    expect(result.current.app).toBeUndefined();
  });
});
