import { useState } from 'react';
import { Button } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';

export interface CreatedUser {
  username: string;
  temporaryPassword: string;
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
  const [copied, setCopied] = useState(false);

  async function handleCopyTempPassword() {
    try {
      await navigator.clipboard.writeText(result.temporaryPassword);
    } catch {
      // Fallback if the clipboard API is blocked
      const ta = document.createElement('textarea');
      ta.value = result.temporaryPassword;
      document.body.appendChild(ta);
      ta.select();
      document.execCommand('copy');
      document.body.removeChild(ta);
    }
    setCopied(true);
    setTimeout(() => setCopied(false), 2000);
  }

  return (
    <Card className="mb-6 max-w-xl border-l-4 border-l-ok p-5">
      <p className="mb-1 font-semibold text-ok">User &quot;{result.username}&quot; created.</p>
      <p className="mb-2 text-sm text-ink">
        Temporary password (shown once — deliver this out-of-band; it cannot be retrieved again):
      </p>
      <code className="block break-all rounded-lg border border-rule bg-panel px-3 py-2 font-mono text-sm">
        {result.temporaryPassword}
      </code>
      <div className="mt-3 flex gap-2">
        <Button size="sm" onClick={() => void handleCopyTempPassword()}>
          {copied ? 'Copied ✓' : 'Copy password'}
        </Button>
        <Button size="sm" variant="secondary" onClick={onDismiss}>
          Dismiss
        </Button>
      </div>
    </Card>
  );
}
