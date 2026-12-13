import { useCallback, useEffect, useState } from 'react';

import { messageFor } from '../../api/errors.ts';
import type { IngestionRequest, Job, MaintenanceTask, PageBody, Workspace } from '../../api/types.ts';
import { Button } from '../../components/Button.tsx';
import { DataTable } from '../../components/DataTable.tsx';
import { ConfirmDialog } from '../../components/Dialog.tsx';
import { EmptyState, ErrorMessage, Skeleton } from '../../components/feedback.tsx';
import { Link } from '../../components/Link.tsx';
import { useToast } from '../../components/toast.ts';
import { t } from '../../i18n/messages.ts';
import { useLiveEvents } from '../../live/context.ts';
import { useSession } from '../../session/context.ts';
import { formatDate } from '../catalog/catalogFormat.ts';
import { ingestionApi, ingestionPaths } from './ingestionFormat.ts';

interface Queue {
  jobs: Job[];
  uploads: IngestionRequest[];
  tasks: MaintenanceTask[];
}

type Action =
  | { kind: 'job'; job: Job; action: 'RETRY' | 'CLOSE' }
  | { kind: 'upload'; request: IngestionRequest }
  | { kind: 'task'; task: MaintenanceTask; action: 'RETRY' | 'CLOSE' };

/**
 * The review queue of a workspace (specification 09, Review): jobs and uploads in
 * {@code RECOVERY_REQUIRED} and blocked maintenance tasks, each with its confirmed actions. Every
 * action is re-checked by the server against the current evidence; nothing here deletes on its own.
 */
export function ReviewQueuePage({ workspace }: { workspace: Workspace }) {
  const { api } = useSession();
  const toast = useToast();
  const [queue, setQueue] = useState<Queue | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [pending, setPending] = useState<Action | null>(null);
  const [busy, setBusy] = useState(false);
  const ws = workspace.workspaceId;

  const load = useCallback(() => {
    Promise.all([
      api.get<PageBody<Job>>(`${ingestionApi.jobs(ws)}?state=RECOVERY_REQUIRED&size=100`),
      api.get<PageBody<IngestionRequest>>(`${ingestionApi.requests(ws)}?uploadState=RECOVERY_REQUIRED&size=100`),
      api.get<PageBody<MaintenanceTask>>(`${ingestionApi.tasks(ws)}?state=BLOCKED&size=100`),
    ])
      .then(([jobs, uploads, tasks]) => {
        setQueue({ jobs: jobs.items, uploads: uploads.items, tasks: tasks.items });
        setError(null);
      })
      .catch((failure: unknown) => {
        setError(failure);
      });
  }, [api, ws]);

  useEffect(load, [load]);
  useLiveEvents((event) => {
    if (event.workspaceId === ws && (event.type.startsWith('ingestion.') || event.type.startsWith('execution.'))) {
      load();
    }
  }, load);

  if (workspace.role !== 'ADMINISTRATOR') {
    return (
      <>
        <h1>{t('review.title', { workspace: workspace.name })}</h1>
        <p>{t('review.adminsOnly')}</p>
      </>
    );
  }

  const run = async (action: Action) => {
    setBusy(true);
    setActionError(null);
    try {
      if (action.kind === 'job') {
        const job = await api.post<Job>(`${ingestionApi.job(ws, action.job.jobId)}/review`, { action: action.action });
        toast.show(action.action === 'RETRY' ? t('job.retried', { state: t(`jobState.${job.state}`) }) : t('job.closed'));
      } else if (action.kind === 'upload') {
        await api.post<IngestionRequest>(`${ingestionApi.request(ws, action.request.requestId)}/review`, { action: 'DISCARD_UPLOAD' });
        toast.show(t('ingestion.discarded'));
      } else {
        const task = await api.post<MaintenanceTask>(`${ingestionApi.task(ws, action.task.taskId)}/review`, { action: action.action });
        toast.show(action.action === 'RETRY' ? t('review.taskRetried', { state: t(`taskState.${task.state}`) }) : t('review.taskClosed'));
      }
    } catch (failure) {
      setActionError(messageFor(failure));
    } finally {
      setBusy(false);
      setPending(null);
      load();
    }
  };

  const confirm = pending === null ? null : describe(pending);
  return (
    <>
      <h1>{t('review.title', { workspace: workspace.name })}</h1>
      <p>{t('review.intro')}</p>
      {actionError !== null && <p role="alert" className="do-error">{actionError}</p>}
      {error !== null && <ErrorMessage error={error} />}
      {queue === null && error === null && <Skeleton />}
      {queue !== null && (
        <>
          <section aria-labelledby="review-jobs">
            <h2 id="review-jobs">{t('review.jobs')}</h2>
            <DataTable
              caption={t('review.jobs')}
              rows={queue.jobs}
              rowKey={(job) => job.jobId}
              empty={<EmptyState title={t('review.noJobs')} />}
              columns={[
                {
                  key: 'subject',
                  header: t('review.subject'),
                  render: (job) => job.kind === 'INGESTION'
                    ? <Link href={ingestionPaths.request(ws, job.subjectId)}>{t(`jobKind.${job.kind}`)}</Link>
                    : t(`jobKind.${job.kind}`),
                },
                { key: 'reason', header: t('review.reason'), render: (job) => <code>{job.failureCode ?? '-'}</code> },
                { key: 'updated', header: t('ingestion.updated'), render: (job) => formatDate(job.updatedAt) },
                {
                  key: 'actions',
                  header: t('review.actions'),
                  render: (job) => (
                    <div className="do-actions">
                      <Button onClick={() => { setPending({ kind: 'job', job, action: 'RETRY' }); }}>{t('job.retry')}</Button>
                      <Button variant="danger" onClick={() => { setPending({ kind: 'job', job, action: 'CLOSE' }); }}>{t('job.close')}</Button>
                    </div>
                  ),
                },
              ]}
            />
          </section>
          <section aria-labelledby="review-uploads">
            <h2 id="review-uploads">{t('review.uploads')}</h2>
            <DataTable
              caption={t('review.uploads')}
              rows={queue.uploads}
              rowKey={(request) => request.requestId}
              empty={<EmptyState title={t('review.noUploads')} />}
              columns={[
                {
                  key: 'file',
                  header: t('ingestion.file'),
                  render: (request) => (
                    <Link href={ingestionPaths.request(ws, request.requestId)}>{request.originalFilename ?? t('ingestion.noFile')}</Link>
                  ),
                },
                { key: 'updated', header: t('ingestion.updated'), render: (request) => formatDate(request.updatedAt) },
                {
                  key: 'actions',
                  header: t('review.actions'),
                  render: (request) => (
                    <Button variant="danger" onClick={() => { setPending({ kind: 'upload', request }); }}>{t('ingestion.discard')}</Button>
                  ),
                },
              ]}
            />
          </section>
          <section aria-labelledby="review-tasks">
            <h2 id="review-tasks">{t('review.tasks')}</h2>
            <DataTable
              caption={t('review.tasks')}
              rows={queue.tasks}
              rowKey={(task) => task.taskId}
              empty={<EmptyState title={t('review.noTasks')} />}
              columns={[
                { key: 'kind', header: t('review.kind'), render: (task) => t(`taskType.${task.type}`) },
                { key: 'reason', header: t('review.reason'), render: (task) => <code>{task.lastError ?? '-'}</code> },
                { key: 'due', header: t('review.due'), render: (task) => formatDate(task.dueAt) },
                {
                  key: 'actions',
                  header: t('review.actions'),
                  render: (task) => (
                    <div className="do-actions">
                      <Button onClick={() => { setPending({ kind: 'task', task, action: 'RETRY' }); }}>{t('review.retryTask')}</Button>
                      <Button variant="danger" onClick={() => { setPending({ kind: 'task', task, action: 'CLOSE' }); }}>{t('review.closeTask')}</Button>
                    </div>
                  ),
                },
              ]}
            />
          </section>
        </>
      )}
      <ConfirmDialog
        open={confirm !== null}
        danger={confirm?.danger ?? false}
        busy={busy}
        title={confirm?.title ?? ''}
        message={confirm?.message ?? ''}
        confirmLabel={confirm?.title ?? ''}
        onCancel={() => { setPending(null); }}
        onConfirm={() => { if (pending !== null) { void run(pending); } }}
      />
    </>
  );
}

function describe(action: Action): { title: string; message: string; danger: boolean } {
  if (action.kind === 'upload') {
    return {
      title: t('ingestion.discard'),
      message: t('ingestion.discardConfirm', { file: action.request.originalFilename ?? t('ingestion.noFile') }),
      danger: true,
    };
  }
  if (action.kind === 'job') {
    return action.action === 'RETRY'
      ? { title: t('job.retry'), message: t('job.retryConfirm'), danger: false }
      : { title: t('job.close'), message: t('job.closeConfirm'), danger: true };
  }
  return action.action === 'RETRY'
    ? { title: t('review.retryTask'), message: t('review.retryTaskConfirm'), danger: false }
    : { title: t('review.closeTask'), message: t('review.closeTaskConfirm'), danger: true };
}
