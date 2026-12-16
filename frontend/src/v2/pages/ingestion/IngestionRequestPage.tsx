import { useCallback, useEffect, useState } from 'react';

import { messageFor } from '../../api/errors.ts';
import type { AssetVersion, IngestionRequest, Job, JobProgress, PageBody, Workspace } from '../../api/types.ts';
import { Button } from '../../components/Button.tsx';
import { ConfirmDialog } from '../../components/Dialog.tsx';
import { ErrorMessage, Skeleton, StatusBadge } from '../../components/feedback.tsx';
import { TextField } from '../../components/fields.tsx';
import { Link } from '../../components/Link.tsx';
import { useToast } from '../../components/toast.ts';
import { t } from '../../i18n/messages.ts';
import { useJobProgress, useLiveEvents } from '../../live/context.ts';
import { useSession } from '../../session/context.ts';
import { catalogApi, catalogPaths, formatBytes, formatDate, formatLabel } from '../catalog/catalogFormat.ts';
import { dispositionTone, ingestionApi, ingestionPaths, jobTone, stepLabel, uploadTone } from './ingestionFormat.ts';
import { sendAndSubmit, submit } from './sendContent.ts';

type Pending = 'discard' | 'retry' | 'close' | 'cancel' | null;
const ACTIVE = new Set(['QUEUED', 'RUNNING', 'RETRY_PENDING']);

/**
 * One ingestion request (specification 09, Ingestion): upload state, job state and result side by
 * side, the job's current step with measured progress only, content problems, the quarantine end,
 * a link to the registered version and its quality report, and the actions the role allows.
 */
export function IngestionRequestPage({ workspace, requestId }: { workspace: Workspace; requestId: string }) {
  const { api } = useSession();
  const toast = useToast();
  const canCreate = workspace.role !== 'VIEWER';
  const canReview = workspace.role === 'ADMINISTRATOR';
  const [request, setRequest] = useState<IngestionRequest | null>(null);
  const [job, setJob] = useState<Job | null>(null);
  const [resultNumber, setResultNumber] = useState<number | null>(null);
  const [progress, setProgress] = useState<JobProgress | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [pending, setPending] = useState<Pending>(null);
  const [busy, setBusy] = useState(false);
  const [file, setFile] = useState<File | null>(null);
  const [sending, setSending] = useState<number | null>(null);
  const path = ingestionApi.request(workspace.workspaceId, requestId);

  const load = useCallback(() => {
    api
      .get<IngestionRequest>(path)
      .then((body) => {
        setRequest(body);
        setError(null);
        if (body.jobId !== null) {
          api.get<Job>(ingestionApi.job(workspace.workspaceId, body.jobId)).then(setJob).catch(() => undefined);
        }
        if (body.resultVersionId !== null) {
          api
            .get<PageBody<AssetVersion>>(`${catalogApi.versions(workspace.workspaceId, body.assetId)}?size=100&state=AVAILABLE,DELETED,PURGED`)
            .then((versions) => {
              setResultNumber(versions.items.find((v) => v.versionId === body.resultVersionId)?.versionNumber ?? null);
            })
            .catch(() => undefined);
        }
      })
      .catch((failure: unknown) => {
        setError(failure);
      });
  }, [api, path, workspace.workspaceId]);

  useEffect(load, [load]);
  useLiveEvents((event) => {
    if (event.workspaceId === workspace.workspaceId
      && (event.type.startsWith('ingestion.') || event.type.startsWith('execution.job.'))) {
      load();
    }
  }, load);
  useJobProgress((update) => {
    if (request !== null && update.jobId === request.jobId) {
      setProgress(update);
    }
  });

  if (error !== null) {
    return (
      <>
        <ErrorMessage error={error} />
        <Link href={ingestionPaths.list(workspace.workspaceId)}>{t('ingestion.backToList')}</Link>
      </>
    );
  }
  if (request === null) {
    return <Skeleton />;
  }

  const fileName = request.originalFilename ?? t('ingestion.noFile');
  const jobState = job?.state ?? request.jobState;
  const running = jobState !== null && ACTIVE.has(jobState);
  const liveStep = running ? (progress?.step ?? job?.step ?? null) : null;
  const percent = running && progress !== null && progress.step === liveStep ? progress.percent : undefined;

  const act = async (action: Exclude<Pending, null>) => {
    setBusy(true);
    setActionError(null);
    try {
      if (action === 'discard') {
        setRequest(await api.post<IngestionRequest>(`${path}/review`, { action: 'DISCARD_UPLOAD' }));
        toast.show(t('ingestion.discarded'));
      } else if (job !== null) {
        const jobPath = ingestionApi.job(workspace.workspaceId, job.jobId);
        const changed = action === 'cancel'
          ? await api.post<Job>(`${jobPath}/cancel`)
          : await api.post<Job>(`${jobPath}/review`, { action: action === 'retry' ? 'RETRY' : 'CLOSE' });
        setJob(changed);
        toast.show(action === 'cancel' ? t('ingestion.cancelled')
          : action === 'retry' ? t('job.retried', { state: t(`jobState.${changed.state}`) }) : t('job.closed'));
      }
      load();
    } catch (failure) {
      setActionError(messageFor(failure));
    } finally {
      setBusy(false);
      setPending(null);
    }
  };

  const resubmit = async () => {
    setBusy(true);
    setActionError(null);
    const result = await submit(api, workspace.workspaceId, request);
    setBusy(false);
    if (result.kind === 'failed') {
      setActionError(messageFor(result.error));
    } else {
      toast.show(result.kind === 'submitted' ? t('ingestion.submitted') : t('ingestion.lost'),
        result.kind === 'submitted' ? 'success' : 'warning');
    }
    load();
  };

  const send = async () => {
    if (file === null) {
      setActionError(t('upload.chooseFile'));
      return;
    }
    setActionError(null);
    setSending(0);
    const result = await sendAndSubmit(api, workspace.workspaceId, requestId, file,
      (sent) => { setSending(sent); }, () => { setSending(100); });
    setSending(null);
    if (result.kind === 'failed') {
      setActionError(messageFor(result.error));
    } else if (result.kind === 'checked' && result.lost) {
      toast.show(t('ingestion.lost'), 'warning');
    } else if (result.kind === 'submitted') {
      toast.show(t('ingestion.submitted'));
    }
    load();
  };

  const options = Object.entries(request.formatOptions);
  const needsReview = request.uploadState === 'RECOVERY_REQUIRED' || jobState === 'RECOVERY_REQUIRED';
  const canResubmit = canCreate && request.uploadState === 'STAGED' && request.disposition === 'NONE'
    && (jobState === null || jobState === 'FAILED' || jobState === 'CANCELLED');
  const confirm = pending === null ? null : {
    discard: { title: t('ingestion.discard'), message: t('ingestion.discardConfirm', { file: fileName }), danger: true },
    retry: { title: t('job.retry'), message: t('job.retryConfirm'), danger: false },
    close: { title: t('job.close'), message: t('job.closeConfirm'), danger: true },
    cancel: { title: t('ingestion.cancel'), message: t('ingestion.cancelConfirm'), danger: true },
  }[pending];

  return (
    <>
      <p>
        <Link href={ingestionPaths.list(workspace.workspaceId)}>{t('ingestion.backToList')}</Link>
      </p>
      <h1>{t('ingestion.requestTitle', { file: fileName })}</h1>
      <p>
        <StatusBadge tone={uploadTone(request.uploadState)} label={`${t('ingestion.uploadState')}: ${t(`uploadState.${request.uploadState}`)}`} />{' '}
        <StatusBadge tone={jobTone(jobState)}
          label={`${t('ingestion.jobState')}: ${jobState === null ? t('jobState.none') : t(`jobState.${jobState}`)}`} />{' '}
        <StatusBadge tone={dispositionTone(request.disposition)}
          label={`${t('ingestion.disposition')}: ${t(`disposition.${request.disposition}`)}`} />
      </p>
      {needsReview && <p className="do-notice">{t('ingestion.reviewNeeded')}</p>}
      {request.disposition === 'QUARANTINED' && request.quarantineExpiresAt !== null && (
        <p className="do-notice">{t('ingestion.quarantined', { date: formatDate(request.quarantineExpiresAt) })}</p>
      )}
      {request.disposition === 'REGISTERED' && (
        <p>
          {t('ingestion.registered')}{' '}
          {resultNumber === null
            ? <Link href={catalogPaths.asset(workspace.workspaceId, request.assetId)}>{t('ingestion.openAsset')}</Link>
            : (
              <Link href={catalogPaths.version(workspace.workspaceId, request.assetId, resultNumber)}>
                {t('ingestion.openVersion', { number: resultNumber })}
              </Link>
            )}
        </p>
      )}
      {actionError !== null && <p role="alert" className="do-error">{actionError}</p>}
      <div className="do-actions">
        {canResubmit && <Button variant="primary" disabled={busy} onClick={() => void resubmit()}>{t('ingestion.submit')}</Button>}
        {canCreate && running && job !== null && !job.cancelRequested && (
          <Button disabled={busy} onClick={() => { setPending('cancel'); }}>{t('ingestion.cancel')}</Button>
        )}
        {canReview && request.uploadState === 'RECOVERY_REQUIRED' && (
          <Button variant="danger" disabled={busy} onClick={() => { setPending('discard'); }}>{t('ingestion.discard')}</Button>
        )}
        {canReview && jobState === 'RECOVERY_REQUIRED' && job !== null && (
          <>
            <Button variant="primary" disabled={busy} onClick={() => { setPending('retry'); }}>{t('job.retry')}</Button>
            <Button variant="danger" disabled={busy} onClick={() => { setPending('close'); }}>{t('job.close')}</Button>
          </>
        )}
      </div>
      {canCreate && request.uploadState === 'INITIALIZED' && (
        <section aria-labelledby="ingestion-send" className="do-inline-form">
          <h2 id="ingestion-send">{t('ingestion.sendFile')}</h2>
          <TextField label={t('upload.file')} type="file" disabled={sending !== null}
            onChange={(event) => { setFile(event.target.files?.[0] ?? null); }} />
          <Button variant="primary" disabled={sending !== null} onClick={() => void send()}>{t('ingestion.start')}</Button>
          <div role="status" aria-live="polite">
            {sending !== null && <p>{t('ingestion.sending', { percent: sending })}</p>}
          </div>
        </section>
      )}
      <section aria-labelledby="ingestion-job">
        <h2 id="ingestion-job">{t('ingestion.job')}</h2>
        {job === null ? <p>{t('ingestion.noJob')}</p> : (
          <>
            <dl className="do-details">
              <dt>{t(running ? 'ingestion.step' : 'ingestion.lastStep')}</dt>
              <dd>{stepLabel(running ? liveStep : job.step)}</dd>
              <dt>{t('ingestion.attempts')}</dt>
              <dd>{t('ingestion.attemptsValue', { count: job.attemptCount, max: job.maxAttempts })}</dd>
              {job.failureCode !== null && (
                <>
                  <dt>{t('ingestion.failure')}</dt>
                  <dd><code>{job.failureCode}</code>{job.safeDiagnostic === null ? '' : ` ${job.safeDiagnostic}`}</dd>
                </>
              )}
              {job.nextAttemptAt !== null && (
                <>
                  <dt>{t('ingestion.nextAttempt')}</dt>
                  <dd>{formatDate(job.nextAttemptAt)}</dd>
                </>
              )}
            </dl>
            {running && liveStep !== null && (
              <div role="status" aria-live="polite">
                {percent === undefined ? <p>{t('ingestion.progressNone')}</p> : (
                  <>
                    <p>{t('ingestion.progress', { step: stepLabel(liveStep) })}: {percent}%</p>
                    <progress className="do-progress" max={100} value={percent}
                      aria-label={t('ingestion.progress', { step: stepLabel(liveStep) })} />
                  </>
                )}
              </div>
            )}
          </>
        )}
      </section>
      {request.issues.length > 0 && (
        <section aria-labelledby="ingestion-issues">
          <h2 id="ingestion-issues">{t('ingestion.issues')}</h2>
          <ul>
            {request.issues.map((issue, index) => (
              <li key={`${issue.code}-${String(index)}`}>
                {issue.lineNumber === null
                  ? t('upload.issueNoLine', { message: issue.message })
                  : t('upload.issue', { line: issue.lineNumber, message: issue.message })}
              </li>
            ))}
          </ul>
          {request.issuesTruncated && <p>{t('ingestion.issuesTruncated')}</p>}
        </section>
      )}
      <section aria-labelledby="ingestion-details">
        <h2 id="ingestion-details">{t('ingestion.details')}</h2>
        <dl className="do-details">
          <dt>{t('ingestion.target')}</dt>
          <dd>
            <Link href={catalogPaths.asset(workspace.workspaceId, request.assetId)}>
              {request.targetAssetName ?? t('ingestion.openAsset')}
            </Link>
          </dd>
          <dt>{t('ingestion.format')}</dt>
          <dd>{formatLabel(request.formatId)}</dd>
          <dt>{t('ingestion.options')}</dt>
          <dd>{options.length === 0 ? t('asset.none') : options.map(([key, value]) => `${key}: ${value}`).join(', ')}</dd>
          {request.declaredSizeBytes !== null && (
            <>
              <dt>{t('ingestion.declaredSize')}</dt>
              <dd>{formatBytes(request.declaredSizeBytes)}</dd>
            </>
          )}
          {request.sizeBytes !== null && (
            <>
              <dt>{t('ingestion.size')}</dt>
              <dd>{`${formatBytes(request.sizeBytes)} (${request.sizeBytes.toLocaleString()} B)`}</dd>
            </>
          )}
          {request.sha256 !== null && (
            <>
              <dt>{t('ingestion.sha256')}</dt>
              <dd><code className="do-hash">{request.sha256}</code></dd>
            </>
          )}
          <dt>{t('ingestion.created')}</dt>
          <dd>{formatDate(request.createdAt)}</dd>
          <dt>{t('ingestion.updated')}</dt>
          <dd>{formatDate(request.updatedAt)}</dd>
        </dl>
      </section>
      <ConfirmDialog
        open={confirm !== null}
        danger={confirm?.danger ?? false}
        busy={busy}
        title={confirm?.title ?? ''}
        message={confirm?.message ?? ''}
        confirmLabel={confirm?.title ?? ''}
        onCancel={() => { setPending(null); }}
        onConfirm={() => { if (pending !== null) { void act(pending); } }}
      />
    </>
  );
}
