import { cleanup, render } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';

import { UiTextContext } from '@/lib/uiTextContext';
import { OnlineBadge } from './OnlineBadge';

afterEach(cleanup);

describe('OnlineBadge', () => {
  it.each([
    [true, {}, 'Online'],
    [false, {}, 'Offline'],
    [true, { 'status.online': 'Running' }, 'Running'],
    [false, { 'status.offline': 'Stopped' }, 'Stopped'],
  ])('for online=%s with %o shows %s', (online, overrides, label) => {
    const { container } = render(
      <UiTextContext.Provider value={overrides}>
        <OnlineBadge online={online} />
      </UiTextContext.Provider>,
    );
    expect(container.textContent).toBe(label);
  });
});
