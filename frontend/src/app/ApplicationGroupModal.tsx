import { CONTROL } from '@/components/ui/Field';
import { useState } from 'react';
import { api, ApiError } from '@/api/client';
import { API } from '@/api/endpoints';
import { Alert } from '@/components/ui/Alert';
import { Button } from '@/components/ui/Button';
import { Modal } from '@/components/ui/Modal';
import { useUiText } from '@/lib/uiTextContext';

const MAX_LENGTH = 60;

const inputClass = CONTROL;

export function ApplicationGroupModal({
  applicationId,
  applicationName,
  currentGroup,
  existingGroups,
  onClose,
  onSaved,
}: {
  applicationId: number;
  applicationName: string;
  currentGroup: string | null;
  existingGroups: string[];
  onClose: () => void;
  onSaved: () => void;
}): JSX.Element {
  const text = useUiText();
  const [group, setGroup] = useState(currentGroup ?? '');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function save(value: string) {
    setError(null);
    setBusy(true);
    try {
      await api.put(API.APPLICATIONS.GROUP(applicationId), { groupName: value.trim() || undefined });
      onSaved();
      onClose();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'The group could not be saved.');
    } finally {
      setBusy(false);
    }
  }

  return (
    <Modal onClose={onClose} widthClass="max-w-md">
      <div className="border-b border-rule px-6 py-4 pr-14">
        <h2 className="text-lg font-semibold text-ink">{text('applicationGroup.title')}</h2>
        <p className="mt-1 text-xs text-muted">{applicationName}</p>
      </div>

      <div className="space-y-4 p-6">
        {error && <Alert>{error}</Alert>}

        <p className="text-sm text-ink">{text('applicationGroup.intro')}</p>

        <div>
          <label className="mb-1 block text-sm font-medium text-ink" htmlFor="app-group">
            {text('applicationGroup.label.name')}
          </label>
          <input
            id="app-group"
            className={inputClass}
            list="app-group-suggestions"
            value={group}
            maxLength={MAX_LENGTH}
            onChange={(e) => setGroup(e.target.value)}
            placeholder={text('applicationGroup.placeholder.name')}
            autoComplete="off"
          />
          <datalist id="app-group-suggestions">
            {existingGroups.map((g) => (
              <option key={g} value={g} />
            ))}
          </datalist>
        </div>

        <div className="flex flex-wrap items-center justify-between gap-2 border-t border-rule pt-4">
          <div>
            {currentGroup && (
              <Button variant="secondary" disabled={busy} onClick={() => void save('')}>
                {text('applicationGroup.button.remove')}
              </Button>
            )}
          </div>
          <div className="flex items-center gap-2">
            <Button variant="ghost" disabled={busy} onClick={onClose}>
              {text('applicationGroup.button.cancel')}
            </Button>
            <Button
              loading={busy}
              disabled={!group.trim() || group.trim() === (currentGroup ?? '')}
              onClick={() => void save(group)}
            >
              {text('applicationGroup.button.save')}
            </Button>
          </div>
        </div>
      </div>
    </Modal>
  );
}
