// Which icon a stored name draws, and that an unknown name draws nothing.
import { cleanup, render } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';

import { NamedIcon } from './NamedIcon';

afterEach(cleanup);

describe('NamedIcon', () => {
  it.each(['wrench', 'clock', 'calendar', 'warning', 'info'])('draws %s, hidden from screen readers', (name) => {
    const { container } = render(<NamedIcon name={name} />);
    expect(container.querySelector('svg')?.getAttribute('aria-hidden')).toBe('true');
  });

  it.each(['', 'unknown', 'constructor', '<svg>'])('draws nothing for "%s"', (name) => {
    const { container } = render(<NamedIcon name={name} />);
    expect(container.innerHTML).toBe('');
  });
});
