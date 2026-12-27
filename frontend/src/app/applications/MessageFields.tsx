import type { UiTextKey } from '@/lib/uiText';
import { useUiText } from '@/lib/uiTextContext';
import { inputClass, labelClass } from './formStyles';
import type { FormState } from './types';

/** The text message limit, also enforced by the server. */
const SMS_LIMIT = 160;

type MessageKey = Extract<keyof FormState, `${'email' | 'sms'}${string}Message`>;

const EMAIL_FIELDS: [MessageKey, UiTextKey][] = [
  ['emailStartMessage', 'applicationForm.messages.emailStart'],
  ['emailStopMessage', 'applicationForm.messages.emailStop'],
  ['emailExternalOnlineMessage', 'applicationForm.messages.emailOnline'],
  ['emailExternalOfflineMessage', 'applicationForm.messages.emailOffline'],
];

const SMS_FIELDS: [MessageKey, UiTextKey][] = [
  ['smsStartMessage', 'applicationForm.messages.smsStart'],
  ['smsStopMessage', 'applicationForm.messages.smsStop'],
  ['smsExternalOnlineMessage', 'applicationForm.messages.smsOnline'],
  ['smsExternalOfflineMessage', 'applicationForm.messages.smsOffline'],
];

/** The optional wording of an application's emails and text messages. */
export function MessageFields({
  values,
  onChange,
}: {
  values: FormState;
  onChange: (key: MessageKey, value: string) => void;
}): JSX.Element {
  const text = useUiText();
  const box = (key: MessageKey, label: string, spacing: string, limit?: number) => (
    <label key={key} className={`${spacing} block`}>
      <span className={labelClass}>{limit ? `${label} (${values[key].length}/${limit})` : label}</span>
      <textarea
        value={values[key]}
        onChange={(e) => onChange(key, e.target.value)}
        className={inputClass}
        rows={2}
        maxLength={limit}
      />
    </label>
  );

  return (
    <div className="mt-6 mb-5 border-t border-rule pt-4">
      <h3 className="mb-1 text-sm font-semibold text-ink">{text('applicationForm.messages.title')}</h3>
      <p className="mb-4 text-xs text-muted">
        Optional. Leave blank to use the default wording. Placeholders: <code>{'{appName}'}</code>,{' '}
        <code>{'{actor}'}</code>, <code>{'{role}'}</code>, <code>{'{timestamp}'}</code> ({'{actor}'}/{'{role}'} only
        apply to Start/Stop — external events have no logged-in actor).
      </p>

      {/* A wider gap after the last email box separates the two groups. */}
      {EMAIL_FIELDS.map(([key, label], i) => box(key, text(label), i === EMAIL_FIELDS.length - 1 ? 'mb-4' : 'mb-3'))}
      {SMS_FIELDS.map(([key, label], i) =>
        box(key, text(label), i === SMS_FIELDS.length - 1 ? 'mb-1' : 'mb-3', SMS_LIMIT),
      )}
    </div>
  );
}
