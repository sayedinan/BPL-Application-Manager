// The Users page: loads the accounts and deletes them. The table and the dialogs are in `users/`.
import { useEffect, useState } from 'react';
import { api, ApiError } from '@/api/client';
import { API } from '@/api/endpoints';
import { useAuth } from '@/auth/AuthContext';
import { Alert } from '@/components/ui/Alert';
import { Button } from '@/components/ui/Button';
import { Card, PageHeader } from '@/components/ui/Card';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { LoadingBlock } from '@/components/ui/Spinner';
import { CreatedPasswordCard, type CreatedUser } from './users/CreatedPasswordCard';
import { EditUserModal } from './users/EditUserModal';
import { NewUserModal } from './users/NewUserModal';
import { UserDetailsModal } from './users/UserDetailsModal';
import { UserTable } from './users/UserTable';
import type { Application, User } from './users/types';

export function UsersPage(): JSX.Element {
  const { user: currentUser } = useAuth();
  const canCreateAdmin = currentUser?.role === 'SYS_ADMIN';

  const [users, setUsers] = useState<User[]>([]);
  const [applications, setApplications] = useState<Application[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  // Which dialog is open, and for whom.
  const [showForm, setShowForm] = useState(false);
  const [detailsUserId, setDetailsUserId] = useState<string | null>(null);
  const [editingUser, setEditingUser] = useState<User | null>(null);
  const [pendingDelete, setPendingDelete] = useState<User | null>(null);

  // Held here, not in the dialogs: closing a dialog does not cancel its request, and until that has
  // finished, a reopened dialog must not send another.
  const [creating, setCreating] = useState(false);
  const [savingEdit, setSavingEdit] = useState(false);

  const [deletingId, setDeletingId] = useState<string | null>(null);
  const [createdResult, setCreatedResult] = useState<CreatedUser | null>(null);

  async function loadUsers() {
    try {
      const list = await api.get<User[]>(API.USERS.LIST);
      setUsers(list);
      setError(null);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load users.');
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
      setError('You cannot delete your own account.');
      return;
    }
    setPendingDelete(user);
  }

  async function confirmDelete() {
    if (!pendingDelete) return;
    const user = pendingDelete;
    setDeletingId(user.id);
    try {
      await api.delete(API.USERS.DELETE(user.id));
      await loadUsers();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : `Failed to delete ${user.username}.`);
    } finally {
      setDeletingId(null);
      setPendingDelete(null);
    }
  }

  const appNameById = new Map(applications.map((a) => [a.id, a.name]));
  // Looked up each time, so that the open dialog shows the latest reload of the list.
  const detailsUser = detailsUserId !== null ? (users.find((u) => u.id === detailsUserId) ?? null) : null;

  return (
    <div className="page">
      <PageHeader
        title="Users"
        description="Manage accounts, roles, and application assignments."
        actions={<Button onClick={() => setShowForm(true)}>+ Add User</Button>}
      />

      {error && <Alert className="mb-4">{error}</Alert>}

      {createdResult && <CreatedPasswordCard result={createdResult} onDismiss={() => setCreatedResult(null)} />}

      {showForm && (
        <NewUserModal
          canCreateAdmin={canCreateAdmin}
          creating={creating}
          onCreatingChange={setCreating}
          onClose={() => setShowForm(false)}
          onCreated={async (created) => {
            setCreatedResult(created);
            setShowForm(false);
            await loadUsers();
          }}
        />
      )}

      {loading ? (
        <LoadingBlock className="py-10" />
      ) : users.length === 0 ? (
        <Card className="p-8 text-center text-sm text-muted">No users yet.</Card>
      ) : (
        <UserTable
          users={users}
          viewer={currentUser}
          appNameById={appNameById}
          deletingId={deletingId}
          onView={(user) => setDetailsUserId(user.id)}
          onEdit={setEditingUser}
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
            setEditingUser(null);
            await loadUsers();
          }}
        />
      )}
    </div>
  );
}
