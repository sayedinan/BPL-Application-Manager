import { useEffect, useId, useRef, useState, type KeyboardEvent } from 'react';
import { CONTROL } from '@/components/ui/Field';

interface SuggestInputProps {
  id: string;
  value: string;
  onChange: (value: string) => void;
  suggestions: string[];
  placeholder?: string;
  maxLength?: number;
}

interface Placement {
  left: number;
  width: number;
  maxHeight: number;
  top?: number;
  bottom?: number;
}

const GAP = 4;
const MAX_LIST_HEIGHT = 224;
const OPTION_HEIGHT = 36;
const LIST_PADDING = 10;

/** Below the input when the list fits there, otherwise on the side with more room. */
function placeList(input: HTMLElement, optionCount: number): Placement {
  const rect = input.getBoundingClientRect();
  const wanted = Math.min(MAX_LIST_HEIGHT, optionCount * OPTION_HEIGHT + LIST_PADDING);
  const below = window.innerHeight - rect.bottom - GAP * 2;
  const above = rect.top - GAP * 2;
  const side = { left: rect.left, width: rect.width };
  return below >= wanted || below >= above
    ? { ...side, top: rect.bottom + GAP, maxHeight: Math.min(MAX_LIST_HEIGHT, below) }
    : { ...side, bottom: window.innerHeight - rect.top + GAP, maxHeight: Math.min(MAX_LIST_HEIGHT, above) };
}

/**
 * A text input with a list of suggestions. Any text is allowed.
 *
 * Not Headless UI's Combobox: there, Tab replaces the typed text with the highlighted option.
 */
export function SuggestInput({
  id,
  value,
  onChange,
  suggestions,
  placeholder,
  maxLength,
}: SuggestInputProps): JSX.Element {
  const listId = useId();
  const inputRef = useRef<HTMLInputElement>(null);
  const listRef = useRef<HTMLUListElement>(null);
  const [placement, setPlacement] = useState<Placement | null>(null);
  const [filtering, setFiltering] = useState(false);
  const [active, setActive] = useState(-1);

  const query = value.trim().toLowerCase();
  const options = filtering ? suggestions.filter((s) => s.toLowerCase().includes(query)) : suggestions;
  const open = placement !== null && options.length > 0;

  function show(filter: boolean) {
    if (!inputRef.current) return;
    setPlacement(placeList(inputRef.current, suggestions.length));
    setFiltering(filter);
    setActive(-1);
  }

  function close() {
    setPlacement(null);
    setActive(-1);
  }

  function pick(option: string) {
    onChange(option);
    close();
  }

  // The list is placed once, on opening, so close it when the page moves under it.
  useEffect(() => {
    if (!open) return;
    const onScroll = (e: Event) => {
      if (e.target !== listRef.current) close();
    };
    window.addEventListener('scroll', onScroll, true);
    window.addEventListener('resize', close);
    return () => {
      window.removeEventListener('scroll', onScroll, true);
      window.removeEventListener('resize', close);
    };
  }, [open]);

  useEffect(() => {
    if (active >= 0) listRef.current?.children[active]?.scrollIntoView?.({ block: 'nearest' });
  }, [active]);

  function onKeyDown(e: KeyboardEvent<HTMLInputElement>) {
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
      if (suggestions.length === 0) return;
      e.preventDefault();
      if (!open) {
        show(false);
      } else if (e.key === 'ArrowDown') {
        setActive((active + 1) % options.length);
      } else {
        setActive(active <= 0 ? options.length - 1 : active - 1);
      }
    } else if (e.key === 'Enter' && open && active >= 0) {
      e.preventDefault();
      pick(options[active]!);
    } else if (e.key === 'Escape' && open) {
      e.preventDefault(); // close only the list, not the dialog around it
      close();
    }
  }

  return (
    <div className="relative">
      <input
        ref={inputRef}
        id={id}
        role="combobox"
        aria-autocomplete="list"
        aria-expanded={open}
        aria-controls={open ? listId : undefined}
        aria-activedescendant={open && active >= 0 ? `${listId}-${active}` : undefined}
        className={`${CONTROL} ${suggestions.length > 0 ? 'pr-10' : ''}`}
        value={value}
        maxLength={maxLength}
        placeholder={placeholder}
        autoComplete="off"
        onChange={(e) => {
          onChange(e.target.value);
          show(true);
        }}
        onClick={() => !open && show(false)}
        onKeyDown={onKeyDown}
        onBlur={close}
      />

      {suggestions.length > 0 && (
        <button
          type="button"
          tabIndex={-1}
          aria-label={open ? 'Hide suggestions' : 'Show suggestions'}
          // Keeps focus in the input, whose blur would close the list.
          onMouseDown={(e) => e.preventDefault()}
          onClick={() => {
            inputRef.current?.focus();
            if (open) close();
            else show(false);
          }}
          className="absolute inset-y-0 right-0 flex w-10 items-center justify-center rounded-r-lg text-muted hover:text-ink"
        >
          <svg
            width="16"
            height="16"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            strokeWidth="2"
            aria-hidden="true"
            className={`transition-transform ${open ? 'rotate-180' : ''}`}
          >
            <path d="M6 9l6 6 6-6" />
          </svg>
        </button>
      )}

      {open && (
        <ul
          ref={listRef}
          id={listId}
          role="listbox"
          aria-label="Suggestions"
          // Fixed, so the dialog's own scroll area does not cut the list off.
          style={placement}
          className="fixed z-50 overflow-y-auto rounded-lg border border-field bg-panel p-1 shadow-popover"
          onMouseDown={(e) => e.preventDefault()}
        >
          {options.map((option, i) => (
            <li
              key={option}
              id={`${listId}-${i}`}
              role="option"
              aria-selected={option === value}
              onMouseEnter={() => setActive(i)}
              onClick={() => pick(option)}
              className={`flex cursor-pointer items-center justify-between gap-3 rounded-md px-2.5 py-2 text-sm text-ink ${
                i === active ? 'bg-accent/20' : ''
              }`}
            >
              <span className="min-w-0 break-words">{option}</span>
              {option === value && (
                <svg
                  width="16"
                  height="16"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="2"
                  aria-hidden="true"
                  className="shrink-0 text-accent"
                >
                  <path d="M5 13l4 4L19 7" />
                </svg>
              )}
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
