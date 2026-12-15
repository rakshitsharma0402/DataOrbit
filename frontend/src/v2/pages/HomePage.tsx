import { useCallback, useEffect, useState } from 'react';

import type { EventEnvelope, IngestionRequest, Job, Overview, PageBody, Workspace } from '../api/types.ts';
import { DataTable } from '../components/DataTable.tsx';
import { EmptyState, ErrorMessage, Skeleton, StatusBadge } from '../components/feedback.tsx';
import { SelectField } from '../components/fields.tsx';
import { Link } from '../components/Link.tsx';
import { isMessageKey, t } from '../i18n/messages.ts';
import { useLiveEvents } from '../live/context.ts';
import { useSession } from '../session/context.ts';
import { formatBytes, formatDate } from './catalog/catalogFormat.ts';
import { dispositionTone, ingestionApi, ingestionPaths } from './ingestion/ingestionFormat.ts';

const MAX_EVENTS = 20;
const RECENT = 5;
const WINDOWS = [1, 7, 30, 90];

interface Data {
  overview: Overview;
  ingestion: IngestionRequest[];
  failures: Job[];
}

/**
 * The workspace overview (book 5.16, specification 09): assets, versions and storage use, ingestion,
 * job and quality outcomes over a chosen period from the overview projection, the latest ingestions
 * and failed jobs, the application's health, and the live activity of the workspace. Reloads on
 * events, since every count follows an event.
 */
export function HomePage({ workspace }: { workspace: Workspace }) {
  const { api } = useSession();
  const ws = workspace.workspaceId;
  const [days, setDays] = useState(7);
  const [data, setData] = useState<Data | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [events, setEvents] = useState<EventEnvelope[]>([]);

  const load = useCallback(() => {
    Promise.all([
      api.get<Overview>(`/api/v2/workspaces/${ws}/overview?days=${String(days)}`),
      api.get<PageBody<IngestionRequest>>(`${ingestionApi.requests(ws)}?size=${String(RECENT)}`),
      api.get<PageBody<Job>>(`${ingestionApi.jobs(ws)}?state=FAILED&size=${String(RECENT)}`),
    ])
      .then(([overview, ingestion, failures]) => {
        setData({ overview, ingestion: ingestion.items, failures: failures.items });
        setError(null);
      })
      .catch((failure: unknown) => {
        setError(failure);
      });
  }, [api, ws, days]);

  useEffect(load, [load]);
  useLiveEvents(
    (event) => {
      if (event.workspaceId === ws) {
        setEvents((current) => [event, ...current].slice(0, MAX_EVENTS));
        load();
      }
    },
    load,
  );

  return (
    <>
      <h1>{t('home.title', { workspace: workspace.name })}</h1>
      <p>{t('home.role', { role: t(`role.${workspace.role}`) })}</p>
      <SelectField label={t('overview.window')} value={String(days)}
        options={WINDOWS.map((value) => ({ value: String(value), label: t('overview.days', { days: value }) }))}
        onChange={(event) => { setDays(Number(event.target.value)); }} />
      {error !== null && <ErrorMessage error={error} />}
      {data === null && error === null && <Skeleton />}
      {data !== null && <OverviewSections workspaceId={ws} data={data} />}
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

function OverviewSections({ workspaceId, data }: { workspaceId: string; data: Data }) {
  const { overview } = data;
  const health = `health.${overview.health}`;
  const healthLabel = isMessageKey(health) ? t(health) : overview.health;
  return (
    <>
      <p>
        <StatusBadge tone={overview.health === 'UP' ? 'success' : 'danger'}
          label={t('overview.healthState', { state: healthLabel })} />
      </p>
      <section aria-labelledby="overview-totals">
        <h2 id="overview-totals">{t('overview.totals')}</h2>
        <Stats items={[
          [t('overview.assets'), overview.assets.toLocaleString()],
          [t('overview.versions'), overview.availableVersions.toLocaleString()],
          [t('overview.storage'), formatBytes(overview.storageBytes)],
        ]} />
      </section>
      <section aria-labelledby="overview-ingestion">
        <h2 id="overview-ingestion">{t('overview.ingestion', { days: overview.days })}</h2>
        <Stats items={[
          [t('overview.completed'), overview.ingestion.completed.toLocaleString()],
          [t('overview.quarantined'), overview.ingestion.quarantined.toLocaleString()],
          [t('overview.failed'), overview.ingestion.failed.toLocaleString()],
        ]} />
      </section>
      <section aria-labelledby="overview-quality">
        <h2 id="overview-quality">{t('overview.quality', { days: overview.days })}</h2>
        <Stats items={[
          [t('overview.passed'), overview.quality.passed.toLocaleString()],
          [t('overview.qualityFailed'), overview.quality.failed.toLocaleString()],
          [t('overview.qualityError'), overview.quality.error.toLocaleString()],
        ]} />
      </section>
      <section aria-labelledby="overview-jobs">
        <h2 id="overview-jobs">{t('overview.jobs', { days: overview.days })}</h2>
        <DataTable
          caption={t('overview.jobs', { days: overview.days })}
          rows={overview.jobs}
          rowKey={(job) => job.kind}
          empty={<EmptyState title={t('overview.noJobs')} />}
          columns={[
            { key: 'kind', header: t('overview.kind'), render: (job) => kindLabel(job.kind) },
            { key: 'succeeded', header: t('overview.succeeded'), numeric: true, render: (job) => job.succeeded },
            { key: 'failed', header: t('overview.failed'), numeric: true, render: (job) => job.failed },
            { key: 'review', header: t('overview.recoveryRequired'), numeric: true, render: (job) => job.recoveryRequired },
            { key: 'cancelled', header: t('overview.cancelled'), numeric: true, render: (job) => job.cancelled },
          ]}
        />
      </section>
      <section aria-labelledby="overview-recent-ingestion">
        <h2 id="overview-recent-ingestion">{t('overview.recentIngestion')}</h2>
        <DataTable
          caption={t('overview.recentIngestion')}
          rows={data.ingestion}
          rowKey={(request) => request.requestId}
          empty={<EmptyState title={t('overview.noIngestion')} />}
          columns={[
            {
              key: 'file',
              header: t('overview.file'),
              render: (request) => (
                <Link href={ingestionPaths.request(workspaceId, request.requestId)}>
                  {request.originalFilename ?? t('ingestion.noFile')}
                </Link>
              ),
            },
            {
              key: 'result',
              header: t('overview.result'),
              render: (request) => (
                <StatusBadge tone={dispositionTone(request.disposition)} label={t(`disposition.${request.disposition}`)} />
              ),
            },
            { key: 'when', header: t('overview.when'), render: (request) => formatDate(request.updatedAt) },
          ]}
        />
      </section>
      <section aria-labelledby="overview-failures">
        <h2 id="overview-failures">{t('overview.recentFailures')}</h2>
        <DataTable
          caption={t('overview.recentFailures')}
          rows={data.failures}
          rowKey={(job) => job.jobId}
          empty={<EmptyState title={t('overview.noFailures')} />}
          columns={[
            {
              key: 'kind',
              header: t('overview.kind'),
              render: (job) => job.kind === 'INGESTION'
                ? <Link href={ingestionPaths.request(workspaceId, job.subjectId)}>{kindLabel(job.kind)}</Link>
                : kindLabel(job.kind),
            },
            { key: 'reason', header: t('overview.failure'), render: (job) => job.failureCode ?? t('delivery.none') },
            { key: 'when', header: t('overview.when'), render: (job) => formatDate(job.finishedAt ?? job.updatedAt) },
          ]}
        />
      </section>
      <p>{t('overview.asOf', { time: formatDate(overview.asOf) })}</p>
    </>
  );
}

function Stats({ items }: { items: [string, string][] }) {
  return (
    <dl className="do-stats">
      {items.map(([label, value]) => (
        <div key={label}>
          <dt>{label}</dt>
          <dd>{value}</dd>
        </div>
      ))}
    </dl>
  );
}

function kindLabel(kind: string): string {
  const key = `jobKind.${kind}`;
  return isMessageKey(key) ? t(key) : kind;
}
