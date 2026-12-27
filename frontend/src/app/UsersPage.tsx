// The Users page: loads the accounts and deletes them. The table and the dialogs are in `users/`.
import { useEffect, useRef, useState } from 'react';
import { api, ApiError } from '@/api/client';
import { API } from '@/api/endpoints';
import { useAuth } from '@/auth/AuthContext';
import { Alert } from '@/components/ui/Alert';
import { Button } from '@/components/ui/Button';
import { Card, PageHeader } from '@/components/ui/Card';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { LoadingBlock } from '@/components/ui/Spinner';
import { useUiText } from '@/lib/uiTextContext';
import { CreatedPasswordCard, type CreatedUser } from './users/CreatedPasswordCard';
import { EditUserModal } from './users/EditUserModal';
import { NewUserModal } from './users/NewUserModal';
import { UserDetailsModal } from './users/UserDetailsModal';
import { UserTable } from './users/UserTable';
import type { Application, User } from './users/types';

export function UsersPage(): JSX.Element {
  const text = useUiText();
  const { user: currentUser } = useAuth();
  const canCreateAdmin = currentUser?.role === 'SYS_ADMIN';

  const [users, setUsers] = useState<User[]>([]);
  const [applications, setApplications] = useState<Application[]>([]);
  const [loading, setLoading] = useState(true);
  // Kept apart: a reload that succeeds must not hide that a deletion failed.
  const [loadError, setLoadError] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);

  // Which dialog is open, and for whom.
  const [showForm, setShowForm] = useState(false);
  const [detailsUserId, setDetailsUserId] = useState<string | null>(null);
  const [editingUser, setEditingUser] = useState<User | null>(null);
  const [pendingDelete, setPendingDelete] = useState<User | null>(null);

  // Held here, not in the dialogs: closing a dialog does not cancel its request, and until that has
  // finished, a reopened dialog must not send another.
  const [creating, setCreating] = useState(false);
  const [savingEdit, setSavingEdit] = useState(false);

  // Counts the dialogs opened so far. An answer that arrives late closes its own dialog only: not one
  // that was opened since.
  const formSession = useRef(0);
  const editSession = useRef(0);

  const [deletingId, setDeletingId] = useState<string | null>(null);
  const [createdResult, setCreatedResult] = useState<CreatedUser | null>(null);

  async function loadUsers() {
    try {
      const list = await api.get<User[]>(API.USERS.LIST);
      setUsers(list);
      setLoadError(null);
    } catch (err) {
      setLoadError(err instanceof ApiError ? err.message : 'Failed to load users.');
    } finally {
      setLoading(false);
    }
  }

  async function loadApplications() {
    try {
      const list = await api.get<Application[]>(API.APPLICATIONS.LIST);
      setApplications(list);
    } catch {
      // Non-fatal — assignment checkboxes just won't render.
    }
  }

  useEffect(() => {
    void loadUsers();
    void loadApplications();
    const interval = setInterval(() => void loadUsers(), 15000);
    return () => clearInterval(interval);
  }, []);

  function handleDelete(user: User) {
    if (currentUser && user.id === currentUser.id) {
      // Defense in depth — the backend also rejects this
      // (SELF_DELETE_FORBIDDEN), but no point round-tripping.
      setActionError('You cannot delete your own account.');
      return;
    }
    setPendingDelete(user);
  }

  async function confirmDelete() {
    if (!pendingDelete) return;
    const user = pendingDelete;
    setActionError(null);
    setDeletingId(user.id);
    try {
      await api.delete(API.USERS.DELETE(user.id));
      await loadUsers();
    } catch (err) {
      setActionError(err instanceof ApiError ? err.message : `Failed to delete ${user.username}.`);
    } finally {
      setDeletingId(null);
      setPendingDelete(null);
    }
  }

  const thisFormSession = formSession.current;
  const thisEditSession = editSession.current;
  const appNameById = new Map(applications.map((a) => [a.id, a.name]));
  // Looked up each time, so that the open dialog shows the latest reload of the list.
  const detailsUser = detailsUserId !== null ? (users.find((u) => u.id === detailsUserId) ?? null) : null;

  return (
    <div className="page">
      <PageHeader
        title={text('menu.users')}
        description={text('page.users.description')}
        actions={
          <Button
            onClick={() => {
              formSession.current += 1;
              setShowForm(true);
            }}
          >
            + {text('userList.button.add')}
          </Button>
        }
      />

      {loadError && <Alert className="mb-4">{loadError}</Alert>}
      {actionError && <Alert className="mb-4">{actionError}</Alert>}

      {createdResult && <CreatedPasswordCard result={createdResult} onDismiss={() => setCreatedResult(null)} />}

      {showForm && (
        <NewUserModal
          canCreateAdmin={canCreateAdmin}
          creating={creating}
          onCreatingChange={setCreating}
          onClose={() => setShowForm(false)}
          onCreated={async (created) => {
            setCreatedResult(created);
            if (formSession.current === thisFormSession) setShowForm(false);
            await loadUsers();
          }}
        />
      )}

      {loading ? (
        <LoadingBlock className="py-10" label={text('userList.loading')} />
      ) : users.length === 0 ? (
        <Card className="p-8 text-center text-sm text-muted">{text('userList.none')}</Card>
      ) : (
        <UserTable
          users={users}
          viewer={currentUser}
          appNameById={appNameById}
          deletingId={deletingId}
          onView={(user) => setDetailsUserId(user.id)}
          onEdit={(user) => {
            editSession.current += 1;
            setEditingUser(user);
          }}
          onDelete={handleDelete}
        />
      )}

      {pendingDelete && (
        <ConfirmDialog
          title="Delete user?"
          message={
            <>
              You are about to permanently delete <strong>{pendingDelete.full_name ?? pendingDelete.username}</strong> (
              <span className="font-mono text-xs">{pendingDelete.username}</span>). This cannot be undone.
            </>
          }
          loading={deletingId === pendingDelete.id}
          onConfirm={() => void confirmDelete()}
          onCancel={() => setPendingDelete(null)}
        />
      )}

      {detailsUser && (
        <UserDetailsModal user={detailsUser} appNameById={appNameById} onClose={() => setDetailsUserId(null)} />
      )}

      {editingUser && (
        <EditUserModal
          user={editingUser}
          applications={applications}
          canCreateAdmin={canCreateAdmin}
          saving={savingEdit}
          onSavingChange={setSavingEdit}
          onClose={() => setEditingUser(null)}
          onSaved={async () => {
            if (editSession.current === thisEditSession) setEditingUser(null);
            await loadUsers();
          }}
        />
      )}
    </div>
  );
}
