import { useEffect, useState } from 'react';
import { api } from '@/api/client';
import { API } from '@/api/endpoints';
import type { AppStats } from './types';

/**
 * The application's uptime history, loaded again every 10 seconds and as soon as it goes online or
 * offline. `null` until it arrives.
 *
 * @param name the name in the page address: a new name drops the old application's history
 * @param online `null` while the application is not in the list. Nothing is asked then, because the
 *   server refuses the request for an application that does not exist
 */
export function useApplicationStats(name: string | undefined, appId: number, online: boolean | null): AppStats | null {
  const [stats, setStats] = useState<AppStats | null>(null);

  useEffect(() => {
    setStats(null);
  }, [name]);

  useEffect(() => {
    if (online === null) return;
    let cancelled = false;
    const loadStats = () =>
      api
        .get<AppStats>(API.APPLICATIONS.STATS(appId))
        .then((s) => {
          if (!cancelled) setStats(s);
        })
        .catch(() => {
          // keep whatever we had; the card below shows a fallback
        });
    void loadStats();
    const timer = setInterval(() => void loadStats(), 10000);
    return () => {
      cancelled = true;
      clearInterval(timer);
    };
  }, [online, appId]);

  return stats;
}
