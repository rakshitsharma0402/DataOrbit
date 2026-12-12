import { isMessageKey, t } from '../i18n/messages.ts';
import { ApiError } from './client.ts';

/** A plain sentence for a failure, chosen by its stable code (specification 09, principle 10). */
export function messageFor(error: unknown): string {
  if (!(error instanceof ApiError)) {
    return t('error.unknown');
  }
  if (error.status === 0) {
    return t('error.network');
  }
  if (error.code === 'LOGIN_RATE_LIMITED') {
    return t('error.LOGIN_RATE_LIMITED', { seconds: error.retryAfterSeconds ?? 60 });
  }
  const key = `error.${error.code}`;
  return isMessageKey(key) ? t(key) : t('error.unknown');
}

/** The correlation ID to quote when reporting a failure, if the server sent one. */
export function referenceOf(error: unknown): string | null {
  return error instanceof ApiError ? (error.problem?.correlationId ?? null) : null;
}
