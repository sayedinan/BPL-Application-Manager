import { useState } from 'react';
import { api } from '@/api/client';
import { API } from '@/api/endpoints';
import type { Role } from '@/auth/AuthContext';
import { Alert } from '@/components/ui/Alert';
import { Button } from '@/components/ui/Button';
import { Modal } from '@/components/ui/Modal';
import { useUiText } from '@/lib/uiTextContext';
import { ApplicationPicker } from './ApplicationPicker';
import { PhoneInput } from './PhoneInput';
import { describeApiError, EMAIL_REGEX, fieldErrorsFrom } from './formErrors';
import { inputClass, labelClass } from './formStyles';
import type { Application, User } from './types';

interface EditUserModalProps {
  /** The account as it was when Edit was pressed. Later reloads of the list do not change the form. */
  user: User;
  applications: Application[];
  canCreateAdmin: boolean;
  /** True while an account is being saved, even by a dialog that was closed since. */
  saving: boolean;
  onSavingChange: (saving: boolean) => void;
  onClose: () => void;
  /** Resolves when the list has been loaded again. */
  onSaved: () => Promise<void>;
}

export function EditUserModal({
  user,
  applications,
  canCreateAdmin,
  saving,
  onSavingChange,
  onClose,
  onSaved,
}: EditUserModalProps): JSX.Element {
  const text = useUiText();
  const [editUsername, setEditUsername] = useState(user.username);
  const [editFullName, setEditFullName] = useState(user.full_name ?? '');
  const [editEmail, setEditEmail] = useState(user.email ?? '');
  // The stored number is null or all 13 digits; the box edits the 9 after "8801".
  const [editPhoneDigits, setEditPhoneDigits] = useState(user.phone_number ? user.phone_number.slice(4) : '');
  const [editRole, setEditRole] = useState<Role>(user.role);
  const [editAssignedIds, setEditAssignedIds] = useState<number[]>(user.assignedApplicationIds ?? []);
  const [editError, setEditError] = useState<string | null>(null);
  const [editErrors, setEditErrors] = useState<Record<string, string>>({});

  function toggleAssigned(appId: number) {
    setEditAssignedIds((ids) => (ids.includes(appId) ? ids.filter((i) => i !== appId) : [...ids, appId]));
  }

  async function handleSaveEdit() {
    const errs: Record<string, string> = {};
    if (!editFullName.trim()) errs.fullName = 'Full name is required.';
    if (!editUsername.trim()) errs.username = 'Username is required.';
    if (!editEmail.trim()) errs.email = 'Email is required.';
    else if (!EMAIL_REGEX.test(editEmail.trim())) errs.email = 'Enter a valid email address.';
    const trimmedDigits = editPhoneDigits.trim();
    if (trimmedDigits && !/^\d{9}$/.test(trimmedDigits)) {
      errs.phoneNumber = 'Phone number must be exactly 9 digits after 8801.';
    }
    setEditErrors(errs);
    if (Object.keys(errs).length > 0) return;

    onSavingChange(true);
    setEditError(null);
    setEditErrors({});
    try {
      await api.put(API.USERS.UPDATE(user.id), {
        username: editUsername.trim(),
        fullName: editFullName.trim(),
        email: editEmail.trim(),
        phoneNumber: trimmedDigits ? `8801${trimmedDigits}` : '',
        role: editRole,
        assignedApplicationIds: editAssignedIds,
      });
      await onSaved();
    } catch (err) {
      const fe = fieldErrorsFrom(err);
      if (fe) setEditErrors(fe);
      else setEditError(describeApiError(err, 'Failed to update user.'));
    } finally {
      onSavingChange(false);
    }
  }

  return (
    <Modal onClose={onClose}>
      <div className="border-b border-rule px-5 py-3.5">
        <h2 className="text-base font-semibold text-ink">{text('userForm.title.edit', { name: user.username })}</h2>
      </div>
      <div className="bg-panel p-5">
        <label className="mb-3 block">
          <span className={labelClass}>{text('userForm.label.fullName')}</span>
          <input
            value={editFullName}
            onChange={(e) => setEditFullName(e.target.value)}
            className={inputClass}
            required
          />
          {editErrors.fullName && <span className="mt-1 block text-xs text-danger">{editErrors.fullName}</span>}
        </label>
        <label className="mb-3 block">
          <span className={labelClass}>{text('userForm.label.username')}</span>
          <input
            value={editUsername}
            onChange={(e) => setEditUsername(e.target.value)}
            className={inputClass}
            required
          />
          {editErrors.username && <span className="mt-1 block text-xs text-danger">{editErrors.username}</span>}
        </label>

        <label className="mb-3 block">
          <span className={labelClass}>{text('userForm.label.email')}</span>
          <input
            type="email"
            value={editEmail}
            onChange={(e) => setEditEmail(e.target.value)}
            className={inputClass}
            required
          />
          {editErrors.email && <span className="mt-1 block text-xs text-danger">{editErrors.email}</span>}
        </label>

        <label className="mb-3 block">
          <span className={labelClass}>{text('userForm.label.phoneOptional')}</span>
          <PhoneInput digits={editPhoneDigits} onChange={setEditPhoneDigits} />
          {editErrors.phoneNumber && <span className="mt-1 block text-xs text-danger">{editErrors.phoneNumber}</span>}
        </label>

        <label className="mb-4 block">
          <span className={labelClass}>{text('userForm.label.role')}</span>
          <select
            value={editRole}
            onChange={(e) => setEditRole(e.target.value as Role)}
            className={inputClass}
            disabled={user.role === 'SYS_ADMIN' && !canCreateAdmin}
          >
            <option value="USER">User</option>
            {canCreateAdmin && <option value="ADMIN">Admin</option>}
            {canCreateAdmin && <option value="SYS_ADMIN">Sys.Admin</option>}
          </select>
          {!canCreateAdmin && (
            <span className="mt-1 block text-xs text-muted">
              Only Sys.Admin can change roles to/from Admin or Sys.Admin.
            </span>
          )}
        </label>

        {editRole === 'USER' && (
          <ApplicationPicker applications={applications} selectedIds={editAssignedIds} onToggle={toggleAssigned} />
        )}

        {editRole !== 'USER' && (
          <p className="mb-4 text-xs text-muted">Admin and Sys.Admin see all applications — no assignment needed.</p>
        )}

        {editError && <Alert className="mb-4">{editError}</Alert>}

        <div className="flex gap-2">
          <Button onClick={handleSaveEdit} loading={saving}>
            {saving ? text('userForm.button.saving') : text('userForm.button.save')}
          </Button>
          <Button variant="secondary" onClick={onClose}>
            {text('userForm.button.cancel')}
          </Button>
        </div>
      </div>
    </Modal>
  );
}
