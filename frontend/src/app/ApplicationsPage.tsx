import { useToast } from '@/components/ui/Toast';
import { CONTROL } from '@/components/ui/Field';
import { useEffect, useState, type FormEvent } from 'react';
import { api, ApiError } from '@/api/client';
import { API } from '@/api/endpoints';
import { Button } from '@/components/ui/Button';
import { Badge } from '@/components/ui/Badge';
import { Card, PageHeader } from '@/components/ui/Card';
import { Alert } from '@/components/ui/Alert';
import { Modal } from '@/components/ui/Modal';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { LoadingBlock } from '@/components/ui/Spinner';
import { HealthSettingsModal } from '@/health/HealthSettingsModal';
import { ApplicationGroupModal } from './ApplicationGroupModal';

interface ApplicationSummary {
  id: number;
  name: string;
  online: boolean;
  startedAt: string | null;
  groupName: string | null;
}

interface FormState {
  name: string;
  serverIp: string;
  sshUsername: string;
  sshPassword: string;
  sshHostKeyFingerprint: string;
  startScript: string;
  stopScript: string;
  logScript: string;
  emailStartMessage: string;
  emailStopMessage: string;
  emailExternalOnlineMessage: string;
  emailExternalOfflineMessage: string;
  smsStartMessage: string;
  smsStopMessage: string;
  smsExternalOnlineMessage: string;
  smsExternalOfflineMessage: string;
}

/** The body of a save: empty unless there is something to tell the user. */
type SaveResult = { warning?: string } | undefined;

const EMPTY_FORM: FormState = {
  name: '',
  serverIp: '',
  sshUsername: '',
  sshPassword: '',
  sshHostKeyFingerprint: '',
  startScript: '',
  stopScript: '',
  logScript: '',
  emailStartMessage: '',
  emailStopMessage: '',
  emailExternalOnlineMessage: '',
  emailExternalOfflineMessage: '',
  smsStartMessage: '',
  smsStopMessage: '',
  smsExternalOnlineMessage: '',
  smsExternalOfflineMessage: '',
};

const inputClass = CONTROL;
const labelClass = 'mb-1 block text-sm font-medium text-ink';

export function ApplicationsPage(): JSX.Element {
  const toast = useToast();
  const [apps, setApps] = useState<ApplicationSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [listError, setListError] = useState<string | null>(null);
  const [showForm, setShowForm] = useState(false);
  const [form, setForm] = useState<FormState>(EMPTY_FORM);
  const [formError, setFormError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [deletingId, setDeletingId] = useState<number | null>(null);
  const [pendingDelete, setPendingDelete] = useState<ApplicationSummary | null>(null);
  const [healthApp, setHealthApp] = useState<ApplicationSummary | null>(null);
  const [groupApp, setGroupApp] = useState<ApplicationSummary | null>(null);
  const [editingId, setEditingId] = useState<number | null>(null);
  const [loadingEdit, setLoadingEdit] = useState(false);
  const [testStatus, setTestStatus] = useState<'untested' | 'testing' | 'confirm' | 'verified' | 'failed'>('untested');
  const [testMessage, setTestMessage] = useState<string | null>(null);

  async function loadApplications() {
    try {
      const list = await api.get<ApplicationSummary[]>(API.APPLICATIONS.LIST);
      setApps(list);
      setListError(null);
    } catch (err) {
      setListError(err instanceof ApiError ? err.message : 'Failed to load applications.');
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    void loadApplications();
  }, []);

  function showWarning(result: SaveResult) {
    if (result?.warning) toast.push('error', result.warning);
  }

  function updateField<K extends keyof FormState>(key: K, value: FormState[K]) {
    // A fingerprint belongs to one server: a new address has to show its own.
    setForm((f) => ({ ...f, [key]: value, ...(key === 'serverIp' ? { sshHostKeyFingerprint: '' } : {}) }));
    if (key === 'serverIp' || key === 'sshUsername' || key === 'sshPassword') {
      setTestStatus('untested');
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
    try {
      const saved = await api.post<SaveResult>(API.APPLICATIONS.CREATE, {
        name: form.name,
        serverIp: form.serverIp,
        sshUsername: form.sshUsername,
        sshPassword: form.sshPassword,
        sshHostKeyFingerprint: form.sshHostKeyFingerprint,
        startScript: form.startScript,
        stopScript: form.stopScript,
        logScript: form.logScript,
        emailStartMessage: form.emailStartMessage,
        emailStopMessage: form.emailStopMessage,
        emailExternalOnlineMessage: form.emailExternalOnlineMessage,
        emailExternalOfflineMessage: form.emailExternalOfflineMessage,
        smsStartMessage: form.smsStartMessage,
        smsStopMessage: form.smsStopMessage,
        smsExternalOnlineMessage: form.smsExternalOnlineMessage,
        smsExternalOfflineMessage: form.smsExternalOfflineMessage,
      });
      showWarning(saved);
      setForm(EMPTY_FORM);
      setShowForm(false);
      setTestStatus('untested');
      await loadApplications();
    } catch (err) {
      setFormError(err instanceof ApiError ? err.message : 'Failed to create application.');
    } finally {
      setSubmitting(false);
    }
  }

  async function handleTestConnection() {
    setTestStatus('testing');
    setTestMessage(null);
    try {
      const result = await api.post<{ status: string; fingerprint?: string }>(API.APPLICATIONS.TEST_CONNECTION, {
        serverIp: form.serverIp,
        sshUsername: form.sshUsername,
        sshPassword: form.sshPassword,
        sshHostKeyFingerprint: form.sshHostKeyFingerprint || undefined,
      });
      if (result.fingerprint) updateField('sshHostKeyFingerprint', result.fingerprint);
      setTestStatus(result.status === 'CONFIRM_HOST_KEY' ? 'confirm' : 'verified');
    } catch (err) {
      setTestStatus('failed');
      setTestMessage(err instanceof ApiError ? err.message : 'Connection failed.');
    }
  }

  async function handleEditClick(app: ApplicationSummary) {
    if (app.online) return;
    setFormError(null);
    setShowForm(false);
    setTestStatus('untested');
    setLoadingEdit(true);
    setEditingId(app.id);
    try {
      const detail = await api.get<Record<string, unknown>>(API.APPLICATIONS.DETAIL(app.id));
      setForm({
        name: String(detail.name ?? ''),
        serverIp: String(detail.serverIp ?? ''),
        sshUsername: String(detail.sshUsername ?? ''),
        sshPassword: '',
        sshHostKeyFingerprint: '',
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
      setListError(err instanceof ApiError ? err.message : `Failed to load ${app.name} for editing.`);
      setEditingId(null);
    } finally {
      setLoadingEdit(false);
    }
  }

  function cancelEdit() {
    setEditingId(null);
    setForm(EMPTY_FORM);
    setFormError(null);
    setTestStatus('untested');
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
    try {
      const saved = await api.put<SaveResult>(API.APPLICATIONS.UPDATE(editingId), {
        name: form.name,
        serverIp: form.serverIp,
        sshUsername: form.sshUsername,
        sshPassword: form.sshPassword || undefined,
        sshHostKeyFingerprint: form.sshHostKeyFingerprint || undefined,
        startScript: form.startScript,
        stopScript: form.stopScript,
        logScript: form.logScript,
        emailStartMessage: form.emailStartMessage,
        emailStopMessage: form.emailStopMessage,
        emailExternalOnlineMessage: form.emailExternalOnlineMessage,
        emailExternalOfflineMessage: form.emailExternalOfflineMessage,
        smsStartMessage: form.smsStartMessage,
        smsStopMessage: form.smsStopMessage,
        smsExternalOnlineMessage: form.smsExternalOnlineMessage,
        smsExternalOfflineMessage: form.smsExternalOfflineMessage,
      });
      showWarning(saved);
      cancelEdit();
      await loadApplications();
    } catch (err) {
      setFormError(
        err instanceof ApiError ? err.message : 'Failed to update application. It may no longer be offline.',
      );
    } finally {
      setSubmitting(false);
    }
  }

  function handleDelete(app: ApplicationSummary) {
    if (app.online) return;
    setPendingDelete(app);
  }

  async function confirmDelete() {
    if (!pendingDelete) return;
    const app = pendingDelete;
    setDeletingId(app.id);
    try {
      await api.delete(API.APPLICATIONS.DELETE(app.id));
      await loadApplications();
    } catch (err) {
      setListError(err instanceof ApiError ? err.message : `Failed to delete ${app.name}.`);
    } finally {
      setDeletingId(null);
      setPendingDelete(null);
    }
  }

  const formOpen = showForm || (editingId !== null && !loadingEdit);

  return (
    <div className="page">
      <PageHeader
        title="Applications"
        description="SSH-backed order applications — create, edit, and monitor."
        actions={
          <Button
            onClick={() => {
              if (editingId !== null) cancelEdit();
              setShowForm(true);
            }}
          >
            + Add Application
          </Button>
        }
      />

      {listError && <Alert className="mb-4">{listError}</Alert>}

      {groupApp && (
        <ApplicationGroupModal
          applicationId={groupApp.id}
          applicationName={groupApp.name}
          currentGroup={groupApp.groupName}
          existingGroups={[...new Set(apps.map((a) => a.groupName).filter((g): g is string => !!g))].sort()}
          onClose={() => setGroupApp(null)}
          onSaved={() => void loadApplications()}
        />
      )}

      {healthApp && (
        <HealthSettingsModal
          applicationId={healthApp.id}
          applicationName={healthApp.name}
          onClose={() => setHealthApp(null)}
        />
      )}

      {pendingDelete && (
        <ConfirmDialog
          title="Delete application?"
          message={
            <>
              You are about to permanently delete <strong>{pendingDelete.name}</strong>, including its settings and
              history. This cannot be undone.
            </>
          }
          loading={deletingId === pendingDelete.id}
          onConfirm={() => void confirmDelete()}
          onCancel={() => setPendingDelete(null)}
        />
      )}

      {formOpen && (
        <Modal
          widthClass="max-w-xl"
          // Closing discards what was typed, so the SSH password does not stay in memory.
          onClose={() => {
            cancelEdit();
            setShowForm(false);
          }}
        >
          <form onSubmit={editingId !== null ? handleUpdate : handleCreate} noValidate>
            <div className="border-b border-rule px-5 py-3.5">
              <h2 className="text-base font-semibold text-ink">
                {editingId !== null ? 'Edit Application' : 'New Application'}
              </h2>
            </div>
            <div className="bg-panel p-5">
              <label className="mb-3 block">
                <span className={labelClass}>Name</span>
                <input
                  value={form.name}
                  onChange={(e) => updateField('name', e.target.value)}
                  className={inputClass}
                  required
                />
              </label>

              <label className="mb-3 block">
                <span className={labelClass}>Server IP</span>
                <input
                  value={form.serverIp}
                  onChange={(e) => updateField('serverIp', e.target.value)}
                  placeholder="192.168.1.10"
                  className={inputClass}
                  required
                />
              </label>

              <div className="mb-3 grid grid-cols-2 gap-3">
                <label className="block">
                  <span className={labelClass}>SSH Username</span>
                  <input
                    value={form.sshUsername}
                    onChange={(e) => updateField('sshUsername', e.target.value)}
                    className={inputClass}
                    required
                  />
                </label>
                <label className="block">
                  <span className={labelClass}>SSH Password</span>
                  <input
                    type="password"
                    value={form.sshPassword}
                    onChange={(e) => updateField('sshPassword', e.target.value)}
                    className={inputClass}
                    required
                  />
                </label>
              </div>

              <label className="mb-3 block">
                <span className={labelClass}>SSH Host Key Fingerprint</span>
                <input
                  value={form.sshHostKeyFingerprint}
                  readOnly
                  placeholder="Captured after a successful Test Connection"
                  className={`${inputClass} cursor-default bg-sunken font-mono text-xs`}
                />
              </label>

              <div className="mb-5 flex items-center gap-3">
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  onClick={handleTestConnection}
                  disabled={testStatus === 'testing' || !form.serverIp || !form.sshUsername || !form.sshPassword}
                >
                  {testStatus === 'testing'
                    ? 'Testing…'
                    : testStatus === 'confirm'
                      ? 'Trust key and sign in'
                      : 'Test Connection'}
                </Button>
                {testStatus === 'verified' && <Badge tone="online">Verified — fingerprint captured</Badge>}
                {testStatus === 'confirm' && (
                  <span className="text-xs text-warn">
                    Check that the fingerprint above is this server&apos;s. The password has not been sent yet.
                  </span>
                )}
                {testStatus === 'failed' && <Badge tone="error">{testMessage ?? 'Connection failed'}</Badge>}
              </div>

              <label className="mb-3 block">
                <span className={labelClass}>Start Script</span>
                <textarea
                  value={form.startScript}
                  onChange={(e) => updateField('startScript', e.target.value)}
                  className={`${inputClass} font-mono`}
                  rows={3}
                  required
                />
              </label>
              <label className="mb-3 block">
                <span className={labelClass}>Stop Script</span>
                <textarea
                  value={form.stopScript}
                  onChange={(e) => updateField('stopScript', e.target.value)}
                  className={`${inputClass} font-mono`}
                  rows={3}
                  required
                />
              </label>
              <label className="mb-3 block">
                <span className={labelClass}>Log Script</span>
                <textarea
                  value={form.logScript}
                  onChange={(e) => updateField('logScript', e.target.value)}
                  className={`${inputClass} font-mono`}
                  rows={3}
                  required
                />
              </label>
              <div className="mt-6 mb-5 border-t border-rule pt-4">
                <h3 className="mb-1 text-sm font-semibold text-ink">Custom notification messages</h3>
                <p className="mb-4 text-xs text-muted">
                  Optional. Leave blank to use the default wording. Placeholders: <code>{'{appName}'}</code>,{' '}
                  <code>{'{actor}'}</code>, <code>{'{role}'}</code>, <code>{'{timestamp}'}</code> ({'{actor}'}/
                  {'{role}'} only apply to Start/Stop — external events have no logged-in actor).
                </p>

                <label className="mb-3 block">
                  <span className={labelClass}>Email — Start message</span>
                  <textarea
                    value={form.emailStartMessage}
                    onChange={(e) => updateField('emailStartMessage', e.target.value)}
                    className={inputClass}
                    rows={2}
                  />
                </label>
                <label className="mb-3 block">
                  <span className={labelClass}>Email — Stop message</span>
                  <textarea
                    value={form.emailStopMessage}
                    onChange={(e) => updateField('emailStopMessage', e.target.value)}
                    className={inputClass}
                    rows={2}
                  />
                </label>
                <label className="mb-3 block">
                  <span className={labelClass}>Email — External online (⚠️ alert)</span>
                  <textarea
                    value={form.emailExternalOnlineMessage}
                    onChange={(e) => updateField('emailExternalOnlineMessage', e.target.value)}
                    className={inputClass}
                    rows={2}
                  />
                </label>
                <label className="mb-4 block">
                  <span className={labelClass}>Email — External offline (⚠️ alert)</span>
                  <textarea
                    value={form.emailExternalOfflineMessage}
                    onChange={(e) => updateField('emailExternalOfflineMessage', e.target.value)}
                    className={inputClass}
                    rows={2}
                  />
                </label>

                <label className="mb-3 block">
                  <span className={labelClass}>SMS — Start message ({form.smsStartMessage.length}/160)</span>
                  <textarea
                    value={form.smsStartMessage}
                    onChange={(e) => updateField('smsStartMessage', e.target.value)}
                    className={inputClass}
                    rows={2}
                    maxLength={160}
                  />
                </label>
                <label className="mb-3 block">
                  <span className={labelClass}>SMS — Stop message ({form.smsStopMessage.length}/160)</span>
                  <textarea
                    value={form.smsStopMessage}
                    onChange={(e) => updateField('smsStopMessage', e.target.value)}
                    className={inputClass}
                    rows={2}
                    maxLength={160}
                  />
                </label>
                <label className="mb-3 block">
                  <span className={labelClass}>SMS — External online ({form.smsExternalOnlineMessage.length}/160)</span>
                  <textarea
                    value={form.smsExternalOnlineMessage}
                    onChange={(e) => updateField('smsExternalOnlineMessage', e.target.value)}
                    className={inputClass}
                    rows={2}
                    maxLength={160}
                  />
                </label>
                <label className="mb-1 block">
                  <span className={labelClass}>
                    SMS — External offline ({form.smsExternalOfflineMessage.length}/160)
                  </span>
                  <textarea
                    value={form.smsExternalOfflineMessage}
                    onChange={(e) => updateField('smsExternalOfflineMessage', e.target.value)}
                    className={inputClass}
                    rows={2}
                    maxLength={160}
                  />
                </label>
              </div>

              {formError && <Alert className="mb-4">{formError}</Alert>}

              <div className="flex gap-2">
                <Button type="submit" loading={submitting} disabled={testStatus !== 'verified'}>
                  {submitting
                    ? editingId !== null
                      ? 'Saving…'
                      : 'Creating…'
                    : editingId !== null
                      ? 'Save Changes'
                      : 'Create Application'}
                </Button>
                {testStatus !== 'verified' && (
                  <span className="self-center text-xs text-muted">Run Test Connection first.</span>
                )}
                {editingId !== null && (
                  <Button type="button" variant="secondary" onClick={cancelEdit}>
                    Cancel
                  </Button>
                )}
              </div>
            </div>
          </form>
        </Modal>
      )}

      {!formOpen &&
        (loading ? (
          <LoadingBlock className="py-10" />
        ) : apps.length === 0 ? (
          <Card className="p-8 text-center text-sm text-muted">No applications yet. Add one above.</Card>
        ) : (
          <Card className="overflow-x-auto">
            <table className="w-full text-sm">
              <thead>
                <tr className="border-b border-rule bg-sunken text-left text-xs font-semibold uppercase tracking-wider text-muted">
                  <th className="px-3 py-3 font-semibold sm:px-4">Name</th>
                  <th className="hidden px-4 py-3 font-semibold sm:table-cell">Status</th>
                  <th className="px-3 py-3 font-semibold text-right sm:px-4">Actions</th>
                </tr>
              </thead>
              <tbody className="bg-panel">
                {apps.map((app) => (
                  <tr key={app.id} className="border-b border-rule transition-theme last:border-0 hover:bg-sunken">
                    <td className="px-3 py-3 [overflow-wrap:anywhere] sm:[overflow-wrap:normal] font-medium text-ink sm:px-4">
                      {app.name}
                      {/* Phones have no room for a Status column. */}
                      <div className="mt-1 sm:hidden">
                        <Badge tone={app.online ? 'online' : 'offline'}>{app.online ? 'Online' : 'Offline'}</Badge>
                      </div>
                    </td>
                    <td className="hidden px-4 py-3 sm:table-cell">
                      <Badge tone={app.online ? 'online' : 'offline'}>{app.online ? 'Online' : 'Offline'}</Badge>
                    </td>
                    <td className="px-3 py-3 sm:px-4">
                      <div className="ml-auto grid w-36 grid-cols-2 gap-2 sm:flex sm:w-auto sm:justify-end">
                        <Button
                          size="sm"
                          variant="secondary"
                          onClick={() => setHealthApp(app)}
                          aria-label={`Health settings for ${app.name}`}
                        >
                          Health
                        </Button>
                        <Button
                          size="sm"
                          variant="secondary"
                          onClick={() => setGroupApp(app)}
                          title={app.groupName ?? 'No group'}
                          aria-label={`Group for ${app.name}`}
                        >
                          Group
                        </Button>
                        <Button
                          size="sm"
                          variant="secondary"
                          disabled={app.online}
                          onClick={() => handleEditClick(app)}
                          aria-label={`Edit ${app.name}`}
                          title={app.online ? 'Must be Offline to edit' : undefined}
                        >
                          Edit
                        </Button>
                        <Button
                          size="sm"
                          variant="dangerOutline"
                          disabled={app.online || deletingId === app.id}
                          onClick={() => handleDelete(app)}
                          aria-label={`Delete ${app.name}`}
                          title={app.online ? 'Must be Offline to delete' : undefined}
                        >
                          {deletingId === app.id ? 'Deleting…' : 'Delete'}
                        </Button>
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </Card>
        ))}
    </div>
  );
}
