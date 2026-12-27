import { Alert } from '@/components/ui/Alert';
import { Button } from '@/components/ui/Button';
import { useUiText } from '@/lib/uiTextContext';
import type { ApplicationFormController } from './useApplicationForm';

export function ScriptCheck({ controller }: { controller: ApplicationFormController }) {
  const text = useUiText();
  const { values: form, scriptCheck: check, checkScripts, testStatus, keepsStoredConnection } = controller;
  const scriptsFilled = [form.startScript, form.stopScript, form.logScript].every((s) => s.trim() !== '');
  // PowerShell is checked on the server over SSH, so it needs a trusted connection.
  const connected = form.scriptType !== 'POWERSHELL' || testStatus === 'verified' || keepsStoredConnection;
  const checking = check.status === 'checking';

  return (
    <div className="mb-4">
      <Button
        type="button"
        variant="secondary"
        onClick={() => void checkScripts()}
        loading={checking}
        disabled={!scriptsFilled || !connected}
      >
        {text(checking ? 'applicationForm.button.checking' : 'applicationForm.button.check')}
      </Button>
      <div aria-live="polite" className="mt-2">
        {check.status === 'failed' && <Alert tone="error">{check.message}</Alert>}
        {check.status === 'done' && check.findings.length > 0 && (
          <Alert tone="error">
            <ul className="list-disc pl-4">
              {check.findings.map((f, i) => (
                <li key={`${f.script}-${f.line}-${i}`}>{`${f.script} script, line ${f.line}: ${f.message}`}</li>
              ))}
            </ul>
          </Alert>
        )}
        {check.status === 'done' && check.warning && <Alert tone="warning">{check.warning}</Alert>}
        {check.status === 'done' && check.findings.length === 0 && !check.warning && (
          <Alert tone="success">No problems found.</Alert>
        )}
      </div>
    </div>
  );
}
