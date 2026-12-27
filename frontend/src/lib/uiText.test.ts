// Which text is shown: the database override, or the default when there is no usable one.
import { describe, expect, it } from 'vitest';

import { toOverrides, uiText } from './uiText';

describe('uiText', () => {
  it('uses the override, or the default when there is none', () => {
    expect(uiText({ 'maintenance.title': 'Planned work' }, 'maintenance.title')).toBe('Planned work');
    expect(uiText({}, 'maintenance.title')).toBe('Maintenance');
    expect(uiText({}, 'maintenance.icon')).toBe('');
  });

  it.each([
    ['blank', ' \t '],
    ['too long', 'x'.repeat(501)],
    ['not text', 5],
  ])('uses the default when the override is %s', (_why, value) => {
    expect(uiText({ 'maintenance.title': value }, 'maintenance.title')).toBe('Maintenance');
  });

  it('counts an emoji as one character, like the database', () => {
    const longest = '🔧'.repeat(500);
    expect(uiText({ 'maintenance.title': longest }, 'maintenance.title')).toBe(longest);
  });

  it('fills in the placeholders', () => {
    const values = { from: '9:00', to: '10:00' };
    expect(uiText({}, 'maintenance.status.scheduled', values)).toBe('Maintenance is scheduled from 9:00 to 10:00.');
    expect(uiText({ 'maintenance.status.active': 'Until {to} ({to})' }, 'maintenance.status.active', values)).toBe(
      'Until 10:00 (10:00)',
    );
  });

  it('uses the default when a required placeholder is missing', () => {
    expect(uiText({ 'maintenance.status.active': 'Busy' }, 'maintenance.status.active', { to: '10:00' })).toBe(
      'Maintenance is on until 10:00.',
    );
  });

  it('leaves other braces and dollar signs as typed', () => {
    expect(uiText({ 'maintenance.title': '$& {name}' }, 'maintenance.title')).toBe('$& {name}');
    expect(uiText({}, 'maintenance.status.active', { to: '$&' })).toBe('Maintenance is on until $&.');
  });

  it.each(['constructor', 'toString', '__proto__'])('leaves {%s} as typed, though every object has it', (name) => {
    expect(uiText({ 'maintenance.title': `Work {${name}}` }, 'maintenance.title')).toBe(`Work {${name}}`);
  });
});

describe('toOverrides', () => {
  it('accepts only an object', () => {
    expect(toOverrides({ a: 'b' })).toEqual({ a: 'b' });
    for (const bad of [null, undefined, 'text', ['a']]) expect(toOverrides(bad)).toEqual({});
  });
});
