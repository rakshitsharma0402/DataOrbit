import { useState } from 'react';

import type { EventEnvelope, Workspace } from '../api/types.ts';
import { EmptyState } from '../components/feedback.tsx';
import { t } from '../i18n/messages.ts';
import { useLiveEvents } from '../live/context.ts';

const MAX_EVENTS = 20;

/**
 * The workspace's start page in M1: its name, the account's role and the live activity of the
 * workspace as events arrive. The overview of M5 replaces the activity list.
 */
export function HomePage({ workspace }: { workspace: Workspace }) {
  const [events, setEvents] = useState<EventEnvelope[]>([]);
  useLiveEvents(
    (event) => {
      if (event.workspaceId === workspace.workspaceId) {
        setEvents((current) => [event, ...current].slice(0, MAX_EVENTS));
      }
    },
    () => undefined,
  );

  return (
    <>
      <h1>{t('home.title', { workspace: workspace.name })}</h1>
      <p>{t('home.role', { role: t(`role.${workspace.role}`) })}</p>
      <section aria-labelledby="activity-heading">
        <h2 id="activity-heading">{t('home.activity')}</h2>
        {events.length === 0 ? (
          <EmptyState title={t('home.noActivity')} />
        ) : (
          <ol className="do-activity" aria-live="polite">
            {events.map((event) => (
              <li key={event.eventId}>
                {t('event.at', { type: event.type, time: new Date(event.occurredAt).toLocaleString() })}
              </li>
            ))}
          </ol>
        )}
      </section>
    </>
  );
}
