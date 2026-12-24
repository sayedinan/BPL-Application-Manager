// The suggestion list: picking, typing freely, and the keyboard.
import { useState } from 'react';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { Modal } from './Modal';
import { SuggestInput } from './SuggestInput';

const onClose = vi.fn();

function Example({ suggestions }: { suggestions: string[] }) {
  const [value, setValue] = useState('');
  return (
    <Modal onClose={onClose}>
      <h2>Example</h2>
      <label htmlFor="note">Note</label>
      <SuggestInput id="note" value={value} onChange={setValue} suggestions={suggestions} />
    </Modal>
  );
}

const show = (suggestions = ['Monthly update', 'Security patch']) => render(<Example suggestions={suggestions} />);
const input = () => screen.getByLabelText<HTMLInputElement>('Note');
const options = () => screen.queryAllByRole('option').map((o) => o.textContent);
const key = (name: string) => fireEvent.keyDown(input(), { key: name });
const type = (value: string) => fireEvent.change(input(), { target: { value } });

afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});

describe('SuggestInput', () => {
  it('opens from the arrow button and fills in the picked option', () => {
    show();
    expect(options()).toEqual([]);

    fireEvent.click(screen.getByRole('button', { name: 'Show suggestions' }));
    fireEvent.click(screen.getByRole('option', { name: 'Security patch' }));

    expect(input().value).toBe('Security patch');
    expect(options()).toEqual([]);
  });

  it('narrows the list while typing, and shows all of it when opened again', () => {
    show();
    type('patch');
    expect(options()).toEqual(['Security patch']);

    key('Escape');
    fireEvent.click(input());
    expect(options()).toEqual(['Monthly update', 'Security patch']);
  });

  it('keeps typed text on Tab, Enter and blur', () => {
    show();
    type('patch');
    key('Enter');
    key('Tab');
    fireEvent.blur(input());

    expect(input().value).toBe('patch');
    expect(options()).toEqual([]);
  });

  it('picks with the arrow keys and Enter', () => {
    show();
    key('ArrowDown');
    key('ArrowUp');
    key('Enter');

    expect(input().value).toBe('Security patch');
  });

  it('closes only the list on the first Escape, then the dialog', () => {
    show();
    fireEvent.click(input());

    key('Escape');
    expect(options()).toEqual([]);
    expect(onClose).not.toHaveBeenCalled();

    key('Escape');
    expect(onClose).toHaveBeenCalled();
  });

  it('is a plain input when there are no suggestions', () => {
    show([]);
    fireEvent.click(input());
    key('ArrowDown');

    expect(screen.queryByRole('button', { name: /suggestions/ })).toBeNull();
    expect(screen.queryByRole('listbox')).toBeNull();
  });
});
