import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { UiTextContext } from '@/lib/uiTextContext';
import { SummaryTiles, type Filter } from './SummaryTiles';

const counts: Record<Filter, number> = { all: 5, attention: 2, healthy: 3, maintenance: 0 };
const tiles = () => within(screen.getByRole('group', { name: 'Filter applications' })).getAllByRole('button');

afterEach(cleanup);

describe('SummaryTiles', () => {
  it('shows four toggle buttons with their counts, marking the active one', () => {
    render(<SummaryTiles counts={counts} active="attention" onSelect={() => {}} />);
    expect(tiles().map((b) => b.textContent)).toEqual(['Applications5', 'Healthy3', 'Need attention2', 'Maintenance0']);
    expect(tiles().map((b) => b.getAttribute('aria-pressed'))).toEqual(['false', 'false', 'true', 'false']);
  });

  it('selects an inactive tile', () => {
    const onSelect = vi.fn();
    render(<SummaryTiles counts={counts} active="all" onSelect={onSelect} />);
    fireEvent.click(tiles()[1]);
    expect(onSelect).toHaveBeenCalledWith('healthy');
  });

  it('filters the same way when a tile is renamed in the database', () => {
    const icon = () => tiles()[1].querySelector('path')?.getAttribute('d');
    const onSelect = vi.fn();
    render(<SummaryTiles counts={counts} active="all" onSelect={onSelect} />);
    const defaultIcon = icon();
    cleanup();

    render(
      <UiTextContext.Provider value={{ 'tile.healthy': 'All good', 'icon.tile.healthy': 'shield' }}>
        <SummaryTiles counts={counts} active="all" onSelect={onSelect} />
      </UiTextContext.Provider>,
    );
    expect(tiles().map((b) => b.textContent)).toEqual([
      'Applications5',
      'All good3',
      'Need attention2',
      'Maintenance0',
    ]);
    expect(icon()).toBeTruthy();
    expect(icon()).not.toBe(defaultIcon);
    fireEvent.click(tiles()[1]);
    expect(onSelect).toHaveBeenCalledWith('healthy');
  });

  it('renames the filter group', () => {
    const onSelect = vi.fn();
    render(
      <UiTextContext.Provider value={{ 'dashboard.filter.label': 'Show only' }}>
        <SummaryTiles counts={counts} active="all" onSelect={onSelect} />
      </UiTextContext.Provider>,
    );

    fireEvent.click(within(screen.getByRole('group', { name: 'Show only' })).getAllByRole('button')[1]);

    expect(onSelect).toHaveBeenCalledWith('healthy');
  });

  it('goes back to all when the active tile is clicked again', () => {
    const onSelect = vi.fn();
    render(<SummaryTiles counts={counts} active="healthy" onSelect={onSelect} />);
    fireEvent.click(tiles()[1]);
    expect(onSelect).toHaveBeenCalledWith('all');
  });
});
