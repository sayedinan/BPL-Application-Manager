import { useState } from 'react';
import { api, ApiError } from '@/api/client';
import { API } from '@/api/endpoints';
import type { ApplicationSummary } from '@/app/ApplicationRow';
import { useAuth } from '@/auth/AuthContext';
import { useToast } from '@/components/ui/Toast';
import { useUiText } from '@/lib/uiTextContext';

/** After a start/stop finishes, the row's button is inert this long (ms). */
const COOLDOWN_MS = 1200;

/**
 * Starting and stopping an application from the Dashboard: which one is working, and the cool-down
 * afterwards. Each request carries a new `Idempotency-Key`, so that a repeated one is refused by the server.
 *
 * @param reload loads the list again, before the result is announced
 */
export function useStartStop(reload: () => Promise<void>) {
  const { user } = useAuth();
  const toast = useToast();
  const text = useUiText();
  const [pendingId, setPendingId] = useState<number | null>(null);
  const [pendingAction, setPendingAction] = useState<'start' | 'stop' | null>(null);
  const [cooldownId, setCooldownId] = useState<number | null>(null);

  async function handleStartStop(app: ApplicationSummary, action: 'start' | 'stop') {
    if (!user) return;
    setPendingId(app.id);
    setPendingAction(action);
    try {
      const path = action === 'start' ? API.APPLICATIONS.START(app.id) : API.APPLICATIONS.STOP(app.id);
      const idempotencyKey =
        typeof crypto !== 'undefined' && 'randomUUID' in crypto
          ? crypto.randomUUID()
          : `${Date.now()}-${Math.random()}`;
      await api.post(path, undefined, { headers: { 'Idempotency-Key': idempotencyKey } });
      await reload();
      toast.push(
        'success',
        text(action === 'start' ? 'dashboard.toast.started' : 'dashboard.toast.stopped', { name: app.name }),
      );
    } catch (err) {
      await reload();
      const code = err instanceof ApiError ? err.code : null;
      if (code === 'STATUS_CONFIRMATION_TIMEOUT') {
        toast.push(
          'error',
          `The ${action} script for ${app.name} ran, but the new status wasn't confirmed in time. Check its real state.`,
        );
      } else {
        toast.push(
          'error',
          err instanceof ApiError && (code === 'APPLICATION_BUSY' || code === 'CONFLICT')
            ? err.message
            : `Failed to ${action} ${app.name} — check the server connection and scripts.`,
        );
      }
    } finally {
      setPendingId(null);
      setPendingAction(null);
      // The button swaps Start <-> Stop in the same spot. Keep it inert for a moment
      // so a late second tap on the same spot doesn't immediately undo the action.
      setCooldownId(app.id);
      window.setTimeout(() => setCooldownId((cur) => (cur === app.id ? null : cur)), COOLDOWN_MS);
    }
  }

  return { pendingId, pendingAction, cooldownId, startStop: handleStartStop };
}
