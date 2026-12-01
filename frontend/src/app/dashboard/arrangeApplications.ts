// Sorting, filtering and grouping the Dashboard's applications. Pure: no React, easy to test.
import type { ApplicationSummary } from '@/app/ApplicationRow';
import type { Filter } from '@/app/SummaryTiles';
import type { HealthLatest } from '@/health/types';
import { classifyApp, STATE_ORDER, type AppState } from '@/lib/appState';

/** How many applications the attention band names before collapsing to "and N more". */
export const ATTENTION_NAMED = 4;

export interface Row {
  app: ApplicationSummary;
  state: AppState;
}

const needsAttention = (state: AppState) => state === 'offline' || state === 'degraded';

/** Worst state first, then by name. */
const byStateThenName = (a: Row, b: Row) =>
  STATE_ORDER[a.state] - STATE_ORDER[b.state] || a.app.name.localeCompare(b.app.name);

export function arrangeApplications(
  apps: ApplicationSummary[],
  healthById: Record<number, HealthLatest>,
  filter: Filter,
  search: string,
) {
  const rows: Row[] = apps.map((app) => ({ app, state: classifyApp(app, healthById[app.id]) }));
  const attentionRows = rows.filter((r) => needsAttention(r.state)).sort(byStateThenName);
  const counts = {
    all: rows.length,
    attention: attentionRows.length,
    healthy: rows.filter((r) => r.state === 'healthy').length,
    maintenance: rows.filter((r) => r.state === 'maintenance').length,
  };

  const needle = search.trim().toLowerCase();
  const visible = rows
    .filter((r) => {
      if (needle && !r.app.name.toLowerCase().includes(needle)) return false;
      if (filter === 'attention') return needsAttention(r.state);
      if (filter === 'healthy') return r.state === 'healthy';
      if (filter === 'maintenance') return r.state === 'maintenance';
      return true;
    })
    .sort(byStateThenName);

  // With no groups at all, everything goes in one unnamed section.
  const hasGroups = apps.some((a) => a.groupName);
  const sections = new Map<string, Row[]>();
  for (const row of visible) {
    const key = hasGroups ? (row.app.groupName ?? '') : '';
    sections.set(key, [...(sections.get(key) ?? []), row]);
  }
  // Worst-first: a group with something down comes before a healthy one, so a
  // failure is never buried under an alphabetically earlier group. Ungrouped last.
  const worst = (key: string) => Math.min(...(sections.get(key) ?? []).map((r) => STATE_ORDER[r.state]));
  const sectionKeys = [...sections.keys()].sort((a, b) => {
    if (a === '') return 1;
    if (b === '') return -1;
    return worst(a) - worst(b) || a.localeCompare(b);
  });

  /** The numbers beside a group's heading. They count the whole group, not only what the filter shows. */
  function groupSummary(key: string) {
    const members = rows.filter((r) => (r.app.groupName ?? '') === key);
    const hasOffline = members.some((r) => r.state === 'offline');
    const hasDegraded = members.some((r) => r.state === 'degraded');
    return {
      total: members.length,
      healthy: members.filter((r) => r.state === 'healthy').length,
      inMaintenance: members.filter((r) => r.state === 'maintenance').length,
      tone: hasOffline ? 'text-danger' : hasDegraded ? 'text-warn' : 'text-ok',
    };
  }

  return { rows, attentionRows, counts, visible, hasGroups, sections, sectionKeys, groupSummary };
}
