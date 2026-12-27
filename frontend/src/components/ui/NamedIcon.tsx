/** The icons a database row can choose by name. */
const PATHS = new Map([
  [
    'wrench',
    'M14.7 6.3a1 1 0 0 0 0 1.4l1.6 1.6a1 1 0 0 0 1.4 0l3.77-3.77a6 6 0 0 1-7.94 7.94l-6.91 6.91a2.12 2.12 0 0 1-3-3l6.91-6.91a6 6 0 0 1 7.94-7.94z',
  ],
  ['clock', 'M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18M12 7v5l3 2'],
  ['calendar', 'M4 5h16v16H4zM4 10h16M8 3v4M16 3v4'],
  ['warning', 'M12 3L2 21h20zM12 10v5M12 18h.01'],
  ['info', 'M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18M12 11v5M12 8h.01'],
  ['dashboard', 'M3 3h8v8H3zM13 3h8v5h-8zM13 10h8v11h-8zM3 13h8v8H3z'],
  ['list', 'M4 6h16M4 12h16M4 18h10'],
  ['server', 'M3 4h18v6H3zM3 14h18v6H3zM7 7h.01M7 17h.01'],
  [
    'users',
    'M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8M22 21v-2a4 4 0 0 0-3-3.9M16 3.1a4 4 0 0 1 0 7.8',
  ],
  ['check', 'M5 12.5l4.5 4.5L19 7.5'],
  ['alert', 'M12 4l9 16H3zM12 10v4M12 17h.01'],
  ['tool', 'M14.7 6.3a4 4 0 0 0-5.4 5.2L4 16.8 7.2 20l5.3-5.3a4 4 0 0 0 5.2-5.4l-2.6 2.6-2.7-.5-.5-2.7z'],
  ['home', 'M3 11l9-8 9 8M5 9.5V21h14V9.5M10 21v-6h4v6'],
  ['folder', 'M3 5h6l2 3h10v11H3z'],
  ['shield', 'M12 3l8 3v6c0 4.5-3.2 7.8-8 9-4.8-1.2-8-4.5-8-9V6z'],
  ['lock', 'M5 11h14v10H5zM8 11V7a4 4 0 0 1 8 0v4'],
  ['bell', 'M6 9a6 6 0 0 1 12 0c0 6 2.5 8 2.5 8h-17S6 15 6 9M10 20.5a2.2 2.2 0 0 0 4 0'],
  ['chart', 'M4 4v16h16M8 16v-4M12 16V8M16 16v-6'],
  ['globe', 'M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18M3 12h18M12 3c3 2.7 4 5.7 4 9s-1 6.3-4 9c-3-2.7-4-5.7-4-9s1-6.3 4-9'],
  ['star', 'M12 3l2.8 5.7 6.2.9-4.5 4.4 1.1 6.2L12 17.3l-5.6 2.9 1.1-6.2L3 9.6l6.2-.9z'],
]);

/** Decoration beside text. For a name that is not in the list it draws `fallback`, or nothing. */
export function NamedIcon({
  name,
  fallback = '',
  size = 18,
  strokeWidth = 2,
}: {
  name: string;
  fallback?: string;
  size?: number;
  strokeWidth?: number;
}): JSX.Element | null {
  const path = PATHS.get(name) ?? PATHS.get(fallback);
  if (!path) return null;
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={strokeWidth}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
      className="shrink-0"
    >
      <path d={path} />
    </svg>
  );
}
