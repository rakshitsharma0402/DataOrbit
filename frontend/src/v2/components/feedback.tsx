import { type ReactNode, useCallback, useMemo, useState } from 'react';

import { messageFor, referenceOf } from '../api/errors.ts';
import { t } from '../i18n/messages.ts';
import type { LiveStatus } from '../live/liveUpdates.ts';
import { ToastContext, type Tone } from './toast.ts';

export type { Tone } from './toast.ts';

/** A shape per tone, so colour is never the only signal (specification 09, principle 3). */
const symbols: Readonly<Record<Tone, string>> = {
  success: '✓',
  warning: '!',
  danger: '✕',
  info: 'i',
  neutral: '•',
};

/** A status label with its own colour and symbol. */
export function StatusBadge({ tone, label }: { tone: Tone; label: string }) {
  return (
    <span className={`do-badge do-badge--${tone}`}>
      <span aria-hidden="true" className="do-badge__symbol">
        {symbols[tone]}
      </span>
      {label}
    </span>
  );
}

/** What an empty list or page shows. */
export function EmptyState({ title, children }: { title: string; children?: ReactNode }) {
  return (
    <div className="do-empty">
      <p className="do-empty__title">{title}</p>
      {children}
    </div>
  );
}

/** A failure as a plain sentence with its reference, announced to screen readers. */
export function ErrorMessage({ error }: { error: unknown }) {
  const reference = referenceOf(error);
  return (
    <div role="alert" className="do-error">
      <p>{messageFor(error)}</p>
      {reference !== null && <p className="do-error__reference">{t('error.reference', { correlationId: reference })}</p>}
    </div>
  );
}

/** Placeholder lines while content loads. */
export function Skeleton({ lines = 3 }: { lines?: number }) {
  return (
    <div className="do-skeleton" aria-busy="true" aria-live="polite">
      <span className="do-visually-hidden">{t('app.loading')}</span>
      {Array.from({ length: lines }, (_, index) => (
        <span key={index} className="do-skeleton__line" aria-hidden="true" />
      ))}
    </div>
  );
}

/** Whether live updates flow; shown in the frame (specification 09, principle 8). */
export function LiveIndicator({ status }: { status: LiveStatus }) {
  const tone: Tone = status === 'live' ? 'success' : status === 'paused' ? 'warning' : 'neutral';
  return (
    <span role="status" className="do-live">
      <StatusBadge tone={tone} label={t(`live.${status}`)} />
    </span>
  );
}

interface Toast {
  id: number;
  message: string;
  tone: Tone;
}


/** Short confirmations in a polite live region; each can be dismissed with the keyboard. */
export function ToastProvider({ children }: { children: ReactNode }) {
  const [toasts, setToasts] = useState<Toast[]>([]);
  const dismiss = useCallback((id: number) => {
    setToasts((current) => current.filter((toast) => toast.id !== id));
  }, []);
  const show = useCallback(
    (message: string, tone: Tone = 'success') => {
      const id = Date.now() + Math.random();
      setToasts((current) => [...current.slice(-2), { id, message, tone }]);
      setTimeout(() => {
        dismiss(id);
      }, 8000);
    },
    [dismiss],
  );
  const value = useMemo(() => ({ show }), [show]);
  return (
    <ToastContext.Provider value={value}>
      {children}
      <div className="do-toasts" role="status" aria-live="polite">
        {toasts.map((toast) => (
          <div key={toast.id} className={`do-toast do-toast--${toast.tone}`}>
            <span>{toast.message}</span>
            <button type="button" className="do-toast__dismiss" aria-label={t('common.dismiss')} onClick={() => { dismiss(toast.id); }}>
              ×
            </button>
          </div>
        ))}
      </div>
    </ToastContext.Provider>
  );
}
