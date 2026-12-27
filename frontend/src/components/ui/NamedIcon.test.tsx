// Which icon a stored name draws, and that an unknown name draws nothing.
import { cleanup, render } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';

import { NamedIcon } from './NamedIcon';

// The names a database row may use (listed in docs/DB-OPERATIONS.md).
const NAMES = (
  'alert bell calendar chart check clock dashboard folder globe home ' +
  'info list lock server shield star tool users warning wrench'
).split(' ');

afterEach(cleanup);

describe('NamedIcon', () => {
  it.each(NAMES)('draws %s, hidden from screen readers', (name) => {
    const { container } = render(<NamedIcon name={name} />);
    expect(container.querySelector('svg')?.getAttribute('aria-hidden')).toBe('true');
  });

  it.each(['', 'unknown', 'constructor', '<svg>'])('draws nothing for "%s"', (name) => {
    const { container } = render(<NamedIcon name={name} />);
    expect(container.innerHTML).toBe('');
  });

  it('draws the fallback for a name that is not in the list', () => {
    const draw = (name: string) => render(<NamedIcon name={name} fallback="users" />).container.innerHTML;
    const users = draw('users');

    expect(draw('')).toBe(users);
    expect(draw('unknown')).toBe(users);
    expect(draw('clock')).not.toBe(users);
  });
});
