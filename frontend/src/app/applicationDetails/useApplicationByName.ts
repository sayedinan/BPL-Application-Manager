import { useEffect, useState } from 'react';
import { api, ApiError } from '@/api/client';
import { API } from '@/api/endpoints';
import { findAppByName } from '@/lib/appRoute';
import type { ApplicationSummary } from './types';

const REFRESH_MS = 5000;

/**
 * The application with this name, loaded again every 5 seconds.
 *
 * `app` is `undefined` while loading, and `null` if the list does not have it: it was deleted, or the
 * viewer is not assigned to it.
 */
export function useApplicationByName(name: string | undefined) {
  const [app, setApp] = useState<ApplicationSummary | null | undefined>(undefined);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    // Navigating from one application to another: drop the old one's data
    // so it never flashes under the new name.
    setApp(undefined);
    // Set when the name changes or the page closes: an answer that arrives after that is for another page.
    let stale = false;
    async function loadApp() {
      try {
        const list = await api.get<ApplicationSummary[]>(API.APPLICATIONS.LIST);
        if (stale) return;
        setApp(findAppByName(list, name) ?? null);
        setError(null);
      } catch (err) {
        if (stale) return;
        setError(err instanceof ApiError ? err.message : 'Failed to load the application.');
      }
    }
    void loadApp();
    const timer = setInterval(() => void loadApp(), REFRESH_MS);
    return () => {
      stale = true;
      clearInterval(timer);
    };
  }, [name]);

  return { app, error };
}
