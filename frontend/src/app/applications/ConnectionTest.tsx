import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { useUiText } from '@/lib/uiTextContext';
import type { TestStatus } from './types';

interface ConnectionTestProps {
  status: TestStatus;
  /** Why the last test failed. */
  message: string | null;
  /** True once the address, username and password are filled in. */
  canTest: boolean;
  onTest: () => void;
}

/**
 * The Test Connection button and its result. While there is no fingerprint yet, a press only reads the
 * server's key: the browser sends the password to Watchtower, which does not pass it to the server. Once
 * a fingerprint is shown, a press signs in to the server, trusting that key.
 */
export function ConnectionTest({ status: testStatus, message: testMessage, canTest, onTest }: ConnectionTestProps) {
  const text = useUiText();
  return (
    <div className="mb-5 flex items-center gap-3">
      <Button
        type="button"
        variant="secondary"
        size="sm"
        onClick={onTest}
        disabled={testStatus === 'testing' || !canTest}
      >
        {testStatus === 'testing'
          ? text('applicationForm.button.testing')
          : testStatus === 'confirm'
            ? 'Trust key and sign in'
            : text('applicationForm.button.test')}
      </Button>
      {testStatus === 'verified' && <Badge tone="online">Verified — fingerprint captured</Badge>}
      {testStatus === 'confirm' && (
        <span className="text-xs text-warn">
          Check that the fingerprint above is this server&apos;s. The password has not been sent yet.
        </span>
      )}
      {testStatus === 'failed' && <Badge tone="error">{testMessage ?? 'Connection failed'}</Badge>}
    </div>
  );
}
