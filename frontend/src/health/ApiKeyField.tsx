import { Button } from '@/components/ui/Button';
import { PasswordInput } from '@/components/ui/PasswordInput';
import { useUiText } from '@/lib/uiTextContext';
const hintClass = 'mt-1 text-xs text-muted';

interface ApiKeyFieldProps {
  value: string;
  /** True if the server already holds a key. It is never sent back, so only that fact is known. */
  hasApiKey: boolean;
  removeKey: boolean;
  /** A key made by "Generate": shown in full once, so that it can be copied. */
  generatedKey: string | null;
  copied: boolean;
  onChange: (value: string) => void;
  onRemoveChange: (remove: boolean) => void;
  onGenerate: () => void;
  onCopy: () => void;
}

/** The API key box with its "generate", "remove" and "copy" helpers. */
export function ApiKeyField({
  value: apiKey,
  hasApiKey,
  removeKey,
  generatedKey,
  copied,
  onChange,
  onRemoveChange,
  onGenerate,
  onCopy,
}: ApiKeyFieldProps): JSX.Element {
  const text = useUiText();
  return (
    <div>
      <div className="mb-1 flex items-center justify-between gap-2">
        <label className="text-sm font-medium text-ink" htmlFor="health-key">
          {text('healthSettings.label.apiKey')}
        </label>
        <button type="button" onClick={onGenerate} className="text-xs font-medium text-accent hover:underline">
          {text('healthSettings.button.generate')}
        </button>
      </div>
      <PasswordInput
        id="health-key"
        value={apiKey}
        onChange={(e) => onChange(e.target.value)}
        placeholder={hasApiKey ? 'A key is saved — leave blank to keep it' : text('healthSettings.placeholder.apiKey')}
        autoComplete="new-password"
      />
      {hasApiKey && (
        <label className="mt-2 flex items-center gap-2 text-xs text-ink">
          <input type="checkbox" checked={removeKey} onChange={(e) => onRemoveChange(e.target.checked)} />
          {text('healthSettings.label.removeKey')}
        </label>
      )}
      {generatedKey && apiKey === generatedKey && (
        <div className="mt-2 rounded-lg border border-rule bg-sunken p-3">
          <code className="block break-all text-xs text-ink">{generatedKey}</code>
          <div className="mt-2 flex items-center justify-between gap-2">
            <p className="text-xs text-muted">
              Copy it now and give it to the application's team: after you save, it can't be shown again.
            </p>
            <Button size="sm" variant="secondary" onClick={onCopy}>
              {copied ? text('healthSettings.button.copied') : text('healthSettings.button.copy')}
            </Button>
          </div>
        </div>
      )}
      <p className={hintClass}>Sent as the X-API-Key header. It is stored encrypted and never shown again.</p>
    </div>
  );
}
