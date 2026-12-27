import { CONTROL } from '@/components/ui/Field';
import { Alert } from '@/components/ui/Alert';
import { Button } from '@/components/ui/Button';
import { Modal } from '@/components/ui/Modal';
import { LoadingBlock } from '@/components/ui/Spinner';
import { useUiText } from '@/lib/uiTextContext';
import { ApiKeyField } from './ApiKeyField';
import { TestResultAlert } from './TestResultAlert';
import { MAX_INTERVAL, MIN_INTERVAL, useHealthSettingsForm } from './useHealthSettingsForm';

const inputClass = CONTROL;
const labelClass = 'mb-1 block text-sm font-medium text-ink';
const hintClass = 'mt-1 text-xs text-muted';

/**
 * Sys.Admin form for an application's health endpoint. Everything here
 * goes through /applications/{id}/health/config and /health/test, which
 * the backend restricts to Sys.Admin. The API key is write-only: the
 * server never sends it back, only whether one is saved.
 */
export function HealthSettingsModal({
  applicationId,
  applicationName,
  onClose,
}: {
  applicationId: number;
  applicationName: string;
  onClose: () => void;
}): JSX.Element {
  const text = useUiText();
  const {
    loading,
    loadError,
    configured,
    hasApiKey,
    enabled,
    setEnabled,
    url,
    setUrl,
    apiKey,
    removeKey,
    generatedKey,
    copied,
    pin,
    setPin,
    interval,
    setIntervalValue,
    saving,
    testing,
    removing,
    confirmRemove,
    setConfirmRemove,
    formError,
    testResult,
    saveAnyway,
    setSaveAnyway,
    isHttps,
    testPassed,
    needsTest,
    busy,
    handleKeyChange,
    handleRemoveKeyChange,
    handleGenerate,
    handleCopy,
    handleTest,
    handleSave,
    handleRemove,
  } = useHealthSettingsForm(applicationId, onClose);

  return (
    <Modal onClose={onClose} widthClass="max-w-xl">
      <div className="border-b border-rule px-6 py-4 pr-14">
        <h2 className="text-lg font-semibold text-ink">{text('healthSettings.title')}</h2>
        <p className="mt-1 text-xs text-muted">{applicationName}</p>
      </div>

      <div className="space-y-4 p-6">
        {loading ? (
          <LoadingBlock label={text('healthSettings.loading')} className="py-6" />
        ) : loadError ? (
          <Alert>{loadError}</Alert>
        ) : (
          <>
            {formError && <Alert>{formError}</Alert>}

            <label className="flex items-center gap-2 text-sm text-ink">
              <input type="checkbox" checked={enabled} onChange={(e) => setEnabled(e.target.checked)} />
              {text('healthSettings.label.enabled')}
            </label>

            <div>
              <label className={labelClass} htmlFor="health-url">
                {text('healthSettings.label.url')}
              </label>
              <input
                id="health-url"
                className={inputClass}
                value={url}
                onChange={(e) => setUrl(e.target.value)}
                placeholder="https://10.0.0.5:8443/health"
                autoComplete="off"
              />
              <p className={hintClass}>
                The endpoint must return the Watchtower health format.{' '}
                <a href="/guides/health" target="_blank" rel="noopener noreferrer" className="text-brand-600 underline">
                  {text('healthSettings.link.spec')}
                </a>{' '}
                ·{' '}
                <a href="/downloads/watchtower-health-endpoint.pdf" download className="text-brand-600 underline">
                  {text('healthSettings.link.pdf')}
                </a>
              </p>
            </div>

            <ApiKeyField
              value={apiKey}
              hasApiKey={hasApiKey}
              removeKey={removeKey}
              generatedKey={generatedKey}
              copied={copied}
              onChange={handleKeyChange}
              onRemoveChange={handleRemoveKeyChange}
              onGenerate={handleGenerate}
              onCopy={() => void handleCopy()}
            />

            {isHttps && (
              <div>
                <label className={labelClass} htmlFor="health-pin">
                  Certificate fingerprint (self-signed only)
                </label>
                <input
                  id="health-pin"
                  className={inputClass}
                  value={pin}
                  onChange={(e) => setPin(e.target.value)}
                  placeholder="Leave empty for a normally trusted certificate"
                  autoComplete="off"
                  spellCheck={false}
                />
                <details className="mt-1 text-xs text-muted">
                  <summary className="cursor-pointer">How to get the fingerprint</summary>
                  <p className="mt-1">Run this on a server that can reach the application, then paste the result:</p>
                  <code className="mt-1 block break-all rounded-md bg-sunken p-2">
                    openssl s_client -connect HOST:PORT {'</dev/null'} 2{'>'}/dev/null | openssl x509 -noout
                    -fingerprint -sha256
                  </code>
                </details>
              </div>
            )}

            <div>
              <label className={labelClass} htmlFor="health-interval">
                {text('healthSettings.label.interval')}
              </label>
              <input
                id="health-interval"
                type="number"
                min={MIN_INTERVAL}
                max={MAX_INTERVAL}
                className={inputClass}
                value={interval}
                onChange={(e) => setIntervalValue(e.target.value)}
              />
              <p className={hintClass}>
                Between {MIN_INTERVAL} and {MAX_INTERVAL}. The application counts as offline after two failed checks in
                a row.
              </p>
            </div>

            {testResult && <TestResultAlert testResult={testResult} />}

            {enabled && !testPassed && (
              <label className="flex items-start gap-2 text-xs text-ink">
                <input
                  type="checkbox"
                  className="mt-0.5"
                  checked={saveAnyway}
                  onChange={(e) => setSaveAnyway(e.target.checked)}
                />
                <span>
                  Save without a successful test. A wrong address makes the application look offline and sends alerts,
                  so only use this if the application is stopped on purpose.
                </span>
              </label>
            )}

            <div className="flex flex-wrap items-center justify-between gap-2 border-t border-rule pt-4">
              <div className="flex items-center gap-2">
                {configured &&
                  (confirmRemove ? (
                    <>
                      <Button
                        variant="danger"
                        size="sm"
                        loading={removing}
                        disabled={busy && !removing}
                        onClick={() => void handleRemove()}
                      >
                        Confirm remove
                      </Button>
                      <Button variant="ghost" size="sm" disabled={removing} onClick={() => setConfirmRemove(false)}>
                        Cancel
                      </Button>
                    </>
                  ) : (
                    <Button variant="secondary" size="sm" disabled={busy} onClick={() => setConfirmRemove(true)}>
                      {text('healthSettings.button.remove')}
                    </Button>
                  ))}
              </div>
              <div className="flex items-center gap-2">
                <Button
                  variant="secondary"
                  loading={testing}
                  disabled={busy && !testing}
                  onClick={() => void handleTest()}
                >
                  {text('healthSettings.button.test')}
                </Button>
                <Button loading={saving} disabled={needsTest || (busy && !saving)} onClick={() => void handleSave()}>
                  {text('healthSettings.button.save')}
                </Button>
              </div>
            </div>
            {configured && confirmRemove && (
              <p className={hintClass}>
                After removing, this application has no status checks, so it can't be started or stopped until health
                monitoring is set up again. An online application has to be stopped first.
              </p>
            )}
          </>
        )}
      </div>
    </Modal>
  );
}
