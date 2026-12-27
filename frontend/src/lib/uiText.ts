/**
 * Text and icon names that the `ui_override` table can replace, with their defaults.
 *
 * A key is stored in the database, so do not rename one after release. An override must contain every
 * placeholder its default has, such as {to}.
 */
const DEFAULTS = {
  'maintenance.title': 'Maintenance',
  'maintenance.icon': '', // a name from NamedIcon, or no icon
  'maintenance.intro':
    "Choose when maintenance starts and ends. Between those times this application's offline and online alerts " +
    '(email and SMS) are held back. Changes are still recorded in the audit log, and if it is still offline when ' +
    'maintenance ends, the alert is sent then.',
  'maintenance.status.active': 'Maintenance is on until {to}.',
  'maintenance.status.scheduled': 'Maintenance is scheduled from {from} to {to}.',
  'maintenance.label.from': 'From',
  'maintenance.label.to': 'To',
  'maintenance.label.note': 'Note (optional)',
  'maintenance.placeholder.note': 'Choose or type a note',
  'maintenance.button.end': 'End maintenance now',
  'maintenance.button.cancelScheduled': 'Cancel scheduled maintenance',
  'maintenance.button.cancel': 'Cancel',
  'maintenance.button.update': 'Update',
  'maintenance.button.save': 'Save maintenance',
} as const;

const MAX_LENGTH = 500; // matches the database column
const PLACEHOLDER = /\{(\w+)\}/g;

export type UiTextKey = keyof typeof DEFAULTS;
export type UiOverrides = Record<string, unknown>;

/** The server's answer as overrides, or none when it is not an object. */
export function toOverrides(answer: unknown): UiOverrides {
  return typeof answer === 'object' && answer !== null && !Array.isArray(answer) ? (answer as UiOverrides) : {};
}

function isUsable(override: unknown, fallback: string): override is string {
  return (
    typeof override === 'string' &&
    override.trim() !== '' &&
    [...override].length <= MAX_LENGTH && // whole characters: an emoji has length 2
    (fallback.match(PLACEHOLDER) ?? []).every((placeholder) => override.includes(placeholder))
  );
}

/** The override for `key`, or the default when there is no usable one, with `values` filled in. */
export function uiText(overrides: UiOverrides, key: UiTextKey, values: Record<string, string> = {}): string {
  const fallback = DEFAULTS[key];
  const override = overrides[key];
  const text = isUsable(override, fallback) ? override : fallback;
  return text.replace(PLACEHOLDER, (placeholder, name: string) => values[name] ?? placeholder);
}
