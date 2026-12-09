// Everything behind the health settings form: loading the saved config, what is typed, the connection test,
// saving and removing.
import { useEffect, useState } from 'react';
import { api, ApiError } from '@/api/client';
import { API } from '@/api/endpoints';
import { randomApiKey } from './randomApiKey';
import type { HealthConfig, HealthTestResult } from './types';

export const MIN_INTERVAL = 3;
export const MAX_INTERVAL = 300;

function describeError(err: unknown, fallback: string): string {
  return err instanceof ApiError ? err.message : fallback;
}

/**
 * @param applicationId the application whose health config is edited
 * @param onClose called after a successful save or remove
 */
export function useHealthSettingsForm(applicationId: number, onClose: () => void) {
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [configured, setConfigured] = useState(false);
  const [hasApiKey, setHasApiKey] = useState(false);

  const [enabled, setEnabled] = useState(true);
  const [url, setUrl] = useState('');
  const [apiKey, setApiKey] = useState('');
  const [removeKey, setRemoveKey] = useState(false);
  // A key made with the Generate button, shown once so it can be copied. Cleared when the field is edited.
  const [generatedKey, setGeneratedKey] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);
  const [pin, setPin] = useState('');
  const [interval, setIntervalValue] = useState('10');

  const [saving, setSaving] = useState(false);
  const [testing, setTesting] = useState(false);
  const [removing, setRemoving] = useState(false);
  const [confirmRemove, setConfirmRemove] = useState(false);
  const [formError, setFormError] = useState<string | null>(null);
  const [testResult, setTestResult] = useState<HealthTestResult | null>(null);
  // What the last passing test was run with. A test only counts for Save while
  // the form still holds exactly those values.
  const [testedSignature, setTestedSignature] = useState<string | null>(null);
  const [saveAnyway, setSaveAnyway] = useState(false);

  useEffect(() => {
    let cancelled = false;
    api
      .get<HealthConfig>(API.APPLICATIONS.HEALTH_CONFIG(applicationId))
      .then((c) => {
        if (cancelled) return;
        setConfigured(c.configured);
        if (c.configured) {
          setEnabled(c.enabled ?? true);
          setUrl(c.url ?? '');
          setHasApiKey(c.hasApiKey ?? false);
          setPin(c.tlsPinSha256 ?? '');
          setIntervalValue(String(c.pollIntervalSeconds ?? 10));
        }
      })
      .catch((err) => {
        if (!cancelled) setLoadError(err instanceof ApiError ? err.message : 'Failed to load settings.');
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [applicationId]);

  const isHttps = url.trim().toLowerCase().startsWith('https://');

  // apiKey: left out = keep the saved key, '' = remove it, text = replace it.
  function keyField(): string | undefined {
    if (removeKey) return '';
    return apiKey.trim() ? apiKey : undefined;
  }

  // The values a test depends on. null for the key means "keep the saved one".
  function currentSignature(): string {
    return JSON.stringify([url.trim(), keyField() ?? null, isHttps ? pin.trim() : '']);
  }

  const testPassed = testResult?.ok === true && testedSignature === currentSignature();
  // A wrong URL makes the application look offline and sends alerts, so while
  // monitoring is on, Save needs a passing test (or an explicit override).
  const needsTest = enabled && !testPassed && !saveAnyway;

  const busy = saving || testing || removing;

  /** The key field was typed in: the text replaces the saved key and any generated key. */
  function handleKeyChange(value: string) {
    setApiKey(value);
    setRemoveKey(false);
    setGeneratedKey(null);
  }

  function handleRemoveKeyChange(remove: boolean) {
    setRemoveKey(remove);
    if (remove) setApiKey('');
  }

  function handleGenerate() {
    const key = randomApiKey();
    setApiKey(key);
    setRemoveKey(false);
    setGeneratedKey(key);
    setCopied(false);
  }

  async function handleCopy() {
    if (!generatedKey) return;
    try {
      await navigator.clipboard.writeText(generatedKey);
      setCopied(true);
    } catch {
      setFormError('Copying failed. Select the key and copy it by hand.');
    }
  }

  async function handleTest() {
    setFormError(null);
    setTestResult(null);
    setTestedSignature(null);
    if (!url.trim()) {
      setFormError('Enter the health URL first.');
      return;
    }
    setTesting(true);
    try {
      const result = await api.post<HealthTestResult>(API.APPLICATIONS.HEALTH_TEST(applicationId), {
        url: url.trim(),
        apiKey: keyField(),
        tlsPinSha256: isHttps ? pin.trim() : '',
      });
      setTestResult(result);
      setTestedSignature(result.ok ? currentSignature() : null);
    } catch (err) {
      setFormError(describeError(err, 'The test could not be run.'));
    } finally {
      setTesting(false);
    }
  }

  async function handleSave() {
    setFormError(null);
    if (needsTest) {
      setFormError('Run "Test connection" first, or tick "Save without a successful test".');
      return;
    }
    const seconds = Number(interval);
    if (!Number.isInteger(seconds) || seconds < MIN_INTERVAL || seconds > MAX_INTERVAL) {
      setFormError(`Check interval must be a whole number between ${MIN_INTERVAL} and ${MAX_INTERVAL} seconds.`);
      return;
    }
    if (!url.trim()) {
      setFormError('The health URL is required.');
      return;
    }
    setSaving(true);
    try {
      await api.put(API.APPLICATIONS.HEALTH_CONFIG(applicationId), {
        enabled,
        url: url.trim(),
        apiKey: keyField(),
        tlsPinSha256: isHttps ? pin.trim() : '',
        pollIntervalSeconds: seconds,
      });
      onClose();
    } catch (err) {
      setFormError(describeError(err, 'Failed to save the settings.'));
    } finally {
      setSaving(false);
    }
  }

  async function handleRemove() {
    setFormError(null);
    setRemoving(true);
    try {
      await api.delete(API.APPLICATIONS.HEALTH_CONFIG(applicationId));
      onClose();
    } catch (err) {
      setFormError(describeError(err, 'Failed to remove health monitoring.'));
      setConfirmRemove(false);
    } finally {
      setRemoving(false);
    }
  }

  return {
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
  };
}
