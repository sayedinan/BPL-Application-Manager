// Rules about a health reading: how old it is, whether maintenance is on, and how it is described.
import type { BadgeTone } from '@/components/ui/Badge';
import type { UiText } from '@/lib/uiText';
import type { HealthLatest } from './types';

/** "8s ago", "5m ago", "3h ago", "2d ago"; a dash when there is no time. */
export function timeAgo(iso: string | null | undefined): string {
  if (!iso) return '—';
  const seconds = Math.max(0, Math.floor((Date.now() - new Date(iso).getTime()) / 1000));
  if (seconds < 60) return `${seconds}s ago`;
  const minutes = Math.floor(seconds / 60);
  if (minutes < 60) return `${minutes}m ago`;
  const hours = Math.floor(minutes / 60);
  if (hours < 48) return `${hours}h ago`;
  return `${Math.floor(hours / 24)}d ago`;
}

/** True while a maintenance window set in the dashboard is open (alerts are held back). */
export function maintenanceActive(health: HealthLatest | null | undefined): boolean {
  if (!health?.maintenanceUntil) return false;
  const now = Date.now();
  const start = health.maintenanceStartsAt ? new Date(health.maintenanceStartsAt).getTime() : 0;
  return start <= now && new Date(health.maintenanceUntil).getTime() > now;
}

/** True when a window is set but has not started yet. */
export function maintenanceScheduled(health: HealthLatest | null | undefined): boolean {
  return !!health?.maintenanceStartsAt && new Date(health.maintenanceStartsAt).getTime() > Date.now();
}

/** True when the latest reading is older than a few check intervals, so showing "Healthy" would be stale. */
export function healthIsStale(health: HealthLatest): boolean {
  if (!health.checkedAt) return false;
  const ageSeconds = (Date.now() - new Date(health.checkedAt).getTime()) / 1000;
  return ageSeconds > Math.max(60, 4 * (health.pollIntervalSeconds ?? 10));
}

export interface HealthPresentation {
  tone: BadgeTone;
  label: string;
}

/**
 * One plain-language label and colour for the latest health reading.
 * Business viewers see "Healthy / Degraded / Down", not raw statuses.
 */
export function describeHealth(health: HealthLatest, text: UiText): HealthPresentation {
  // During planned maintenance "Unreachable" would be misleading.
  if (maintenanceActive(health)) return { tone: 'pending', label: text('status.maintenance') };
  if (!health.checkedAt) return { tone: 'pending', label: text('status.checking') };

  // If readings stop arriving, say so instead of showing an old "Healthy".
  if (healthIsStale(health)) return { tone: 'offline', label: text('status.noRecentData') };

  if (health.reachable === false) return { tone: 'error', label: text('status.unreachable') };
  switch (health.status) {
    case 'UP':
      return { tone: 'online', label: text('status.healthy') };
    case 'DEGRADED':
      return { tone: 'pending', label: text('status.degraded') };
    case 'DOWN':
      return { tone: 'error', label: text('status.down') };
    case 'UNKNOWN':
      return { tone: 'offline', label: text('status.unknown') };
    default:
      return { tone: 'error', label: text('status.badResponse') };
  }
}
