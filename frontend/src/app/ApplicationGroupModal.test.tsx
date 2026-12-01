// The group dialog: what it offers and what it sends.
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ApplicationGroupModal } from './ApplicationGroupModal';
import { ApiError, api } from '@/api/client';

vi.mock('@/api/client', () => {
  class FakeApiError extends Error {}
  return { ApiError: FakeApiError, api: { put: vi.fn() } };
});

const onClose = vi.fn();
const onSaved = vi.fn();
const flush = () =>
  act(async () => {
    await new Promise((r) => setTimeout(r, 0));
  });
const dialog = () => within(screen.getByRole('dialog'));
const input = () => dialog().getByLabelText<HTMLInputElement>('Group name');
const press = async (name: string) => {
  fireEvent.click(dialog().getByRole('button', { name }));
  await flush();
};

function show(currentGroup: string | null = 'Shop') {
  render(
    <ApplicationGroupModal
      applicationId={7}
      applicationName="Orders"
      currentGroup={currentGroup}
      existingGroups={['Back office', 'Shop']}
      onClose={onClose}
      onSaved={onSaved}
    />,
  );
}

beforeEach(() => vi.mocked(api.put).mockResolvedValue(undefined as never));
afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});

describe('Group dialog', () => {
  it('starts on the current group and suggests the existing ones', () => {
    show();

    expect(input().value).toBe('Shop');
    expect(dialog().getByText('Orders')).toBeTruthy();
    expect([...document.querySelectorAll('#app-group-suggestions option')].map((o) => o.getAttribute('value'))).toEqual(
      ['Back office', 'Shop'],
    );
    expect(input().maxLength).toBe(60);
  });

  it('cannot save without a change', () => {
    show();

    expect(dialog().getByRole<HTMLButtonElement>('button', { name: 'Save' }).disabled).toBe(true);
    fireEvent.change(input(), { target: { value: '  Shop ' } });
    expect(dialog().getByRole<HTMLButtonElement>('button', { name: 'Save' }).disabled).toBe(true);
    fireEvent.change(input(), { target: { value: ' ' } });
    expect(dialog().getByRole<HTMLButtonElement>('button', { name: 'Save' }).disabled).toBe(true);
    fireEvent.change(input(), { target: { value: 'Back office' } });

    expect(dialog().getByRole<HTMLButtonElement>('button', { name: 'Save' }).disabled).toBe(false);
  });

  it('sends the trimmed name, then reports and closes', async () => {
    show();
    fireEvent.change(input(), { target: { value: '  Back office ' } });

    await press('Save');

    expect(api.put).toHaveBeenCalledWith('/applications/7/group', { groupName: 'Back office' });
    expect(onSaved).toHaveBeenCalled();
    expect(onClose).toHaveBeenCalled();
  });

  it('removes the group by sending nothing', async () => {
    show();

    await press('Remove from group');

    expect(api.put).toHaveBeenCalledWith('/applications/7/group', { groupName: undefined });
  });

  it('offers no removal for an application without a group', () => {
    show(null);

    expect(dialog().queryByRole('button', { name: 'Remove from group' })).toBeNull();
  });

  it('shows why saving failed and stays open', async () => {
    vi.mocked(api.put).mockRejectedValue(new (ApiError as unknown as new (m: string) => Error)('Too long'));
    show();
    fireEvent.change(input(), { target: { value: 'Other' } });

    await press('Save');

    expect(dialog().getByText('Too long')).toBeTruthy();
    expect(onClose).not.toHaveBeenCalled();
  });

  it('closes without saving', async () => {
    show();

    await press('Cancel');

    expect(onClose).toHaveBeenCalled();
    expect(api.put).not.toHaveBeenCalled();
  });
});
