// The Applications page: the list, deleting, and which dialog is open. The form, the table and the
// other parts are in `applications/`.
import { useEffect, useState } from 'react';
import { api, ApiError } from '@/api/client';
import { API } from '@/api/endpoints';
import { Alert } from '@/components/ui/Alert';
import { Button } from '@/components/ui/Button';
import { Card, PageHeader } from '@/components/ui/Card';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { LoadingBlock } from '@/components/ui/Spinner';
import { HealthSettingsModal } from '@/health/HealthSettingsModal';
import { ApplicationGroupModal } from './ApplicationGroupModal';
import { ApplicationForm } from './applications/ApplicationForm';
import { ApplicationTable } from './applications/ApplicationTable';
import type { ApplicationSummary } from './applications/types';
import { useApplicationForm } from './applications/useApplicationForm';

export function ApplicationsPage(): JSX.Element {
  const [apps, setApps] = useState<ApplicationSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [listError, setListError] = useState<string | null>(null);
  const [deletingId, setDeletingId] = useState<number | null>(null);
  const [pendingDelete, setPendingDelete] = useState<ApplicationSummary | null>(null);
  const [healthApp, setHealthApp] = useState<ApplicationSummary | null>(null);
  const [groupApp, setGroupApp] = useState<ApplicationSummary | null>(null);
  const form = useApplicationForm(loadApplications, setListError);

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

  useEffect(() => {
    void loadApplications();
  }, []);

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

  return (
    <div className="page">
      <PageHeader
        title="Applications"
        description="SSH-backed order applications — create, edit, and monitor."
        actions={<Button onClick={form.openNew}>+ Add Application</Button>}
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

      {form.isOpen && <ApplicationForm controller={form} />}

      {/* The list is hidden while the form is open. */}
      {!form.isOpen &&
        (loading ? (
          <LoadingBlock className="py-10" />
        ) : apps.length === 0 ? (
          <Card className="p-8 text-center text-sm text-muted">No applications yet. Add one above.</Card>
        ) : (
          <ApplicationTable
            apps={apps}
            deletingId={deletingId}
            onHealth={setHealthApp}
            onGroup={setGroupApp}
            onEdit={(app) => void form.openEdit(app)}
            onDelete={handleDelete}
          />
        ))}
    </div>
  );
}
