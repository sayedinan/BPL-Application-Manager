import { useState } from 'react';
import { Button } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { useUiText } from '@/lib/uiTextContext';

export interface CreatedUser {
  username: string;
  temporaryPassword: string;
}

/** The older way to copy. Whether it worked is what it returns; browsers may refuse it too. */
function copyWithTextArea(text: string): boolean {
  const ta = document.createElement('textarea');
  ta.value = text;
  document.body.appendChild(ta);
  try {
    ta.select();
    return document.execCommand('copy');
  } catch {
    return false;
  } finally {
    document.body.removeChild(ta);
  }
}

/**
 * The temporary password of a new account. The server sends it only once, so it can be copied here and
 * cannot be shown again after this card is dismissed.
 */
export function CreatedPasswordCard({
  result,
  onDismiss,
}: {
  result: CreatedUser;
  onDismiss: () => void;
}): JSX.Element {
  const text = useUiText();
  const [copied, setCopied] = useState(false);
  const [copyFailed, setCopyFailed] = useState(false);

  async function handleCopyTempPassword() {
    let done = true;
    try {
      await navigator.clipboard.writeText(result.temporaryPassword);
    } catch {
      // Fallback if the clipboard API is blocked
      done = copyWithTextArea(result.temporaryPassword);
    }
    setCopyFailed(!done);
    setCopied(done);
    if (done) setTimeout(() => setCopied(false), 2000);
  }

  return (
    <Card className="mb-6 max-w-xl border-l-4 border-l-ok p-5">
      <p className="mb-1 font-semibold text-ok">{text('userCreated.title', { name: result.username })}</p>
      <p className="mb-2 text-sm text-ink">
        Temporary password (shown once — deliver this out-of-band; it cannot be retrieved again):
      </p>
      <code className="block break-all rounded-lg border border-rule bg-panel px-3 py-2 font-mono text-sm">
        {result.temporaryPassword}
      </code>
      <div className="mt-3 flex gap-2">
        <Button size="sm" onClick={() => void handleCopyTempPassword()}>
          {copied ? text('userCreated.button.copied') : text('userCreated.button.copy')}
        </Button>
        <Button size="sm" variant="secondary" onClick={onDismiss}>
          {text('userCreated.button.dismiss')}
        </Button>
      </div>
      {copyFailed && (
        <p className="mt-2 text-sm text-danger">Could not copy. Select the password above and copy it by hand.</p>
      )}
    </Card>
  );
}
