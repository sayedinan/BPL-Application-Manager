import { useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { api, ApiError } from '@/api/client';
import { API } from '@/api/endpoints';
import { useAuth } from '@/auth/AuthContext';
import { Button } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { AuthLayout } from '@/auth/AuthLayout';
import { Alert } from '@/components/ui/Alert';
import { PasswordInput } from '@/components/ui/PasswordInput';
import { useUiText } from '@/lib/uiTextContext';

interface ChangePasswordResponse {
  id: string;
  username: string;
  role: string;
  mustChangePassword: boolean;
}


export function RealChangePasswordPage(): JSX.Element {
  const t = useUiText();
  const { user, setUser } = useAuth();
  const navigate = useNavigate();
  const [oldPassword, setOldPassword] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    setError(null);
    if (newPassword.length < 8) {
      setError('New password must be at least 8 characters.');
      return;
    }
    if (
      !/[a-z]/.test(newPassword) ||
      !/[A-Z]/.test(newPassword) ||
      !/\d/.test(newPassword) ||
      !/[^A-Za-z0-9]/.test(newPassword)
    ) {
      setError('New password must include an uppercase letter, a lowercase letter, a number, and a symbol.');
      return;
    }
    if (newPassword !== confirmPassword) {
      setError('New password and confirmation do not match.');
      return;
    }
    if (newPassword === oldPassword) {
      setError('New password must differ from the current password.');
      return;
    }
    if (!user) {
      setError('Your session could not be verified. Please sign in again.');
      return;
    }
    setSubmitting(true);
    try {
      const result = await api.post<ChangePasswordResponse>(
        API.AUTH.CHANGE_PASSWORD,
        { username: user.username, oldPassword, newPassword },
        { skipAuthRedirect: true },
      );
      setUser({ ...user, mustChangePassword: result.mustChangePassword });
      navigate('/', { replace: true });
    } catch (err) {
      if (err instanceof ApiError) {
        setError(err.code === 'INVALID_CREDENTIALS' ? 'Current password is incorrect.' : err.message);
      } else {
        setError('Something went wrong. Please try again.');
      }
    } finally {
      setSubmitting(false);
    }
  }

  const content = (
    <div data-change-password-page="real">
      <div className="mb-6">
        <h1 className="text-2xl font-bold tracking-tight text-ink">{t('changePassword.title')}</h1>
        <p className="mt-1 text-sm text-muted">
          {user?.mustChangePassword ? 'You must set a new password before continuing.' : t('changePassword.intro')}
        </p>
      </div>

      <form onSubmit={handleSubmit} className="space-y-4" noValidate>
        <div>
          <label htmlFor="oldPassword" className="block text-sm font-medium text-ink">
            {t('changePassword.label.currentPassword')}
          </label>
          <PasswordInput
            id="oldPassword"
            autoComplete="current-password"
            value={oldPassword}
            onChange={(e) => setOldPassword(e.target.value)}
            className="mt-1"
            required
            autoFocus
          />
        </div>

        <div>
          <label htmlFor="newPassword" className="block text-sm font-medium text-ink">
            {t('changePassword.label.newPassword')}
          </label>
          <PasswordInput
            id="newPassword"
            autoComplete="new-password"
            value={newPassword}
            onChange={(e) => setNewPassword(e.target.value)}
            className="mt-1"
            minLength={8}
            required
          />
        </div>

        <div>
          <label htmlFor="confirmPassword" className="block text-sm font-medium text-ink">
            {t('changePassword.label.confirmPassword')}
          </label>
          <PasswordInput
            id="confirmPassword"
            autoComplete="new-password"
            value={confirmPassword}
            onChange={(e) => setConfirmPassword(e.target.value)}
            className="mt-1"
            minLength={8}
            required
          />
        </div>

        {error && <Alert>{error}</Alert>}

        <Button type="submit" loading={submitting} className="w-full">
          {submitting ? t('changePassword.button.saving') : t('changePassword.button.save')}
        </Button>
      </form>
    </div>
  );

  // Forced change has no sidebar, so it gets the sign-in layout. A voluntary
  // change happens inside the app shell.
  return user?.mustChangePassword ? (
    <AuthLayout>{content}</AuthLayout>
  ) : (
    <div className="page">
      <Card className="mx-auto max-w-md p-6 sm:p-8">{content}</Card>
    </div>
  );
}
