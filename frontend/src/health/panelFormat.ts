// How the health panel writes values and decides what to trust.

// Long ranges change slowly and cost the server more to compute, so they
// refresh less often.
export function historyRefreshMs(hours: number): number {
  if (hours <= 1) return 30000;
  if (hours <= 24) return 60000;
  return 300000;
}

export function formatDuration(totalSeconds: number): string {
  const t = Math.max(0, Math.floor(totalSeconds));
  const d = Math.floor(t / 86400);
  const h = Math.floor((t % 86400) / 3600);
  const m = Math.floor((t % 3600) / 60);
  const s = t % 60;
  return `${d}d ${h}h ${m}m ${s}s`;
}

export function formatWhen(iso: string | null | undefined): string {
  return iso ? new Date(iso).toLocaleString() : '—';
}

// Links come from the monitored application, so only plain web links are
// made clickable.
export function safeHref(url: string | undefined): string | null {
  return url && /^https?:\/\//i.test(url) ? url : null;
}
