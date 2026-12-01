// Checks and error messages shared by the new-user and edit-user forms.
import { ApiError } from '@/api/client';

export const EMAIL_REGEX = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

export function describeApiError(err: unknown, fallback: string): string {
  if (!(err instanceof ApiError)) return fallback;
  const d = err.details;
  if (d && typeof d === 'object') {
    const parts = Object.entries(d as Record<string, unknown>).map(([field, msg]) => `${field}: ${String(msg)}`);
    if (parts.length > 0) return `${err.message} (${parts.join('; ')})`;
  }
  return err.message;
}

// Turns a server error into { fieldName: message } so each message can be
// shown right under its input. Returns null if nothing maps to a field.
export function fieldErrorsFrom(err: unknown): Record<string, string> | null {
  if (!(err instanceof ApiError)) return null;
  if (err.code === 'DUPLICATE_NAME') return { username: 'This username is already taken.' };
  const d = err.details;
  if (!d || typeof d !== 'object') return null;
  const labels: Record<string, string> = {
    fullName: 'Full name',
    username: 'Username',
    email: 'Email',
    phoneNumber: 'Phone number',
  };
  const out: Record<string, string> = {};
  for (const [field, msg] of Object.entries(d as Record<string, unknown>)) {
    if (!labels[field]) continue;
    const text = String(msg);
    out[field] = /blank|null|empty/i.test(text) ? `${labels[field]} is required.` : text;
  }
  return Object.keys(out).length > 0 ? out : null;
}
