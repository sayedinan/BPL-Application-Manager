import { useEffect, useState, type MutableRefObject } from 'react';
import { api } from '@/api/client';
import { API } from '@/api/endpoints';
import type { HealthLatest } from '@/health/types';
import { subscribeHealth } from '@/lib/liveStream';

/**
 * The latest health reading of every application, for the rows.
 *
 * Readings are pushed over the live connection the moment each check finishes. A first fetch gives the
 * starting values and covers gaps: every 10 seconds while the live connection is down, every 30 while it
 * is up. `appIdsKey` is the IDs joined by commas: it changes only when the set of applications does, so
 * the 5-second list refresh does not restart any of this.
 */
export function useRowHealth(appIdsKey: string, connectedRef: MutableRefObject<boolean>) {
  const [healthById, setHealthById] = useState<Record<number, HealthLatest>>({});
  const [healthLoaded, setHealthLoaded] = useState(false);

  useEffect(() => {
    if (!appIdsKey) return;
    const ids = appIdsKey.split(',').map(Number);
    let cancelled = false;
    let lastFetch = 0;

    async function loadHealth() {
      lastFetch = Date.now();
      const results = await Promise.all(
        ids.map((id) =>
          api
            .get<HealthLatest>(API.APPLICATIONS.HEALTH(id))
            .then((h) => [id, h] as const)
            .catch(() => null),
        ),
      );
      if (cancelled) return;
      setHealthById((prev) => {
        const next = { ...prev };
        for (const r of results) {
          if (r) next[r[0]] = r[1];
        }
        return next;
      });
      setHealthLoaded(true);
    }

    void loadHealth();
    const stops = ids.map((id) =>
      subscribeHealth(id, (health) => setHealthById((prev) => ({ ...prev, [id]: health }))),
    );
    const timer = setInterval(() => {
      const due = connectedRef.current ? 30000 : 10000;
      if (Date.now() - lastFetch >= due - 500) void loadHealth();
    }, 5000);

    return () => {
      cancelled = true;
      clearInterval(timer);
      stops.forEach((stop) => stop());
    };
  }, [appIdsKey, connectedRef]);

  return { healthById, healthLoaded };
}
