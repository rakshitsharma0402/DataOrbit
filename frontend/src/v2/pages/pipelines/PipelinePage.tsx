import { useCallback, useEffect, useState } from 'react';

import { messageFor } from '../../api/errors.ts';
import type {
  ListBody, PageBody, Pipeline, PipelineRun, PipelineSchedule, PipelineVersion, Workspace,
} from '../../api/types.ts';
import { Button } from '../../components/Button.tsx';
import { ConfirmDialog, Dialog } from '../../components/Dialog.tsx';
import { DataTable } from '../../components/DataTable.tsx';
import { EmptyState, ErrorMessage, Skeleton, StatusBadge } from '../../components/feedback.tsx';
import { SelectField, TextAreaField } from '../../components/fields.tsx';
import { Link } from '../../components/Link.tsx';
import { Tabs } from '../../components/Tabs.tsx';
import { useToast } from '../../components/toast.ts';
import { t } from '../../i18n/messages.ts';
import { useLiveEvents } from '../../live/context.ts';
import { navigate } from '../../router.ts';
import { useSession } from '../../session/context.ts';
import { formatDate } from '../catalog/catalogFormat.ts';
import { jobTone } from '../ingestion/ingestionFormat.ts';
import { DefinitionEditor, DefinitionErrors } from './DefinitionEditor.tsx';
import { PipelineGraph } from './PipelineGraph.tsx';
import { parametersText, pipelineApi, pipelinePaths, scheduleText } from './pipelineFormat.ts';

const RUN_PAGE_SIZE = 20;

/**
 * One pipeline (specification 09, Pipelines): the definition of a version with its validation
 * results and the read-only graph drawn from the stored definition, the versions, the schedules
 * and the runs. Editors publish versions, activate them and start runs.
 */
export function PipelinePage({ workspace, pipelineId }: { workspace: Workspace; pipelineId: string }) {
  const { api } = useSession();
  const toast = useToast();
  const canWrite = workspace.role !== 'VIEWER';
  const workspaceId = workspace.workspaceId;
  const [pipeline, setPipeline] = useState<Pipeline | null>(null);
  const [versions, setVersions] = useState<PipelineVersion[]>([]);
  const [schedules, setSchedules] = useState<PipelineSchedule[]>([]);
  const [runs, setRuns] = useState<PageBody<PipelineRun> | null>(null);
  const [runPage, setRunPage] = useState(0);
  const [shown, setShown] = useState<number | null>(null);
  const [editing, setEditing] = useState(false);
  const [activating, setActivating] = useState<number | null>(null);
  const [running, setRunning] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [actionError, setActionError] = useState<string | null>(null);

  const load = useCallback(() => {
    Promise.all([
      api.get<Pipeline>(pipelineApi.pipeline(workspaceId, pipelineId)),
      api.get<PageBody<PipelineVersion>>(`${pipelineApi.versions(workspaceId, pipelineId)}?size=100`),
      api.get<ListBody<PipelineSchedule>>(pipelineApi.schedules(workspaceId, pipelineId)),
      api.get<PageBody<PipelineRun>>(`${pipelineApi.runs(workspaceId, pipelineId)}?page=${String(runPage)}&size=${String(RUN_PAGE_SIZE)}`),
    ])
      .then(([body, versionList, scheduleList, runList]) => {
        setPipeline(body);
        setVersions([...versionList.items].sort((a, b) => b.versionNumber - a.versionNumber));
        setSchedules(scheduleList.items);
        setRuns(runList);
        setError(null);
      })
      .catch((failure: unknown) => {
        setError(failure);
      });
  }, [api, workspaceId, pipelineId, runPage]);

  useEffect(load, [load]);
  useLiveEvents((event) => {
    if (event.workspaceId === workspaceId
      && (event.type.startsWith('pipelines.') || event.type.startsWith('execution.job.'))) {
      load();
    }
  }, load);

  if (error !== null) {
    return (
      <>
        <ErrorMessage error={error} />
        <Link href={pipelinePaths.list(workspaceId)}>{t('pipeline.backToList')}</Link>
      </>
    );
  }
  if (pipeline === null || runs === null) {
    return <Skeleton />;
  }

  const shownNumber = shown ?? pipeline.activeVersionNumber ?? pipeline.latestVersionNumber;
  const version = versions.find((v) => v.versionNumber === shownNumber) ?? versions[0] ?? null;

  const activate = async (number: number) => {
    setBusy(true);
    setActionError(null);
    try {
      await api.post<PipelineVersion>(`${pipelineApi.version(workspaceId, pipelineId, number)}/activate`);
      toast.show(t('pipeline.activated', { number }));
      setShown(number);
      load();
    } catch (failure) {
      setActionError(messageFor(failure));
    } finally {
      setBusy(false);
      setActivating(null);
    }
  };

  const definitionTab = (
    <>
      {versions.length > 1 && (
        <SelectField
          label={t('pipeline.showVersion')}
          value={String(version?.versionNumber ?? '')}
          options={versions.map((v) => ({
            value: String(v.versionNumber),
            label: v.active ? t('pipeline.versionActive', { number: v.versionNumber }) : t('pipeline.versionNumber', { number: v.versionNumber }),
          }))}
          onChange={(event) => { setShown(Number(event.target.value)); }}
        />
      )}
      {version === null ? <p>{t('pipeline.noVersions')}</p> : (
        <>
          <p>
            <StatusBadge tone={version.validationState === 'VALID' ? 'success' : 'danger'}
              label={t(`validation.${version.validationState}`)} />{' '}
            {version.active && <StatusBadge tone="info" label={t('pipeline.active')} />}
          </p>
          {version.validationErrors.length > 0 && (
            <section aria-labelledby="version-errors">
              <h2 id="version-errors">{t('definition.errors')}</h2>
              <DefinitionErrors errors={version.validationErrors} />
            </section>
          )}
          <section aria-labelledby="version-graph">
            <h2 id="version-graph">{t('graph.heading')}</h2>
            {version.graph === null ? <p>{t('graph.none')}</p> : <PipelineGraph graph={version.graph} />}
          </section>
          <section aria-labelledby="version-source">
            <h2 id="version-source">{t('pipeline.source', { format: version.sourceFormat })}</h2>
            <pre className="do-code" tabIndex={0} aria-labelledby="version-source"><code>{version.source}</code></pre>
            <p className="do-field__hint">{t('pipeline.sha256')} <code className="do-hash">{version.sha256}</code></p>
          </section>
        </>
      )}
      {canWrite && !editing && (
        <div className="do-actions">
          <Button onClick={() => { setEditing(true); }}>{t('pipeline.publishNew')}</Button>
        </div>
      )}
      {canWrite && editing && (
        <section aria-labelledby="publish-version">
          <h2 id="publish-version">{t('pipeline.publishNew')}</h2>
          <DefinitionEditor
            workspaceId={workspaceId}
            initialFormat={version?.sourceFormat ?? 'YAML'}
            initialText={version?.source ?? ''}
            saveLabel={t('pipeline.publish')}
            onSave={async (format, definition, draft) => {
              const created = await api.post<PipelineVersion>(pipelineApi.versions(workspaceId, pipelineId), { format, definition, draft });
              toast.show(t('pipeline.published', { number: created.versionNumber }));
              setEditing(false);
              setShown(created.versionNumber);
              load();
              return created;
            }}
          />
          <Button variant="ghost" onClick={() => { setEditing(false); }}>{t('pipeline.cancelEdit')}</Button>
        </section>
      )}
    </>
  );

  const versionsTab = (
    <DataTable
      caption={t('pipeline.versions')}
      rows={versions}
      rowKey={(v) => v.versionId}
      empty={<EmptyState title={t('pipeline.noVersions')} />}
      columns={[
        { key: 'number', header: t('pipeline.version'), render: (v) => t('pipeline.versionNumber', { number: v.versionNumber }) },
        {
          key: 'state',
          header: t('pipeline.validation'),
          render: (v) => (
            <>
              <StatusBadge tone={v.validationState === 'VALID' ? 'success' : 'danger'} label={t(`validation.${v.validationState}`)} />
              {v.active && <> <StatusBadge tone="info" label={t('pipeline.active')} /></>}
            </>
          ),
        },
        { key: 'format', header: t('definition.format'), render: (v) => v.sourceFormat },
        { key: 'created', header: t('pipeline.createdAt'), render: (v) => formatDate(v.createdAt) },
        {
          key: 'actions',
          header: t('pipeline.actions'),
          render: (v) => (
            <>
              <Button variant="ghost" onClick={() => { setShown(v.versionNumber); }}
                aria-label={t('pipeline.showVersionNumber', { number: v.versionNumber })}>{t('pipeline.show')}</Button>
              {canWrite && !v.active && v.validationState === 'VALID' && (
                <Button disabled={busy} onClick={() => { setActivating(v.versionNumber); }}
                  aria-label={t('pipeline.activateNumber', { number: v.versionNumber })}>{t('pipeline.activate')}</Button>
              )}
            </>
          ),
        },
      ]}
    />
  );

  const schedulesTab = (
    <DataTable
      caption={t('pipeline.schedulesCaption')}
      rows={schedules}
      rowKey={(s) => s.scheduleId}
      empty={<EmptyState title={t('pipeline.noSchedule')}>{t('pipeline.noScheduleHint')}</EmptyState>}
      columns={[
        { key: 'when', header: t('schedule.when'), render: (s) => scheduleText(s) },
        { key: 'state', header: t('schedule.state'), render: (s) => t(`scheduleState.${s.state}`) },
        { key: 'parameters', header: t('run.parameters'), render: (s) => parametersText(s.parameters) },
        {
          key: 'last',
          header: t('schedule.last'),
          render: (s) => {
            if (s.lastFiredAt === null) {
              return t('schedule.neverFired');
            }
            if (s.lastOutcome === 'STARTED' && s.lastRunId !== null) {
              return <Link href={pipelinePaths.run(workspaceId, pipelineId, s.lastRunId)}>{t('schedule.started', { at: formatDate(s.lastFiredAt) })}</Link>;
            }
            return t('schedule.notStarted', { at: formatDate(s.lastFiredAt), code: s.lastFailureCode ?? '' });
          },
        },
      ]}
    />
  );

  const runsTab = (
    <DataTable
      caption={t('pipeline.runs')}
      rows={runs.items}
      rowKey={(run) => run.runId}
      empty={<EmptyState title={t('pipeline.noRuns')} />}
      page={{ number: runs.page.number, totalPages: runs.page.totalPages }}
      onPage={setRunPage}
      columns={[
        {
          key: 'created',
          header: t('run.started'),
          render: (run) => <Link href={pipelinePaths.run(workspaceId, pipelineId, run.runId)}>{formatDate(run.createdAt)}</Link>,
        },
        { key: 'state', header: t('run.state'), render: (run) => <StatusBadge tone={jobTone(run.state)} label={t(`jobState.${run.state}`)} /> },
        { key: 'version', header: t('pipeline.version'), render: (run) => t('pipeline.versionNumber', { number: run.versionNumber }) },
        { key: 'trigger', header: t('run.trigger'), render: (run) => t(`trigger.${run.trigger}`) },
        { key: 'finished', header: t('run.finished'), render: (run) => (run.finishedAt === null ? t('run.notFinished') : formatDate(run.finishedAt)) },
      ]}
    />
  );

  return (
    <>
      <p>
        <Link href={pipelinePaths.list(workspaceId)}>{t('pipeline.backToList')}</Link>
      </p>
      <h1>{pipeline.name}</h1>
      {pipeline.description !== null && pipeline.description !== '' && <p>{pipeline.description}</p>}
      <p>
        {pipeline.activeVersionNumber === null
          ? <StatusBadge tone="warning" label={t('pipeline.onlyDrafts')} />
          : <StatusBadge tone="info" label={t('pipeline.versionActive', { number: pipeline.activeVersionNumber })} />}
      </p>
      {actionError !== null && <p role="alert" className="do-error">{actionError}</p>}
      {canWrite && pipeline.activeVersionNumber !== null && (
        <div className="do-actions">
          <Button variant="primary" onClick={() => { setRunning(true); }}>{t('run.start')}</Button>
        </div>
      )}
      <Tabs
        label={t('pipeline.sections')}
        tabs={[
          { id: 'definition', label: t('pipeline.definition'), content: definitionTab },
          { id: 'versions', label: t('pipeline.versions'), content: versionsTab },
          { id: 'schedules', label: t('pipeline.schedulesCaption'), content: schedulesTab },
          { id: 'runs', label: t('pipeline.runs'), content: runsTab },
        ]}
      />
      <ConfirmDialog
        open={activating !== null}
        danger={false}
        busy={busy}
        title={t('pipeline.activate')}
        message={t('pipeline.activateConfirm', { number: activating ?? 0, name: pipeline.name })}
        confirmLabel={t('pipeline.activate')}
        onCancel={() => { setActivating(null); }}
        onConfirm={() => { if (activating !== null) { void activate(activating); } }}
      />
      {running && (
        <StartRunDialog
          workspaceId={workspaceId}
          pipeline={pipeline}
          versions={versions.filter((v) => v.validationState === 'VALID')}
          onClose={() => { setRunning(false); }}
        />
      )}
    </>
  );
}

/** Starts a run of a valid version with parameter values given as one JSON object. */
function StartRunDialog({ workspaceId, pipeline, versions, onClose }: {
  workspaceId: string;
  pipeline: Pipeline;
  versions: PipelineVersion[];
  onClose: () => void;
}) {
  const { api } = useSession();
  const [versionNumber, setVersionNumber] = useState(String(pipeline.activeVersionNumber ?? ''));
  const [parameters, setParameters] = useState('{}');
  const [fieldError, setFieldError] = useState<string | null>(null);
  const [failure, setFailure] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const start = async () => {
    let values: unknown;
    try {
      values = JSON.parse(parameters === '' ? '{}' : parameters);
    } catch {
      values = null;
    }
    if (values === null || typeof values !== 'object' || Array.isArray(values)) {
      setFieldError(t('run.parametersInvalid'));
      return;
    }
    setFieldError(null);
    setFailure(null);
    setBusy(true);
    try {
      const run = await api.post<PipelineRun>(pipelineApi.runs(workspaceId, pipeline.pipelineId),
        { versionNumber: Number(versionNumber), parameters: values });
      navigate(pipelinePaths.run(workspaceId, pipeline.pipelineId, run.runId));
    } catch (error) {
      setFailure(messageFor(error));
      setBusy(false);
    }
  };

  return (
    <Dialog
      open
      title={t('run.start')}
      onClose={onClose}
      footer={(
        <>
          <Button onClick={onClose}>{t('common.cancel')}</Button>
          <Button variant="primary" disabled={busy} onClick={() => void start()}>{t('run.startConfirm')}</Button>
        </>
      )}
    >
      <SelectField
        label={t('pipeline.version')}
        value={versionNumber}
        options={versions.map((v) => ({
          value: String(v.versionNumber),
          label: v.active ? t('pipeline.versionActive', { number: v.versionNumber }) : t('pipeline.versionNumber', { number: v.versionNumber }),
        }))}
        onChange={(event) => { setVersionNumber(event.target.value); }}
      />
      <TextAreaField
        label={t('run.parameters')}
        hint={t('run.parametersHint')}
        rows={5}
        value={parameters}
        error={fieldError}
        onChange={(event) => { setParameters(event.target.value); }}
      />
      {failure !== null && <p role="alert" className="do-error">{failure}</p>}
    </Dialog>
  );
}
