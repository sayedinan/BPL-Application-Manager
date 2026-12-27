import { useState, type FormEvent } from 'react';
import { api } from '@/api/client';
import { API } from '@/api/endpoints';
import type { Role } from '@/auth/AuthContext';
import { Alert } from '@/components/ui/Alert';
import { Button } from '@/components/ui/Button';
import { Modal } from '@/components/ui/Modal';
import { useUiText } from '@/lib/uiTextContext';
import type { CreatedUser } from './CreatedPasswordCard';
import { PhoneInput } from './PhoneInput';
import { describeApiError, EMAIL_REGEX, fieldErrorsFrom } from './formErrors';
import { inputClass, labelClass } from './formStyles';

interface NewUserModalProps {
  canCreateAdmin: boolean;
  /** True while an account is being created, even by a form that was closed since. */
  creating: boolean;
  onCreatingChange: (creating: boolean) => void;
  onClose: () => void;
  /** Resolves when the list has been loaded again. */
  onCreated: (created: CreatedUser) => Promise<void>;
}

/** The form for a new account. It starts empty each time, because closing it removes it. */
export function NewUserModal({
  canCreateAdmin,
  creating,
  onCreatingChange,
  onClose,
  onCreated,
}: NewUserModalProps): JSX.Element {
  const text = useUiText();
  const [newUsername, setNewUsername] = useState('');
  const [newFullName, setNewFullName] = useState('');
  const [newRole, setNewRole] = useState<Role>('USER');
  const [newEmail, setNewEmail] = useState('');
  const [newPhoneDigits, setNewPhoneDigits] = useState('');
  const [formError, setFormError] = useState<string | null>(null); // server-side / duplicate errors
  const [usernameError, setUsernameError] = useState<string | null>(null);
  const [fullNameError, setFullNameError] = useState<string | null>(null);
  const [emailError, setEmailError] = useState<string | null>(null);
  const [phoneError, setPhoneError] = useState<string | null>(null);

  async function handleCreate(e: FormEvent) {
    e.preventDefault();
    setFormError(null);
    setUsernameError(null);
    setFullNameError(null);
    setEmailError(null);
    setPhoneError(null);

    let hasError = false;
    if (!newFullName.trim()) {
      setFullNameError('Full name is required.');
      hasError = true;
    }
    if (!newUsername.trim()) {
      setUsernameError('Username is required.');
      hasError = true;
    }
    if (!newEmail.trim()) {
      setEmailError('Email is required.');
      hasError = true;
    } else if (!EMAIL_REGEX.test(newEmail.trim())) {
      setEmailError('Enter a valid email address.');
      hasError = true;
    }
    const trimmedDigits = newPhoneDigits.trim();
    if (!/^\d{9}$/.test(trimmedDigits)) {
      setPhoneError('Phone number is required — exactly 9 digits after 8801.');
      hasError = true;
    }
    if (hasError) return;

    onCreatingChange(true);
    try {
      const path = newRole === 'USER' ? API.USERS.CREATE : '/users/create-admin';
      const res = await api.post<{ id: string; username: string; role: string; temporaryPassword: string }>(path, {
        username: newUsername.trim(),
        fullName: newFullName.trim(),
        role: newRole,
        email: newEmail.trim(),
        phoneNumber: `8801${trimmedDigits}`,
        assignedApplicationIds: [],
      });
      await onCreated({ username: res.username, temporaryPassword: res.temporaryPassword });
    } catch (err) {
      const fe = fieldErrorsFrom(err);
      if (fe) {
        if (fe.fullName) setFullNameError(fe.fullName);
        if (fe.username) setUsernameError(fe.username);
        if (fe.email) setEmailError(fe.email);
        if (fe.phoneNumber) setPhoneError(fe.phoneNumber);
      } else {
        setFormError(describeApiError(err, 'Failed to create user.'));
      }
    } finally {
      onCreatingChange(false);
    }
  }

  return (
    <Modal onClose={onClose}>
      <form onSubmit={handleCreate} noValidate>
        <div className="border-b border-rule px-5 py-3.5">
          <h2 className="text-base font-semibold text-ink">{text('userForm.title.new')}</h2>
        </div>
        <div className="bg-panel p-5">
          <label className="mb-3 block">
            <span className={labelClass}>{text('userForm.label.fullName')}</span>
            <input
              value={newFullName}
              onChange={(e) => setNewFullName(e.target.value)}
              className={inputClass}
              required
            />
            {fullNameError && <span className="mt-1 block text-xs text-danger">{fullNameError}</span>}
          </label>
          <label className="mb-3 block">
            <span className={labelClass}>{text('userForm.label.username')}</span>
            <input
              value={newUsername}
              onChange={(e) => setNewUsername(e.target.value)}
              className={inputClass}
              required
            />
            {usernameError && <span className="mt-1 block text-xs text-danger">{usernameError}</span>}
          </label>
          <label className="mb-3 block">
            <span className={labelClass}>{text('userForm.label.email')}</span>
            <input
              type="email"
              value={newEmail}
              onChange={(e) => setNewEmail(e.target.value)}
              className={inputClass}
              required
            />
            {emailError && <span className="mt-1 block text-xs text-danger">{emailError}</span>}
          </label>

          <label className="mb-3 block">
            <span className={labelClass}>{text('userForm.label.phone')}</span>
            <PhoneInput digits={newPhoneDigits} onChange={setNewPhoneDigits} required />
            {phoneError && <span className="mt-1 block text-xs text-danger">{phoneError}</span>}
          </label>

          <label className="mb-4 block">
            <span className={labelClass}>{text('userForm.label.role')}</span>
            <select value={newRole} onChange={(e) => setNewRole(e.target.value as Role)} className={inputClass}>
              <option value="USER">User</option>
              {canCreateAdmin && <option value="ADMIN">Admin</option>}
              {canCreateAdmin && <option value="SYS_ADMIN">Sys.Admin</option>}
            </select>
            {!canCreateAdmin && (
              <span className="mt-1 block text-xs text-muted">Only Sys.Admin can create Admin accounts.</span>
            )}
          </label>
          {formError && <Alert className="mb-4">{formError}</Alert>}
          <Button type="submit" loading={creating}>
            {creating ? text('userForm.button.creating') : text('userForm.button.create')}
          </Button>
        </div>
      </form>
    </Modal>
  );
}
