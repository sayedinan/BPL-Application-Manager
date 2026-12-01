import { useEffect, type Dispatch, type SetStateAction } from 'react';
import type { ApplicationSummary } from '@/app/ApplicationRow';
import { subscribeStatus } from '@/lib/liveStream';

/**
 * Moves a row to Online or Offline the moment the server says so, over the tab's shared live connection,
 * one topic per application. The server only lets a viewer join the topics of applications they may see.
 * This is additive to the list refresh, which stays as the safety net.
 */
export function useLiveStatus(appIdsKey: string, setApps: Dispatch<SetStateAction<ApplicationSummary[]>>): void {
  useEffect(() => {
    if (!appIdsKey) return;
    const stops = appIdsKey
      .split(',')
      .map(Number)
      .map((id) =>
        subscribeStatus(id, (event) =>
          setApps((prev) =>
            prev.map((a) =>
              a.id === event.applicationId
                ? { ...a, online: event.online, startedAt: event.online ? event.transitionedAt : null }
                : a,
            ),
          ),
        ),
      );
    return () => stops.forEach((stop) => stop());
  }, [appIdsKey, setApps]);
}
