import { useTheme } from '@/lib/theme';
import { useUiText } from '@/lib/uiTextContext';

export function ThemeToggle({
  className = 'text-muted hover:bg-sunken hover:text-ink',
}: {
  className?: string;
}): JSX.Element {
  const { theme, toggleTheme } = useTheme();
  const text = useUiText();
  return (
    <button
      type="button"
      onClick={toggleTheme}
      aria-label={theme === 'dark' ? text('theme.toLight') : text('theme.toDark')}
      className={`inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-lg transition-theme ${className}`}
    >
      {theme === 'dark' ? (
        <svg
          width="18"
          height="18"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          strokeWidth="2"
          aria-hidden="true"
        >
          <circle cx="12" cy="12" r="4" />
          <path d="M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4" />
        </svg>
      ) : (
        <svg width="18" height="18" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
          <path d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z" />
        </svg>
      )}
    </button>
  );
}
