import { useCallback, useEffect, useState } from 'react';

import type { ListBody, PageBody, Pipeline, PipelineRun, PipelineSchedule, Workspace } from '../../api/types.ts';
import { Button } from '../../components/Button.tsx';
import { DataTable } from '../../components/DataTable.tsx';
import { EmptyState, ErrorMessage, Skeleton, StatusBadge } from '../../components/feedback.tsx';
import { Link } from '../../components/Link.tsx';
import { t } from '../../i18n/messages.ts';
import { useLiveEvents } from '../../live/context.ts';
import { navigate } from '../../router.ts';
import { useSession } from '../../session/context.ts';
import { formatDate } from '../catalog/catalogFormat.ts';
import { jobTone } from '../ingestion/ingestionFormat.ts';
import { pipelineApi, pipelinePaths, scheduleText } from './pipelineFormat.ts';

const PAGE_SIZE = 25;

interface Summary {
  schedules: PipelineSchedule[];
  lastRun: PipelineRun | null;
}

/**
 * The pipelines of a workspace (specification 09, Pipelines): name, active version, schedule and
 * the state of the last run. Reloads on pipeline and job events.
 */
export function PipelineListPage({ workspace }: { workspace: Workspace }) {
  const { api } = useSession();
  const canCreate = workspace.role !== 'VIEWER';
  const [page, setPage] = useState(0);
  const [pipelines, setPipelines] = useState<PageBody<Pipeline> | null>(null);
  const [summaries, setSummaries] = useState<ReadonlyMap<string, Summary>>(new Map());
  const [error, setError] = useState<unknown>(null);
  const workspaceId = workspace.workspaceId;

  const load = useCallback(() => {
    api
      .get<PageBody<Pipeline>>(`${pipelineApi.pipelines(workspaceId)}?page=${String(page)}&size=${String(PAGE_SIZE)}`)
      .then(async (body) => {
        setPipelines(body);
        setError(null);
        const entries = await Promise.all(body.items.map(async (pipeline): Promise<[string, Summary]> => {
          const [schedules, runs] = await Promise.all([
            api.get<ListBody<PipelineSchedule>>(pipelineApi.schedules(workspaceId, pipeline.pipelineId))
              .then((list) => list.items).catch(() => []),
            api.get<PageBody<PipelineRun>>(`${pipelineApi.runs(workspaceId, pipeline.pipelineId)}?size=1`)
              .then((list) => list.items[0] ?? null).catch(() => null),
          ]);
          return [pipeline.pipelineId, { schedules, lastRun: runs }];
        }));
        setSummaries(new Map(entries));
      })
      .catch((failure: unknown) => {
        setError(failure);
      });
  }, [api, workspaceId, page]);

  useEffect(load, [load]);
  useLiveEvents((event) => {
    if (event.workspaceId === workspaceId
      && (event.type.startsWith('pipelines.') || event.type.startsWith('execution.job.'))) {
      load();
    }
  }, load);

  return (
    <>
      <h1>{t('pipeline.title', { workspace: workspace.name })}</h1>
      {canCreate && (
        <div className="do-actions">
          <Button variant="primary" onClick={() => { navigate(pipelinePaths.create(workspaceId)); }}>{t('pipeline.new')}</Button>
        </div>
      )}
      {error !== null && <ErrorMessage error={error} />}
      {pipelines === null && error === null && <Skeleton />}
      {pipelines !== null && (
        <DataTable
          caption={t('pipeline.title', { workspace: workspace.name })}
          rows={pipelines.items}
          rowKey={(pipeline) => pipeline.pipelineId}
          empty={<EmptyState title={t('pipeline.empty')} />}
          page={{ number: pipelines.page.number, totalPages: pipelines.page.totalPages }}
          onPage={setPage}
          columns={[
            {
              key: 'name',
              header: t('pipeline.name'),
              render: (pipeline) => <Link href={pipelinePaths.pipeline(workspaceId, pipeline.pipelineId)}>{pipeline.name}</Link>,
            },
            {
              key: 'active',
              header: t('pipeline.activeVersion'),
              render: (pipeline) => pipeline.activeVersionNumber === null
                ? t('pipeline.onlyDrafts')
                : t('pipeline.versionNumber', { number: pipeline.activeVersionNumber }),
            },
            {
              key: 'schedule',
              header: t('pipeline.schedule'),
              render: (pipeline) => {
                const active = summaries.get(pipeline.pipelineId)?.schedules.filter((s) => s.state === 'ACTIVE') ?? [];
                const first = active[0];
                if (first === undefined) {
                  return t('pipeline.noSchedule');
                }
                return active.length === 1 ? scheduleText(first) : t('pipeline.schedules', { count: active.length });
              },
            },
            {
              key: 'lastRun',
              header: t('pipeline.lastRun'),
              render: (pipeline) => {
                const run = summaries.get(pipeline.pipelineId)?.lastRun ?? null;
                return run === null ? t('pipeline.noRuns') : (
                  <>
                    <StatusBadge tone={jobTone(run.state)} label={t(`jobState.${run.state}`)} />{' '}
                    <Link href={pipelinePaths.run(workspaceId, pipeline.pipelineId, run.runId)}>{formatDate(run.createdAt)}</Link>
                  </>
                );
              },
            },
          ]}
        />
      )}
    </>
  );
}
