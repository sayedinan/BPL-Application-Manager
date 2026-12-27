import { CONTROL } from '@/components/ui/Field';
import { useEffect, useState } from 'react';
import { api, ApiError } from '@/api/client';
import { API } from '@/api/endpoints';
import { Alert } from '@/components/ui/Alert';
import { Button } from '@/components/ui/Button';
import { Modal } from '@/components/ui/Modal';
import { NamedIcon } from '@/components/ui/NamedIcon';
import { SuggestInput } from '@/components/ui/SuggestInput';
import { uiText, type UiTextKey } from '@/lib/uiText';
import { useUiOverrides } from '@/lib/useUiOverrides';

const inputClass = CONTROL;

function pad(n: number): string {
  return String(n).padStart(2, '0');
}

/** Value for <input type="datetime-local">: the browser's local time, no timezone. */
function toLocalInput(d: Date): string {
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

export function MaintenanceModal({
  applicationId,
  applicationName,
  current,
  onClose,
}: {
  applicationId: number;
  applicationName: string;
  /** The open or scheduled window, or null when there is none. */
  current: { startsAt: string | null; endsAt: string; active: boolean; note: string | null } | null;
  onClose: () => void;
}): JSX.Element {
  const [from, setFrom] = useState(() => toLocalInput(current?.startsAt ? new Date(current.startsAt) : new Date()));
  const [to, setTo] = useState(() =>
    toLocalInput(current ? new Date(current.endsAt) : new Date(Date.now() + 3600_000)),
  );
  const [note, setNote] = useState(current?.note ?? '');
  const [busy, setBusy] = useState<'start' | 'end' | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [suggestions, setSuggestions] = useState<string[]>([]);
  const overrides = useUiOverrides();
  const text = (key: UiTextKey, values?: Record<string, string>) => uiText(overrides, key, values);

  useEffect(() => {
    api
      .get<string[]>(API.MAINTENANCE_NOTES)
      .then((list) => setSuggestions(Array.isArray(list) ? list : []))
      .catch(() => setSuggestions([])); // typing a note still works
  }, []);

  async function run(action: 'start' | 'end') {
    setError(null);
    if (action === 'start') {
      const end = new Date(to);
      const start = current?.active ? new Date() : new Date(from);
      if (Number.isNaN(start.getTime()) || Number.isNaN(end.getTime())) {
        setError('Choose both a start and an end time.');
        return;
      }
      if (end.getTime() <= start.getTime()) {
        setError('The end must be after the start.');
        return;
      }
    }
    setBusy(action);
    try {
      if (action === 'start') {
        await api.put(API.APPLICATIONS.MAINTENANCE(applicationId), {
          // An open window keeps running; only its end (and note) change.
          startsAt: current?.active ? undefined : new Date(from).toISOString(),
          endsAt: new Date(to).toISOString(),
          note: note.trim() || undefined,
        });
      } else {
        await api.delete(API.APPLICATIONS.MAINTENANCE(applicationId));
      }
      onClose();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'The change could not be saved.');
    } finally {
      setBusy(null);
    }
  }

  return (
    <Modal onClose={onClose} widthClass="max-w-md">
      <div className="border-b border-rule px-6 py-4 pr-14 [overflow-wrap:anywhere]">
        <h2 className="flex items-center gap-2 text-lg font-semibold text-ink">
          <NamedIcon name={text('maintenance.icon')} />
          {text('maintenance.title')}
        </h2>
        <p className="mt-1 text-xs text-muted">{applicationName}</p>
      </div>

      <div className="space-y-4 p-6 [overflow-wrap:anywhere]">
        {error && <Alert>{error}</Alert>}

        <p className="text-sm text-ink">{text('maintenance.intro')}</p>

        {current && (
          <Alert tone="warning">
            {current.active
              ? text('maintenance.status.active', { to: new Date(current.endsAt).toLocaleString() })
              : text('maintenance.status.scheduled', {
                  from: current.startsAt ? new Date(current.startsAt).toLocaleString() : '?',
                  to: new Date(current.endsAt).toLocaleString(),
                })}
          </Alert>
        )}

        {!current?.active && (
          <div>
            <label className="mb-1 block text-sm font-medium text-ink" htmlFor="maintenance-from">
              {text('maintenance.label.from')}
            </label>
            <input
              id="maintenance-from"
              type="datetime-local"
              className={inputClass}
              value={from}
              onChange={(e) => setFrom(e.target.value)}
            />
          </div>
        )}

        <div>
          <label className="mb-1 block text-sm font-medium text-ink" htmlFor="maintenance-to">
            {text('maintenance.label.to')}
          </label>
          <input
            id="maintenance-to"
            type="datetime-local"
            className={inputClass}
            value={to}
            onChange={(e) => setTo(e.target.value)}
          />
        </div>

        <div>
          <label className="mb-1 block text-sm font-medium text-ink" htmlFor="maintenance-note">
            {text('maintenance.label.note')}
          </label>
          <SuggestInput
            id="maintenance-note"
            value={note}
            onChange={setNote}
            suggestions={suggestions}
            maxLength={200}
            placeholder={text('maintenance.placeholder.note')}
          />
        </div>

        <div className="flex flex-wrap items-center justify-between gap-2 border-t border-rule pt-4">
          <div>
            {current && (
              <Button
                variant="secondary"
                loading={busy === 'end'}
                disabled={busy !== null && busy !== 'end'}
                onClick={() => void run('end')}
              >
                {text(current.active ? 'maintenance.button.end' : 'maintenance.button.cancelScheduled')}
              </Button>
            )}
          </div>
          <div className="flex items-center gap-2">
            <Button variant="ghost" disabled={busy !== null} onClick={onClose}>
              {text('maintenance.button.cancel')}
            </Button>
            <Button
              loading={busy === 'start'}
              disabled={busy !== null && busy !== 'start'}
              onClick={() => void run('start')}
            >
              {text(current ? 'maintenance.button.update' : 'maintenance.button.save')}
            </Button>
          </div>
        </div>
      </div>
    </Modal>
  );
}
