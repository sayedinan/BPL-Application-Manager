import { useUiText } from '@/lib/uiTextContext';

/** Small chevron that opens or closes a metric's history graph. */
export function HistoryToggle({
  open,
  onClick,
  label,
}: {
  open: boolean;
  onClick: () => void;
  label: string;
}): JSX.Element {
  const text = useUiText();
  return (
    <button
      type="button"
      onClick={onClick}
      aria-expanded={open}
      aria-label={text(open ? 'health.history.hide' : 'health.history.show', { metric: label })}
      title={text(open ? 'health.history.hideHint' : 'health.history.showHint')}
      className="inline-flex h-7 w-7 items-center justify-center rounded text-muted hover:bg-rule/60"
    >
      <svg
        viewBox="0 0 20 20"
        fill="currentColor"
        className={`h-4 w-4 transition-transform ${open ? 'rotate-180' : ''}`}
        aria-hidden="true"
      >
        <path
          fillRule="evenodd"
          d="M5.23 7.21a.75.75 0 011.06.02L10 11.17l3.71-3.94a.75.75 0 111.08 1.04l-4.25 4.5a.75.75 0 01-1.08 0l-4.25-4.5a.75.75 0 01.02-1.06z"
          clipRule="evenodd"
        />
      </svg>
    </button>
  );
}
