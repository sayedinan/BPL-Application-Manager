// The wording and the rules behind the health badge and the maintenance state.
import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { describeHealth, healthIsStale, maintenanceActive, maintenanceScheduled, timeAgo } from './healthState';
import { HealthBadge } from './HealthBadge';
import { uiText } from '@/lib/uiText';
import { UiTextContext } from '@/lib/uiTextContext';
import type { HealthLatest } from './types';

const NOW = new Date('2026-03-01T12:00:00Z');
const ago = (seconds: number) => new Date(NOW.getTime() - seconds * 1000).toISOString();
const reading = (more: Partial<HealthLatest> = {}): HealthLatest => ({
  monitored: true,
  checkedAt: ago(5),
  reachable: true,
  status: 'UP',
  pollIntervalSeconds: 10,
  ...more,
});

beforeEach(() => {
  vi.useFakeTimers();
  vi.setSystemTime(NOW);
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
});

describe('timeAgo', () => {
  it.each([
    [0, '0s ago'],
    [59, '59s ago'],
    [60, '1m ago'],
    [3599, '59m ago'],
    [3600, '1h ago'],
    [48 * 3600 - 1, '47h ago'],
    [48 * 3600, '2d ago'],
    [-30, '0s ago'],
  ])('writes %i seconds as %s', (seconds, text) => {
    expect(timeAgo(ago(seconds))).toBe(text);
  });

  it('writes a dash when there is no time', () => {
    expect(timeAgo(null)).toBe('—');
    expect(timeAgo(undefined)).toBe('—');
  });
});

describe('maintenance', () => {
  const window = (startsInSeconds: number | null, endsInSeconds: number | null) =>
    reading({
      maintenanceStartsAt: startsInSeconds === null ? null : ago(-startsInSeconds),
      maintenanceUntil: endsInSeconds === null ? null : ago(-endsInSeconds),
    });

  it('is active between its start and its end', () => {
    expect(maintenanceActive(window(-60, 60))).toBe(true);
    expect(maintenanceActive(window(0, 60))).toBe(true);
    expect(maintenanceActive(window(null, 60))).toBe(true);
  });

  it('is not active before the start, at the end or without an end', () => {
    expect(maintenanceActive(window(60, 120))).toBe(false);
    expect(maintenanceActive(window(-60, 0))).toBe(false);
    expect(maintenanceActive(window(-60, null))).toBe(false);
    expect(maintenanceActive(null)).toBe(false);
  });

  it('is scheduled only before the start', () => {
    expect(maintenanceScheduled(window(60, 120))).toBe(true);
    expect(maintenanceScheduled(window(0, 120))).toBe(false);
    expect(maintenanceScheduled(window(-60, 60))).toBe(false);
    expect(maintenanceScheduled(window(null, 60))).toBe(false);
  });
});

describe('describeHealth', () => {
  it.each([
    [reading({ status: 'UP' }), 'online', 'Healthy'],
    [reading({ status: 'DEGRADED' }), 'pending', 'Degraded'],
    [reading({ status: 'DOWN' }), 'error', 'Down'],
    [reading({ status: 'UNKNOWN' }), 'offline', 'Unknown'],
    [reading({ status: null }), 'error', 'Bad response'],
    [reading({ reachable: false, status: null }), 'error', 'Unreachable'],
    [reading({ checkedAt: null }), 'pending', 'Checking…'],
    [reading({ checkedAt: ago(61) }), 'offline', 'No recent data'],
    [reading({ maintenanceUntil: ago(-60), reachable: false }), 'pending', 'Maintenance'],
  ])('describes reading %# with tone %s and label %s', (health, tone, label) => {
    expect(describeHealth(health, (key) => uiText({}, key))).toEqual({ tone, label });
  });

  it('calls a reading old after four check intervals, and at least a minute', () => {
    expect(healthIsStale(reading({ checkedAt: ago(60), pollIntervalSeconds: 10 }))).toBe(false);
    expect(healthIsStale(reading({ checkedAt: ago(61), pollIntervalSeconds: 10 }))).toBe(true);
    expect(healthIsStale(reading({ checkedAt: ago(120), pollIntervalSeconds: 30 }))).toBe(false);
    expect(healthIsStale(reading({ checkedAt: ago(121), pollIntervalSeconds: 30 }))).toBe(true);
    expect(healthIsStale(reading({ checkedAt: null }))).toBe(false);
  });

  it('is drawn as a badge', () => {
    render(<HealthBadge health={reading({ status: 'DEGRADED' })} />);

    expect(screen.getByText('Degraded')).toBeTruthy();
  });

  it('shows the name from the database', () => {
    render(
      <UiTextContext.Provider value={{ 'status.degraded': 'Slow' }}>
        <HealthBadge health={reading({ status: 'DEGRADED' })} />
      </UiTextContext.Provider>,
    );

    expect(screen.getByText('Slow')).toBeTruthy();
  });
});

describe('renamed health labels', () => {
  it.each([
    ['status.checking', reading({ checkedAt: null })],
    ['status.noRecentData', reading({ checkedAt: ago(61) })],
    ['status.unreachable', reading({ reachable: false, status: null })],
    ['status.down', reading({ status: 'DOWN' })],
    ['status.unknown', reading({ status: 'UNKNOWN' })],
    ['status.badResponse', reading({ status: null })],
  ])('renames %s without changing its tone', (key, health) => {
    const shown = (overrides: Record<string, string>) => {
      const { container } = render(
        <UiTextContext.Provider value={overrides}>
          <HealthBadge health={health} />
        </UiTextContext.Provider>,
      );
      const badge = container.firstElementChild!;
      const result = { label: badge.textContent, className: badge.className };
      cleanup();
      return result;
    };
    const before = shown({});

    const after = shown({ [key]: 'Renamed' });

    expect(after).toEqual({ label: 'Renamed', className: before.className });
  });
});
