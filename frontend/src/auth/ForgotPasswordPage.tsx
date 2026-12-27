import { useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { api, ApiError } from '@/api/client';
import { API } from '@/api/endpoints';
import { Alert } from '@/components/ui/Alert';
import { Button } from '@/components/ui/Button';
import { CONTROL } from '@/components/ui/Field';
import { AuthLayout } from '@/auth/AuthLayout';
import { useUiText } from '@/lib/uiTextContext';

export const FORGOT_PASSWORD_MESSAGE =
  "If the account exists and has an email, we've sent a link. Otherwise, ask an admin to reset your password.";

export function ForgotPasswordPage(): JSX.Element {
  const t = useUiText();
  const [value, setValue] = useState('');
  const [message, setMessage] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    setError(null);
    if (!value.trim()) {
      setError('Enter your username or email.');
      return;
    }
    setSubmitting(true);
    try {
      await api.post(API.AUTH.FORGOT_PASSWORD, { usernameOrEmail: value.trim() }, { skipAuthRedirect: true });
      setMessage(FORGOT_PASSWORD_MESSAGE);
    } catch (err) {
      if (err instanceof ApiError && err.status === 429) {
        setError('Too many requests. Wait a minute and try again.');
      } else {
        // Same text for every other outcome so nothing reveals whether the account exists.
        setMessage(FORGOT_PASSWORD_MESSAGE);
      }
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <AuthLayout>
      <h1 className="mb-1 text-2xl font-bold tracking-tight text-ink">{t('forgotPassword.title')}</h1>
      <p className="mb-6 text-sm text-muted">{t('forgotPassword.intro')}</p>

      <form onSubmit={handleSubmit} className="space-y-4" noValidate>
        <div>
          <label htmlFor="usernameOrEmail" className="block text-sm font-semibold text-ink">
            {t('forgotPassword.label.usernameOrEmail')}
          </label>
          <input
            id="usernameOrEmail"
            type="text"
            autoComplete="username"
            value={value}
            onChange={(e) => setValue(e.target.value)}
            disabled={submitting}
            className={`mt-1 ${CONTROL}`}
          />
        </div>

        {error && <Alert>{error}</Alert>}
        {message && <p role="status" className="text-sm text-ink">{message}</p>}

        <Button type="submit" loading={submitting} className="w-full">
          {submitting ? t('forgotPassword.button.sending') : t('forgotPassword.button.send')}
        </Button>
        <p className="text-center text-sm">
          <Link to="/login" className="font-medium text-brand-600 hover:underline">
            {t('forgotPassword.link.back')}
          </Link>
        </p>
      </form>
    </AuthLayout>
  );
}
