import { inputClass } from './formStyles';

/**
 * The phone number box. The stored number is `8801` followed by 9 digits: `8801` is shown as fixed
 * text, and `digits` holds only the 9 the user types.
 */
export function PhoneInput({
  digits,
  onChange,
  required,
}: {
  digits: string;
  onChange: (digits: string) => void;
  required?: boolean;
}): JSX.Element {
  return (
    <div className="flex items-center gap-2">
      <span className="rounded-lg border border-rule bg-sunken px-3 py-2 text-sm text-muted">8801</span>
      <input
        type="tel"
        inputMode="numeric"
        value={digits}
        onChange={(e) => onChange(e.target.value.replace(/\D/g, '').slice(0, 9))}
        placeholder="XXXXXXXXX"
        maxLength={9}
        className={inputClass}
        required={required}
      />
    </div>
  );
}
