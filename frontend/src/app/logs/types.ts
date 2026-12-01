// What the log viewer receives, and its limits.
import type { AuditLogRow } from '@/app/auditFormat';

/** One stored line of an application's log. */
export interface LogLineRow {
  line_number: number;
  content: string;
  captured_at: string;
}

export interface ApplicationSummary {
  id: number;
  name: string;
}

/** The application log of one application, or the audit log of everyone. */
export type LogSource = 'application' | 'audit';

/** The audit endpoint returns at most this many rows per request. */
export const AUDIT_PAGE_SIZE = 500;

/** The server keeps this many lines per application; the page keeps no more. */
export const MAX_LOG_LINES = 500;

export type { AuditLogRow };
