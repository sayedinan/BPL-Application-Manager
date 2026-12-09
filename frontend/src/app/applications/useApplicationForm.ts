// Everything behind the New and Edit form: what is typed, the connection test and saving.
//
// The page calls this, not the form itself, so that closing the form while a request is running does not
// forget that it is running.
import { useRef, useState, type FormEvent } from 'react';
import { api, ApiError } from '@/api/client';
import { API } from '@/api/endpoints';
import { useToast } from '@/components/ui/Toast';
import {
  EMPTY_FORM,
  IDLE_SCRIPT_CHECK,
  defaultScriptType,
  type ApplicationSummary,
  type ChosenOs,
  type FormState,
  type SaveResult,
  type ScriptCheckState,
  type ServerOs,
  type TestStatus,
} from './types';

/**
 * @param reloadList loads the list again after a save
 * @param onLoadError shows why an application could not be opened for editing
 */
export function useApplicationForm(reloadList: () => Promise<void>, onLoadError: (message: string) => void) {
  const toast = useToast();
  const [showForm, setShowForm] = useState(false);
  /** True while Add Application asks which kind of server it is for. */
  const [choosing, setChoosing] = useState(false);
  const [form, setForm] = useState<FormState>(EMPTY_FORM);
  const [formError, setFormError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  /** The application being edited, or null for a new one. */
  const [editingId, setEditingId] = useState<number | null>(null);
  const [loadingEdit, setLoadingEdit] = useState(false);
  // Counts the presses of Edit. Only the answer to the newest press may change the form: an older answer
  // that arrives late, or one for a form that was closed in the meantime, is dropped.
  const editRequest = useRef(0);
  // Counts the forms that have been opened or closed. A save started in one form must not close, reset or
  // blame the form that is open when its answer arrives.
  const formSession = useRef(0);
  // Counts the connection tests, and changes when a test no longer fits the form: a new address,
  // username or password, or another form. Only the answer to the newest test of the current form counts.
  const testRequest = useRef(0);
  // Same idea for the script check: only the answer to the newest check of the current, unedited scripts counts.
  const checkRequest = useRef(0);
  const [scriptCheck, setScriptCheck] = useState<ScriptCheckState>(IDLE_SCRIPT_CHECK);
  const [testStatus, setTestStatus] = useState<TestStatus>('untested');
  const [testMessage, setTestMessage] = useState<string | null>(null);
  const [serverOs, setServerOs] = useState<ServerOs | null>(null);
  // The address, port and username stored for the application being edited. While the form still has them
  // and no new password, the server keeps the stored connection, so there is nothing new to test.
  const [stored, setStored] = useState<{ serverIp: string; sshPort: string; sshUsername: string } | null>(null);

  function showWarning(result: SaveResult) {
    if (result?.warning) toast.push('error', result.warning);
  }

  /** A different form is now (or no longer) open: answers still on their way belong to the old one. */
  function startNewFormSession() {
    formSession.current++;
    testRequest.current++;
    checkRequest.current++;
    setScriptCheck(IDLE_SCRIPT_CHECK);
  }

  function updateField<K extends keyof FormState>(key: K, value: FormState[K]) {
    // A fingerprint belongs to one server: a new address or port has to show its own.
    const newServer = key === 'serverIp' || key === 'sshPort';
    setForm((f) => ({ ...f, [key]: value, ...(newServer ? { sshHostKeyFingerprint: '' } : {}) }));
    if (key === 'startScript' || key === 'stopScript' || key === 'logScript' || key === 'scriptType') {
      checkRequest.current++; // the result no longer describes what is typed
      setScriptCheck(IDLE_SCRIPT_CHECK);
    }
    if (newServer || key === 'sshUsername' || key === 'sshPassword') {
      testRequest.current++; // a test of the old details says nothing about the new ones
      setTestStatus('untested');
      setServerOs(null);
    }
  }

  async function checkScripts() {
    const thisCheck = ++checkRequest.current;
    setScriptCheck({ ...IDLE_SCRIPT_CHECK, status: 'checking' });
    const body = {
      ...form,
      sshPort: form.sshPort.trim() || undefined,
      ...(editingId !== null
        ? { sshPassword: form.sshPassword || undefined, sshHostKeyFingerprint: form.sshHostKeyFingerprint || undefined }
        : {}),
    };
    try {
      const result = await api.post<{ findings?: ScriptCheckState['findings']; warning?: string | null }>(
        editingId !== null ? API.APPLICATIONS.CHECK_SCRIPTS_FOR(editingId) : API.APPLICATIONS.CHECK_SCRIPTS,
        body,
      );
      if (thisCheck !== checkRequest.current) return;
      setScriptCheck({ status: 'done', findings: result?.findings ?? [], warning: result?.warning ?? null, message: null });
    } catch (err) {
      if (thisCheck !== checkRequest.current) return;
      setScriptCheck({
        ...IDLE_SCRIPT_CHECK,
        status: 'failed',
        message: err instanceof ApiError ? err.message : 'Failed to check the scripts.',
      });
    }
  }

  async function handleCreate(e: FormEvent) {
    e.preventDefault();
    setFormError(null);
    if (!form.name.trim()) {
      setFormError('Name is required.');
      return;
    }
    setSubmitting(true);
    const session = formSession.current;
    try {
      const saved = await api.post<SaveResult>(API.APPLICATIONS.CREATE, {
        ...form,
        sshPort: form.sshPort.trim() || undefined, // left out when blank: the server uses 22
      });
      showWarning(saved);
      if (session === formSession.current) {
        startNewFormSession();
        setForm(EMPTY_FORM);
        setShowForm(false);
        setTestStatus('untested');
        setServerOs(null);
      }
      await reloadList();
    } catch (err) {
      if (session === formSession.current) {
        setFormError(err instanceof ApiError ? err.message : 'Failed to create application.');
      }
    } finally {
      setSubmitting(false);
    }
  }

  async function handleTestConnection() {
    setTestStatus('testing');
    setTestMessage(null);
    setServerOs(null);
    const thisTest = ++testRequest.current;
    try {
      const result = await api.post<{ status: string; fingerprint?: string; serverOs?: unknown }>(
        API.APPLICATIONS.TEST_CONNECTION,
        {
          serverIp: form.serverIp,
          sshPort: form.sshPort.trim() || undefined,
          sshUsername: form.sshUsername,
          sshPassword: form.sshPassword,
          sshHostKeyFingerprint: form.sshHostKeyFingerprint || undefined,
        },
      );
      if (thisTest !== testRequest.current) return;
      if (result.fingerprint) updateField('sshHostKeyFingerprint', result.fingerprint);
      setTestStatus(result.status === 'CONFIRM_HOST_KEY' ? 'confirm' : 'verified');
      const os = result.serverOs;
      setServerOs(result.status === 'OK' && (os === 'LINUX' || os === 'WINDOWS' || os === 'UNKNOWN') ? os : null);
    } catch (err) {
      if (thisTest !== testRequest.current) return;
      setTestStatus('failed');
      setTestMessage(err instanceof ApiError ? err.message : 'Connection failed.');
    }
  }

  async function handleEditClick(app: ApplicationSummary) {
    if (app.online) return;
    startNewFormSession();
    setFormError(null);
    setShowForm(false);
    setTestStatus('untested');
    setServerOs(null);
    setLoadingEdit(true);
    setEditingId(app.id);
    const thisRequest = ++editRequest.current;
    try {
      const detail = await api.get<Record<string, unknown>>(API.APPLICATIONS.DETAIL(app.id));
      if (thisRequest !== editRequest.current) return;
      // The port is always loaded and sent back: an update without one resets it to 22.
      const sshPort = String(detail.sshPort ?? 22);
      setStored({ serverIp: String(detail.serverIp ?? ''), sshPort, sshUsername: String(detail.sshUsername ?? '') });
      setForm({
        name: String(detail.name ?? ''),
        serverIp: String(detail.serverIp ?? ''),
        sshPort,
        sshUsername: String(detail.sshUsername ?? ''),
        sshPassword: '',
        sshHostKeyFingerprint: '',
        scriptType: detail.scriptType === 'POWERSHELL' || detail.scriptType === 'CMD' ? detail.scriptType : 'BASH',
        startScript: String(detail.startScript ?? ''),
        emailStartMessage: String(detail.emailStartMessage ?? ''),
        emailStopMessage: String(detail.emailStopMessage ?? ''),
        emailExternalOnlineMessage: String(detail.emailExternalOnlineMessage ?? ''),
        emailExternalOfflineMessage: String(detail.emailExternalOfflineMessage ?? ''),
        smsStartMessage: String(detail.smsStartMessage ?? ''),
        smsStopMessage: String(detail.smsStopMessage ?? ''),
        smsExternalOnlineMessage: String(detail.smsExternalOnlineMessage ?? ''),
        smsExternalOfflineMessage: String(detail.smsExternalOfflineMessage ?? ''),
        stopScript: String(detail.stopScript ?? ''),
        logScript: String(detail.logScript ?? ''),
      });
    } catch (err) {
      if (thisRequest !== editRequest.current) return;
      onLoadError(err instanceof ApiError ? err.message : `Failed to load ${app.name} for editing.`);
      setEditingId(null);
    } finally {
      if (thisRequest === editRequest.current) setLoadingEdit(false);
    }
  }

  function cancelEdit() {
    startNewFormSession();
    editRequest.current++; // an answer still on its way is no longer wanted
    setLoadingEdit(false);
    setEditingId(null);
    setStored(null);
    setForm(EMPTY_FORM);
    setFormError(null);
    setTestStatus('untested');
    setServerOs(null);
  }

  async function handleUpdate(e: FormEvent) {
    e.preventDefault();
    if (editingId === null) return;
    setFormError(null);
    if (!form.name.trim()) {
      setFormError('Name is required.');
      return;
    }
    setSubmitting(true);
    const session = formSession.current;
    try {
      const saved = await api.put<SaveResult>(API.APPLICATIONS.UPDATE(editingId), {
        ...form,
        sshPort: form.sshPort.trim() || undefined,
        // Left out when blank: the server then keeps what it has. (For a new address it asks for the
        // password again.)
        sshPassword: form.sshPassword || undefined,
        sshHostKeyFingerprint: form.sshHostKeyFingerprint || undefined,
      });
      showWarning(saved);
      if (session === formSession.current) cancelEdit();
      await reloadList();
    } catch (err) {
      if (session === formSession.current) {
        setFormError(
          err instanceof ApiError ? err.message : 'Failed to update application. It may no longer be offline.',
        );
      }
    } finally {
      setSubmitting(false);
    }
  }

  function openNew() {
    if (editingId !== null) cancelEdit();
    startNewFormSession();
    setChoosing(true);
  }

  function chooseOs(os: ChosenOs) {
    startNewFormSession();
    setForm({ ...EMPTY_FORM, scriptType: defaultScriptType(os) });
    setChoosing(false);
    setShowForm(true);
  }

  /** Switches the server type and resets the script type. The connection test is left alone. */
  function switchOs(os: ChosenOs) {
    updateField('scriptType', defaultScriptType(os));
  }

  /** Closing discards what was typed, so the SSH password does not stay in memory. */
  function close() {
    cancelEdit();
    setShowForm(false);
    setChoosing(false);
  }

  const keepsStoredConnection =
    editingId !== null &&
    stored !== null &&
    form.serverIp === stored.serverIp &&
    (form.sshPort.trim() || '22') === stored.sshPort &&
    form.sshUsername === stored.sshUsername &&
    form.sshPassword === '';

  return {
    keepsStoredConnection,
    isChoosing: choosing,
    chooseOs,
    switchOs,
    isOpen: showForm || (editingId !== null && !loadingEdit),
    isEditing: editingId !== null,
    values: form,
    error: formError,
    submitting,
    testStatus,
    testMessage,
    serverOs,
    updateField,
    testConnection: handleTestConnection,
    scriptCheck,
    checkScripts,
    submit: editingId !== null ? handleUpdate : handleCreate,
    openNew,
    openEdit: handleEditClick,
    cancelEdit,
    close,
  };
}

export type ApplicationFormController = ReturnType<typeof useApplicationForm>;
