import { useCallback, useEffect, useState } from 'react';

import type { IngestionRequest, PageBody, UploadState, Workspace } from '../../api/types.ts';
import { Button } from '../../components/Button.tsx';
import { DataTable } from '../../components/DataTable.tsx';
import { EmptyState, ErrorMessage, Skeleton, StatusBadge } from '../../components/feedback.tsx';
import { SelectField } from '../../components/fields.tsx';
import { Link } from '../../components/Link.tsx';
import { t } from '../../i18n/messages.ts';
import { useLiveEvents } from '../../live/context.ts';
import { navigate } from '../../router.ts';
import { useSession } from '../../session/context.ts';
import { catalogPaths, formatDate } from '../catalog/catalogFormat.ts';
import { dispositionTone, ingestionApi, ingestionPaths, jobTone, uploadTone } from './ingestionFormat.ts';

const PAGE_SIZE = 25;
const UPLOAD_STATES: readonly UploadState[] = ['INITIALIZED', 'UPLOADING', 'STAGED', 'RECOVERY_REQUIRED'];

/**
 * The ingestion requests of a workspace (specification 09, Ingestion): file, target asset, upload
 * state, job state and result as separate columns, newest first. Reloads on ingestion and job events.
 */
export function IngestionListPage({ workspace }: { workspace: Workspace }) {
  const { api } = useSession();
  const canCreate = workspace.role !== 'VIEWER';
  const [uploadState, setUploadState] = useState('');
  const [page, setPage] = useState(0);
  const [requests, setRequests] = useState<PageBody<IngestionRequest> | null>(null);
  const [error, setError] = useState<unknown>(null);

  const load = useCallback(() => {
    const params = new URLSearchParams({ page: String(page), size: String(PAGE_SIZE) });
    if (uploadState !== '') {
      params.set('uploadState', uploadState);
    }
    api
      .get<PageBody<IngestionRequest>>(`${ingestionApi.requests(workspace.workspaceId)}?${params.toString()}`)
      .then((body) => {
        setRequests(body);
        setError(null);
      })
      .catch((failure: unknown) => {
        setError(failure);
      });
  }, [api, workspace.workspaceId, uploadState, page]);

  useEffect(load, [load]);
  useLiveEvents((event) => {
    if (event.workspaceId === workspace.workspaceId
      && (event.type.startsWith('ingestion.') || event.type.startsWith('execution.job.'))) {
      load();
    }
  }, load);

  return (
    <>
      <h1>{t('ingestion.title', { workspace: workspace.name })}</h1>
      {canCreate && (
        <div className="do-actions">
          <Button variant="primary" onClick={() => { navigate(ingestionPaths.create(workspace.workspaceId)); }}>
            {t('ingestion.new')}
          </Button>
        </div>
      )}
      <div className="do-filters">
        <SelectField
          label={t('ingestion.uploadState')}
          value={uploadState}
          options={[
            { value: '', label: t('ingestion.anyState') },
            ...UPLOAD_STATES.map((state) => ({ value: state, label: t(`uploadState.${state}`) })),
          ]}
          onChange={(event) => {
            setUploadState(event.target.value);
            setPage(0);
          }}
        />
      </div>
      {error !== null && <ErrorMessage error={error} />}
      {requests === null && error === null && <Skeleton />}
      {requests !== null && (
        <DataTable
          caption={t('ingestion.title', { workspace: workspace.name })}
          rows={requests.items}
          rowKey={(request) => request.requestId}
          empty={<EmptyState title={t(uploadState === '' ? 'ingestion.emptyAll' : 'ingestion.empty')} />}
          page={{ number: requests.page.number, totalPages: requests.page.totalPages }}
          onPage={setPage}
          columns={[
            {
              key: 'file',
              header: t('ingestion.file'),
              render: (request) => (
                <Link href={ingestionPaths.request(workspace.workspaceId, request.requestId)}>
                  {request.originalFilename ?? t('ingestion.noFile')}
                </Link>
              ),
            },
            {
              key: 'target',
              header: t('ingestion.target'),
              render: (request) =>
                request.targetAssetName ?? (
                  <Link href={catalogPaths.asset(workspace.workspaceId, request.assetId)}>{t('ingestion.openAsset')}</Link>
                ),
            },
            {
              key: 'upload',
              header: t('ingestion.uploadState'),
              render: (request) => <StatusBadge tone={uploadTone(request.uploadState)} label={t(`uploadState.${request.uploadState}`)} />,
            },
            {
              key: 'job',
              header: t('ingestion.jobState'),
              render: (request) => (
                <StatusBadge tone={jobTone(request.jobState)}
                  label={request.jobState === null ? t('jobState.none') : t(`jobState.${request.jobState}`)} />
              ),
            },
            {
              key: 'disposition',
              header: t('ingestion.disposition'),
              render: (request) => (
                <StatusBadge tone={dispositionTone(request.disposition)} label={t(`disposition.${request.disposition}`)} />
              ),
            },
            { key: 'created', header: t('ingestion.created'), render: (request) => formatDate(request.createdAt) },
          ]}
        />
      )}
    </>
  );
}
