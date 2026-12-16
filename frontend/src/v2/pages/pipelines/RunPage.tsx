import { useCallback, useEffect, useState } from 'react';

import { messageFor } from '../../api/errors.ts';
import type { Job, JobLineageBody, JobProgress, LineageNode, PipelineRun, RunStep, Workspace } from '../../api/types.ts';
import { Button } from '../../components/Button.tsx';
import { ConfirmDialog } from '../../components/Dialog.tsx';
import { DataTable } from '../../components/DataTable.tsx';
import { EmptyState, ErrorMessage, Skeleton, StatusBadge } from '../../components/feedback.tsx';
import { Link } from '../../components/Link.tsx';
import { useToast } from '../../components/toast.ts';
import { t } from '../../i18n/messages.ts';
import { useJobProgress, useLiveEvents } from '../../live/context.ts';
import { useSession } from '../../session/context.ts';
import { catalogPaths, formatDate } from '../catalog/catalogFormat.ts';
import { ingestionApi, jobTone } from '../ingestion/ingestionFormat.ts';
import { lineageApi } from '../lineage/lineageFormat.ts';
import { formatDuration, parametersText, pipelineApi, pipelinePaths, stepTone } from './pipelineFormat.ts';

const ACTIVE = new Set(['QUEUED', 'RUNNING', 'RETRY_PENDING']);

/**
 * One pipeline run (specification 09, Run detail): the job's state and current node, which update
 * live, and each step with its state, attempts, timings, rows, outputs, quality results and safe
 * diagnostics. A run's ID is its job's ID.
 */
export function RunPage({ workspace, pipelineId, runId }: { workspace: Workspace; pipelineId: string; runId: string }) {
  const { api } = useSession();
  const toast = useToast();
  const canWrite = workspace.role !== 'VIEWER';
  const workspaceId = workspace.workspaceId;
  const [run, setRun] = useState<PipelineRun | null>(null);
  const [pipelineName, setPipelineName] = useState<string | null>(null);
  const [progress, setProgress] = useState<JobProgress | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [cancelling, setCancelling] = useState(false);
  const [busy, setBusy] = useState(false);
  const [versions, setVersions] = useState<ReadonlyMap<string, LineageNode>>(new Map());

  const load = useCallback(() => {
    api
      .get<PipelineRun>(pipelineApi.run(workspaceId, pipelineId, runId))
      .then((body) => {
        setRun(body);
        setError(null);
      })
      .catch((failure: unknown) => {
        setError(failure);
      });
  }, [api, workspaceId, pipelineId, runId]);

  useEffect(load, [load]);
  useEffect(() => {
    api.get<{ name: string }>(pipelineApi.pipeline(workspaceId, pipelineId))
      .then((body) => { setPipelineName(body.name); })
      .catch(() => undefined);
  }, [api, workspaceId, pipelineId]);
  // The run's lineage names its input versions (asset and version number); it is recorded when the
  // run finishes, so until then an input shows its version ID.
  const runState = run?.state ?? null;
  useEffect(() => {
    if (runState === null) {
      return;
    }
    api.get<JobLineageBody>(lineageApi.job(workspaceId, runId))
      .then((body) => { setVersions(new Map(body.nodes.map((node) => [node.versionId, node]))); })
      .catch(() => undefined);
  }, [api, workspaceId, runId, runState]);
  useLiveEvents((event) => {
    if (event.workspaceId === workspaceId
      && (event.type.startsWith('pipelines.') || event.type.startsWith('execution.job.'))) {
      load();
    }
  }, load);
  useJobProgress((update) => {
    if (update.jobId === runId) {
      setProgress(update);
    }
  });

  if (error !== null) {
    return (
      <>
        <ErrorMessage error={error} />
        <Link href={pipelinePaths.pipeline(workspaceId, pipelineId)}>{t('run.backToPipeline')}</Link>
      </>
    );
  }
  if (run === null) {
    return <Skeleton />;
  }

  const active = ACTIVE.has(run.state);
  const currentNode = active ? (progress?.step ?? run.step) : null;

  const cancel = async () => {
    setBusy(true);
    setActionError(null);
    try {
      await api.post<Job>(`${ingestionApi.job(workspaceId, runId)}/cancel`);
      toast.show(t('run.cancelRequested'));
      load();
    } catch (failure) {
      setActionError(messageFor(failure));
    } finally {
      setBusy(false);
      setCancelling(false);
    }
  };

  const inputs = Object.entries(run.inputVersions);

  return (
    <>
      <p>
        <Link href={pipelinePaths.pipeline(workspaceId, pipelineId)}>{t('run.backToPipeline')}</Link>
      </p>
      <h1>{t('run.title', { pipeline: pipelineName ?? t('run.pipeline'), at: formatDate(run.createdAt) })}</h1>
      <div role="status" aria-live="polite" className="do-run-status">
        <p>
          <StatusBadge tone={jobTone(run.state)} label={`${t('run.state')}: ${t(`jobState.${run.state}`)}`} />
          {currentNode !== null && <> {t('run.currentNode', { node: currentNode })}</>}
        </p>
      </div>
      {run.state === 'RECOVERY_REQUIRED' && <p className="do-notice">{t('run.reviewNeeded')}</p>}
      {run.failureCode !== null && (
        <p className="do-notice">
          <code>{run.failureCode}</code>{run.safeDiagnostic === null ? '' : ` ${run.safeDiagnostic}`}
        </p>
      )}
      {actionError !== null && <p role="alert" className="do-error">{actionError}</p>}
      {canWrite && active && (
        <div className="do-actions">
          <Button disabled={busy} onClick={() => { setCancelling(true); }}>{t('run.cancel')}</Button>
        </div>
      )}
      <section aria-labelledby="run-steps">
        <h2 id="run-steps">{t('run.steps')}</h2>
        <DataTable
          caption={t('run.steps')}
          rows={[...run.steps].sort((a, b) => a.position - b.position)}
          rowKey={(step) => step.nodeId}
          empty={<EmptyState title={t('run.noSteps')} />}
          columns={[
            { key: 'node', header: t('run.node'), render: (step) => <><strong>{step.nodeId}</strong> <span className="do-field__hint">{step.type}</span></> },
            { key: 'state', header: t('run.state'), render: (step) => <StatusBadge tone={stepTone(step.state)} label={t(`stepState.${step.state}`)} /> },
            { key: 'attempts', header: t('run.attempts'), render: (step) => String(step.attempts) },
            { key: 'time', header: t('run.time'), render: (step) => formatDuration(step.startedAt, step.finishedAt) },
            { key: 'rows', header: t('run.rows'), render: (step) => (step.rowCount === null ? t('run.noRows') : step.rowCount.toLocaleString()) },
            { key: 'result', header: t('run.result'), render: (step) => <StepResult workspaceId={workspaceId} step={step} succeeded={run.state === 'SUCCEEDED'} /> },
          ]}
        />
      </section>
      <section aria-labelledby="run-details">
        <h2 id="run-details">{t('run.details')}</h2>
        <dl className="do-details">
          <dt>{t('pipeline.version')}</dt>
          <dd>{t('pipeline.versionNumber', { number: run.versionNumber })}</dd>
          <dt>{t('run.trigger')}</dt>
          <dd>{t(`trigger.${run.trigger}`)}</dd>
          <dt>{t('run.parameters')}</dt>
          <dd>{parametersText(run.parameters)}</dd>
          <dt>{t('run.inputs')}</dt>
          <dd>
            {inputs.length === 0 ? t('run.noInputs') : (
              <ul className="do-plain-list">
                {inputs.map(([alias, versionId]) => {
                  const node = versions.get(versionId);
                  return (
                    <li key={alias}>
                      {alias}:{' '}
                      {node === undefined ? <code>{versionId}</code> : (
                        <Link href={catalogPaths.version(workspaceId, node.assetId, node.versionNumber)}>
                          {t('run.inputVersion', { asset: node.assetName, number: node.versionNumber })}
                        </Link>
                      )}
                    </li>
                  );
                })}
              </ul>
            )}
          </dd>
          <dt>{t('run.started')}</dt>
          <dd>{formatDate(run.createdAt)}</dd>
          <dt>{t('run.finished')}</dt>
          <dd>{run.finishedAt === null ? t('run.notFinished') : formatDate(run.finishedAt)}</dd>
          <dt>{t('run.duration')}</dt>
          <dd>{formatDuration(run.createdAt, run.finishedAt)}</dd>
        </dl>
      </section>
      <ConfirmDialog
        open={cancelling}
        danger
        busy={busy}
        title={t('run.cancel')}
        message={t('run.cancelConfirm')}
        confirmLabel={t('run.cancel')}
        onCancel={() => { setCancelling(false); }}
        onConfirm={() => void cancel()}
      />
    </>
  );
}

/** What a step produced: its output (registered only when the run succeeds), quality results, or why it failed. */
function StepResult({ workspaceId, step, succeeded }: { workspaceId: string; step: RunStep; succeeded: boolean }) {
  return (
    <>
      {step.outputAlias !== null && (
        <p>
          {step.outputAssetId !== null && succeeded
            ? <Link href={catalogPaths.asset(workspaceId, step.outputAssetId)}>{t('run.output', { alias: step.outputAlias })}</Link>
            : t(succeeded ? 'run.output' : 'run.outputPending', { alias: step.outputAlias })}
        </p>
      )}
      {step.qualityOutcome !== null && (
        <>
          <p>{t('run.quality', { outcome: step.qualityOutcome })}</p>
          <ul>
            {step.qualityRules.map((rule, index) => (
              <li key={`${rule.rule}-${rule.column ?? ''}-${String(index)}`}>
                {t('run.qualityRule', {
                  rule: rule.column === null ? rule.rule : `${rule.rule} (${rule.column})`,
                  status: rule.status,
                  count: rule.failingCount,
                })}
                {rule.failingLines.length > 0 && ` ${t('run.failingLines', { lines: rule.failingLines.join(', ') })}`}
              </li>
            ))}
          </ul>
        </>
      )}
      {step.failureCode !== null && (
        <p><code>{step.failureCode}</code>{step.safeDiagnostic === null ? '' : ` ${step.safeDiagnostic}`}</p>
      )}
    </>
  );
}
