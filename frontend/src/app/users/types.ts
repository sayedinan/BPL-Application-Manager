// What the Users page knows about accounts, and how roles are shown.
import type { BadgeTone } from '@/components/ui/Badge';
import type { Role } from '@/auth/AuthContext';

/** One account as `GET /users` sends it. */
export interface User {
  id: string;
  username: string;
  full_name: string | null;
  role: Role;
  email: string | null;
  phone_number: string | null;
  must_change_password: boolean;
  created_at: string;
  assignedApplicationIds: number[];
  online?: boolean;
}

export interface Application {
  id: number;
  name: string;
}

export function roleTone(role: Role): BadgeTone {
  if (role === 'SYS_ADMIN') return 'error';
  if (role === 'ADMIN') return 'neutral';
  return 'offline';
}

export function roleLabel(role: Role): string {
  if (role === 'SYS_ADMIN') return 'Sys.Admin';
  if (role === 'ADMIN') return 'Admin';
  return 'User';
}
