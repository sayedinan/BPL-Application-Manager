import { useUiText } from '@/lib/uiTextContext';

export function JumpToLatest({ onClick }: { onClick: () => void }) {
  const text = useUiText();
  return (
    <button
      onClick={onClick}
      className="absolute bottom-3 left-1/2 inline-flex -translate-x-1/2 items-center gap-1.5 rounded-full bg-brand-600 px-3 py-1.5 text-xs font-medium text-white shadow-popover transition-theme hover:bg-brand-700"
    >
      <svg
        width="12"
        height="12"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        strokeWidth="2.5"
        strokeLinecap="round"
        strokeLinejoin="round"
        aria-hidden="true"
      >
        <path d="M12 5v14M6 13l6 6 6-6" />
      </svg>
      {text('logFeed.button.latest')}
    </button>
  );
}
