import { type SyntheticEvent, useEffect, useRef, useState } from 'react';

import { Button } from '../components/Button.tsx';
import { ErrorMessage } from '../components/feedback.tsx';
import { TextField } from '../components/fields.tsx';
import { t } from '../i18n/messages.ts';
import { navigate, returnPath } from '../router.ts';
import { useSession } from '../session/context.ts';

/** Sign-in (specification 09, Login). After signing in it returns to the page the session ended on. */
export function LoginPage({ search }: { search: string }) {
  const { signIn } = useSession();
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [missing, setMissing] = useState<{ username: boolean; password: boolean }>({ username: false, password: false });
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  const summary = useRef<HTMLDivElement>(null);
  const reason = new URLSearchParams(search).get('reason');

  useEffect(() => {
    if (missing.username || missing.password) {
      summary.current?.focus();
    }
  }, [missing]);

  const submit = async (event: SyntheticEvent) => {
    event.preventDefault();
    const nowMissing = { username: username.trim() === '', password: password === '' };
    setMissing(nowMissing);
    if (nowMissing.username || nowMissing.password) {
      return;
    }
    setBusy(true);
    setError(null);
    try {
      await signIn(username, password);
      navigate(returnPath(search), true);
    } catch (failure) {
      setError(failure);
      setPassword('');
      setBusy(false);
    }
  };

  return (
    <main id="main" className="do-login" tabIndex={-1}>
      <form className="do-login__card" noValidate onSubmit={(event) => void submit(event)}>
        <h1>{t('login.title')}</h1>
        {reason === 'expired' && <p className="do-notice">{t('login.expired')}</p>}
        {reason === 'signedOut' && <p className="do-notice">{t('login.signedOut')}</p>}
        {(missing.username || missing.password) && (
          <div ref={summary} tabIndex={-1} role="alert" className="do-error">
            <p>{t('common.errorSummary')}</p>
            <ul>
              {missing.username && <li><a href="#login-username">{t('login.username')}: {t('field.required')}</a></li>}
              {missing.password && <li><a href="#login-password">{t('login.password')}: {t('field.required')}</a></li>}
            </ul>
          </div>
        )}
        {error !== null && <ErrorMessage error={error} />}
        <TextField
          id="login-username"
          label={t('login.username')}
          autoComplete="username"
          value={username}
          error={missing.username ? t('field.required') : null}
          onChange={(event) => {
            setUsername(event.target.value);
          }}
        />
        <TextField
          id="login-password"
          label={t('login.password')}
          type="password"
          autoComplete="current-password"
          value={password}
          error={missing.password ? t('field.required') : null}
          onChange={(event) => {
            setPassword(event.target.value);
          }}
        />
        <Button type="submit" variant="primary" disabled={busy}>
          {busy ? t('login.submitting') : t('login.submit')}
        </Button>
      </form>
    </main>
  );
}
