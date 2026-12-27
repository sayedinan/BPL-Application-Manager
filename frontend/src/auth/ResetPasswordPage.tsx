import { useLayoutEffect, useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { api, ApiError } from '@/api/client';
import { API } from '@/api/endpoints';
import { Alert } from '@/components/ui/Alert';
import { Button } from '@/components/ui/Button';
import { PasswordInput } from '@/components/ui/PasswordInput';
import { AuthLayout } from '@/auth/AuthLayout';
import { useUiText } from '@/lib/uiTextContext';

/** Reads `#token=...`. Changes nothing: StrictMode runs a state initialiser twice. */
function readTokenFromHash(): string | null {
  return new URLSearchParams(window.location.hash.replace(/^#/, '')).get('token');
}

export function ResetPasswordPage(): JSX.Element {
  const t = useUiText();
  // Kept in state, so a re-render never reads the already-cleared hash.
  const [token] = useState<string | null>(readTokenFromHash);
  // Removes the token from the address bar and history before the browser paints.
  useLayoutEffect(() => {
    if (window.location.hash) {
      window.history.replaceState(window.history.state, '', window.location.pathname + window.location.search);
    }
  }, []);
  const navigate = useNavigate();
  const [newPassword, setNewPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [linkProblem, setLinkProblem] = useState(false);
  const [submitting, setSubmitting] = useState(false);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    setError(null);
    setLinkProblem(false);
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
    setSubmitting(true);
    try {
      await api.post(API.AUTH.RESET_PASSWORD, { token, newPassword }, { skipAuthRedirect: true });
      navigate('/login', {
        replace: true,
        state: { notice: 'Password changed. Sign in with your new password.' },
      });
    } catch (err) {
      if (err instanceof ApiError && err.status === 400) {
        setError(err.message);
        setLinkProblem(err.code === 'INVALID_RESET_TOKEN');
      } else if (err instanceof ApiError && err.status === 429) {
        setError('Too many attempts. Please wait a few minutes and try again.');
      } else {
        setError('Something went wrong. Please try again.');
      }
    } finally {
      setSubmitting(false);
    }
  }

  const newLink = (
    <Link to="/forgot-password" className="font-medium text-brand-600 hover:underline">
      {t('resetPassword.link.newLink')}
    </Link>
  );

  if (!token) {
    return (
      <AuthLayout>
        <h1 className="mb-1 text-2xl font-bold tracking-tight text-ink">{t('resetPassword.title')}</h1>
        <p className="mb-4 text-sm text-ink">This link is invalid or has expired. Request a new one.</p>
        <p className="text-sm">{newLink}</p>
      </AuthLayout>
    );
  }

  return (
    <AuthLayout>
      <h1 className="mb-1 text-2xl font-bold tracking-tight text-ink">{t('resetPassword.title')}</h1>
      <p className="mb-6 text-sm text-muted">{t('resetPassword.intro')}</p>

      <form onSubmit={handleSubmit} className="space-y-4" noValidate>
        <div>
          <label htmlFor="newPassword" className="block text-sm font-semibold text-ink">
            {t('resetPassword.label.newPassword')}
          </label>
          <PasswordInput
            id="newPassword"
            autoComplete="new-password"
            value={newPassword}
            onChange={(e) => setNewPassword(e.target.value)}
            disabled={submitting}
            className="mt-1"
          />
        </div>
        <div>
          <label htmlFor="confirmPassword" className="block text-sm font-semibold text-ink">
            {t('resetPassword.label.confirmPassword')}
          </label>
          <PasswordInput
            id="confirmPassword"
            autoComplete="new-password"
            value={confirmPassword}
            onChange={(e) => setConfirmPassword(e.target.value)}
            disabled={submitting}
            className="mt-1"
          />
        </div>

        {error && <Alert>{error}</Alert>}
        {(linkProblem || error) && <p className="text-sm">{newLink}</p>}

        <Button type="submit" loading={submitting} className="w-full">
          {submitting ? t('resetPassword.button.saving') : t('resetPassword.button.save')}
        </Button>
      </form>
    </AuthLayout>
  );
}
