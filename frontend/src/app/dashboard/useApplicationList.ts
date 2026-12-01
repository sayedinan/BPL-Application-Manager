import { useEffect, useState } from 'react';
import { api, ApiError } from '@/api/client';
import { API } from '@/api/endpoints';
import type { ApplicationSummary } from '@/app/ApplicationRow';

const REFRESH_MS = 5000;

/**
 * The applications the signed-in user may see, loaded again every 5 seconds. Live status events
 * (`setApps`) change a row at once, and this refresh stays as the safety net.
 */
export function useApplicationList() {
  const [apps, setApps] = useState<ApplicationSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  async function loadApplications() {
    try {
      const list = await api.get<ApplicationSummary[]>(API.APPLICATIONS.LIST);
      setApps(list);
      setError(null);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load applications.');
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    void loadApplications();
    const interval = setInterval(() => void loadApplications(), REFRESH_MS);
    return () => clearInterval(interval);
  }, []);

  return { apps, setApps, loading, setLoading, error, reload: loadApplications };
}
