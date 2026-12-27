// The Applications page: the list, deleting, and which dialog is open. The form, the table and the
// other parts are in `applications/`.
import { useEffect, useRef, useState } from 'react';
import { api, ApiError } from '@/api/client';
import { API } from '@/api/endpoints';
import { Alert } from '@/components/ui/Alert';
import { Button } from '@/components/ui/Button';
import { Card, PageHeader } from '@/components/ui/Card';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { LoadingBlock } from '@/components/ui/Spinner';
import { HealthSettingsModal } from '@/health/HealthSettingsModal';
import { useUiText } from '@/lib/uiTextContext';
import { ApplicationGroupModal } from './ApplicationGroupModal';
import { ApplicationForm } from './applications/ApplicationForm';
import { OsChooser } from './applications/OsChooser';
import { ApplicationTable } from './applications/ApplicationTable';
import type { ApplicationSummary } from './applications/types';
import { useApplicationForm } from './applications/useApplicationForm';

export function ApplicationsPage(): JSX.Element {
  const text = useUiText();
  const [apps, setApps] = useState<ApplicationSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [listError, setListError] = useState<string | null>(null);
  const [deletingId, setDeletingId] = useState<number | null>(null);
  const [pendingDelete, setPendingDelete] = useState<ApplicationSummary | null>(null);
  const [healthApp, setHealthApp] = useState<ApplicationSummary | null>(null);
  const [groupApp, setGroupApp] = useState<ApplicationSummary | null>(null);
  const latestLoad = useRef(0);
  const form = useApplicationForm(loadApplications, setListError);

  async function loadApplications() {
    // Loads can overlap (for example one after a save and one after a deletion). Only the answer of the
    // newest one is shown: an older answer that arrives last would bring back a list that is out of date.
    const thisLoad = ++latestLoad.current;
    try {
      const list = await api.get<ApplicationSummary[]>(API.APPLICATIONS.LIST);
      if (thisLoad !== latestLoad.current) return;
      setApps(list);
      setListError(null);
    } catch (err) {
      if (thisLoad !== latestLoad.current) return;
      setListError(err instanceof ApiError ? err.message : 'Failed to load applications.');
    } finally {
      if (thisLoad === latestLoad.current) setLoading(false);
    }
  }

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
        title={text('menu.applications')}
        description={text('page.applications.description')}
        actions={<Button onClick={form.openNew}>+ {text('applicationList.button.add')}</Button>}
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

      {form.isChoosing && <OsChooser onChoose={form.chooseOs} onCancel={form.close} />}

      {form.isOpen && <ApplicationForm controller={form} />}

      {/* The list is hidden while the form is open. */}
      {!form.isOpen &&
        (loading ? (
          <LoadingBlock label={text('applicationList.loading')} className="py-10" />
        ) : apps.length === 0 ? (
          <Card className="p-8 text-center text-sm text-muted">{text('applicationList.none')}</Card>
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
