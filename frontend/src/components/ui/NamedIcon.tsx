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
]);

/** Decoration beside text. Draws nothing for a name that is not in the list. */
export function NamedIcon({ name }: { name: string }): JSX.Element | null {
  const path = PATHS.get(name);
  if (!path) return null;
  return (
    <svg
      width="18"
      height="18"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
      className="shrink-0"
    >
      <path d={path} />
    </svg>
  );
}
