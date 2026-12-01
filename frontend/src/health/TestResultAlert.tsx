import { Alert } from '@/components/ui/Alert';
import type { HealthTestResult } from './types';

/** What a connection test found: green if the application is up, amber if it is not, red if it failed. */
export function TestResultAlert({ testResult }: { testResult: HealthTestResult }): JSX.Element {
  return (
    <Alert tone={testResult.ok ? (testResult.status === 'UP' ? 'success' : 'warning') : 'error'}>
      {testResult.ok ? (
        <>
          Connected. The application reports <strong>{testResult.status}</strong>
          {testResult.responseMs !== null ? ` (HTTP ${testResult.httpStatus}, ${testResult.responseMs} ms)` : ''}.
          {testResult.sslDaysRemaining !== null && ` Certificate valid for ${testResult.sslDaysRemaining} more days.`}
        </>
      ) : (
        <>
          Test failed: {testResult.error ?? 'unknown problem'}
          {testResult.httpStatus !== null ? ` (HTTP ${testResult.httpStatus})` : ''}
        </>
      )}
    </Alert>
  );
}
