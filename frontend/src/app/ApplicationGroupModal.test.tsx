// The group dialog: what it offers and what it sends.
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ApplicationGroupModal } from './ApplicationGroupModal';
import { ApiError, api } from '@/api/client';
import { UiTextContext } from '@/lib/uiTextContext';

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

function show(currentGroup: string | null = 'Shop', overrides = {}) {
  render(
    <UiTextContext.Provider value={overrides}>
      <ApplicationGroupModal
        applicationId={7}
        applicationName="Orders"
        currentGroup={currentGroup}
        existingGroups={['Back office', 'Shop']}
        onClose={onClose}
        onSaved={onSaved}
      />
    </UiTextContext.Provider>,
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

describe('Group dialog: default text', () => {
  it('shows the whole introduction and the placeholder', () => {
    show();

    expect(dialog().getByText(/shown together/).textContent).toBe(
      'Applications in the same group are shown together on the Dashboard, with a "healthy" count for the group. Applications without a group are listed under "Ungrouped".',
    );
    expect(dialog().getByRole('heading').textContent).toBe('Group');
    expect(input().placeholder).toBe('e.g. Onboarding');
  });
});

describe('Group dialog: renamed text', () => {
  const overrides = {
    'applicationGroup.title': 'Team',
    'applicationGroup.intro': 'Teams are shown together.',
    'applicationGroup.label.name': 'Team name',
    'applicationGroup.placeholder.name': 'e.g. Billing',
    'applicationGroup.button.remove': 'Leave team',
    'applicationGroup.button.cancel': 'Back',
    'applicationGroup.button.save': 'Keep',
  };
  const renamed = () => dialog().getByLabelText<HTMLInputElement>('Team name');

  it('shows the new text and sends the trimmed name only after a change', async () => {
    show('Shop', overrides);

    expect(dialog().getByRole('heading').textContent).toBe('Team');
    expect(dialog().getByText('Teams are shown together.')).toBeTruthy();
    expect(renamed().placeholder).toBe('e.g. Billing');
    expect(dialog().getByRole<HTMLButtonElement>('button', { name: 'Keep' }).disabled).toBe(true);
    fireEvent.change(renamed(), { target: { value: '  Back office ' } });
    await press('Keep');

    expect(api.put).toHaveBeenCalledWith('/applications/7/group', { groupName: 'Back office' });
    expect(api.put).toHaveBeenCalledTimes(1);
  });

  it('removes the group by sending nothing', async () => {
    show('Shop', overrides);

    await press('Leave team');

    expect(api.put).toHaveBeenCalledWith('/applications/7/group', { groupName: undefined });
  });

  it('never sends the placeholder, and closes without saving', async () => {
    show(null, overrides);

    expect(renamed().value).toBe('');
    expect(dialog().getByRole<HTMLButtonElement>('button', { name: 'Keep' }).disabled).toBe(true);
    await press('Back');

    expect(onClose).toHaveBeenCalled();
    expect(api.put).not.toHaveBeenCalled();
  });
});
