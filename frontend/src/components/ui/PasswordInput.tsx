import { useState, type InputHTMLAttributes } from 'react';
import { CONTROL } from '@/components/ui/Field';
import { useUiText } from '@/lib/uiTextContext';

interface PasswordInputProps extends Omit<InputHTMLAttributes<HTMLInputElement>, 'type' | 'className'> {
  /** Classes for the outer wrapper, e.g. a top margin. */
  className?: string;
}

/**
 * Password field with an always-visible show/hide eye. The value is masked again as soon as
 * focus leaves both the input and the eye. Must not sit inside a <label>: a label containing
 * a button would toggle the eye when the label text is clicked.
 */
export function PasswordInput({ className = '', disabled, ...inputProps }: PasswordInputProps): JSX.Element {
  const [visible, setVisible] = useState(false);
  const text = useUiText();

  return (
    <div
      className={`relative ${className}`}
      onBlur={(e) => {
        if (!e.currentTarget.contains(e.relatedTarget)) setVisible(false);
      }}
    >
      <input {...inputProps} type={visible ? 'text' : 'password'} disabled={disabled} className={`${CONTROL} pr-10`} />
      <button
        type="button"
        onClick={() => setVisible((v) => !v)}
        disabled={disabled}
        aria-label={visible ? text('passwordField.hide') : text('passwordField.show')}
        aria-pressed={visible}
        className="absolute inset-y-0 right-0 flex w-10 items-center justify-center text-muted hover:text-ink disabled:opacity-50"
      >
        <svg
          viewBox="0 0 24 24"
          className="h-5 w-5"
          fill="none"
          stroke="currentColor"
          strokeWidth={2}
          strokeLinecap="round"
          strokeLinejoin="round"
          aria-hidden="true"
        >
          <path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12z" />
          <circle cx="12" cy="12" r="3" />
          {visible && <path d="M3 3l18 18" />}
        </svg>
      </button>
    </div>
  );
}
