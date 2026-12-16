import { useCallback, useEffect, useState } from 'react';

import { ApiError } from '../../api/client.ts';
import type { Asset, AssetVersion, Deletion, SchemaChangeBody, VersionSchema, Workspace } from '../../api/types.ts';
import { Button } from '../../components/Button.tsx';
import { DataTable } from '../../components/DataTable.tsx';
import { ConfirmDialog } from '../../components/Dialog.tsx';
import { EmptyState, ErrorMessage, Skeleton, StatusBadge } from '../../components/feedback.tsx';
import { Link } from '../../components/Link.tsx';
import { useToast } from '../../components/toast.ts';
import { t } from '../../i18n/messages.ts';
import { useLiveEvents } from '../../live/context.ts';
import { useSession } from '../../session/context.ts';
import { VersionExportsSection } from '../delivery/VersionExportsSection.tsx';
import { VersionLineageSection } from '../lineage/VersionLineageSection.tsx';
import { VersionQualitySection } from '../quality/VersionQualitySection.tsx';
import { catalogApi, catalogPaths, formatBytes, formatDate, formatLabel, formatOptionText, tierLabel, versionTone } from './catalogFormat.ts';

/**
 * The version page (specification 09, Catalog): schema and schema changes, format and dialect,
 * size, SHA-256, tier and policy revision, download, and deletion with the purge date.
 */
export function VersionPage({ workspace, assetId, versionNumber }: { workspace: Workspace; assetId: string; versionNumber: number }) {
  const { api } = useSession();
  const toast = useToast();
  const canWrite = workspace.role !== 'VIEWER';
  const [asset, setAsset] = useState<Asset | null>(null);
  const [version, setVersion] = useState<AssetVersion | null>(null);
  const [schema, setSchema] = useState<VersionSchema | null | 'none'>(null);
  const [error, setError] = useState<unknown>(null);
  const [actionError, setActionError] = useState<unknown>(null);
  const [deleting, setDeleting] = useState(false);
  const [busy, setBusy] = useState(false);
  const path = catalogApi.version(workspace.workspaceId, assetId, versionNumber);

  const load = useCallback(() => {
    Promise.all([api.get<Asset>(catalogApi.asset(workspace.workspaceId, assetId)), api.get<AssetVersion>(path)])
      .then(([assetBody, versionBody]) => {
        setAsset(assetBody);
        setVersion(versionBody);
        setError(null);
      })
      .catch((failure: unknown) => {
        setError(failure);
      });
    api
      .get<VersionSchema>(`${path}/schema`)
      .then(setSchema)
      .catch((failure: unknown) => {
        if (failure instanceof ApiError && failure.status === 404) {
          setSchema('none');
        }
      });
  }, [api, workspace.workspaceId, assetId, path]);

  useEffect(load, [load]);
  useLiveEvents((event) => {
    if (event.workspaceId === workspace.workspaceId && event.type.startsWith('catalog.')) {
      load();
    }
  }, load);

  if (error !== null) {
    return (
      <>
        <ErrorMessage error={error} />
        <Link href={catalogPaths.asset(workspace.workspaceId, assetId)}>{t('asset.backToCatalog')}</Link>
      </>
    );
  }
  if (asset === null || version === null) {
    return <Skeleton />;
  }

  const remove = async () => {
    setBusy(true);
    setActionError(null);
    try {
      const deletion = await api.delete<Deletion>(path);
      toast.show(t('version.deleted', { number: versionNumber, date: formatDate(deletion.purgeAfter) }));
      load();
    } catch (failure) {
      setActionError(failure);
    } finally {
      setBusy(false);
      setDeleting(false);
    }
  };

  const options = Object.entries(version.formatOptions);
  return (
    <>
      <p>
        <Link href={catalogPaths.asset(workspace.workspaceId, assetId)}>{t('version.backToAsset', { name: asset.name })}</Link>
      </p>
      <h1>{t('version.title', { name: asset.name, number: versionNumber })}</h1>
      <div className="do-actions">
        {version.state === 'AVAILABLE' && (
          <a className="do-button do-button--primary" href={`${path}/content`} download>
            {t('version.download')}
          </a>
        )}
        {canWrite && version.state === 'AVAILABLE' && (
          <Button variant="danger" onClick={() => { setDeleting(true); }}>
            {t('version.delete', { number: versionNumber })}
          </Button>
        )}
      </div>
      {actionError !== null && <ErrorMessage error={actionError} />}
      <section aria-labelledby="version-details">
        <h2 id="version-details">{t('asset.details')}</h2>
        <dl className="do-details">
          <dt>{t('version.state')}</dt>
          <dd>
            <StatusBadge tone={versionTone(version.state)} label={t(`versionState.${version.state}`)} />
          </dd>
          <dt>{t('version.format')}</dt>
          <dd>{formatLabel(version.formatId)}</dd>
          <dt>{t('version.dialect')}</dt>
          <dd>{options.length === 0 ? t('asset.none') : options.map(([key, value]) => formatOptionText(key, value)).join('; ')}</dd>
          <dt>{t('version.size')}</dt>
          <dd>{version.sizeBytes < 1000 ? formatBytes(version.sizeBytes) : `${formatBytes(version.sizeBytes)} (${version.sizeBytes.toLocaleString()} B)`}</dd>
          <dt>{t('version.sha256')}</dt>
          <dd><code className="do-hash">{version.sha256}</code></dd>
          <dt>{t('version.tier')}</dt>
          <dd>{tierLabel(version.tier)}</dd>
          <dt>{t('version.policy')}</dt>
          <dd>{version.policyRevision}</dd>
          <dt>{t('version.created')}</dt>
          <dd>{formatDate(version.createdAt)}</dd>
          {version.purgeAfter !== null && (
            <>
              <dt>{t('version.purgeAfter')}</dt>
              <dd>{formatDate(version.purgeAfter)}</dd>
            </>
          )}
          {version.purgedAt !== null && (
            <>
              <dt>{t('version.purgedAt')}</dt>
              <dd>{formatDate(version.purgedAt)}</dd>
            </>
          )}
        </dl>
      </section>
      <section aria-labelledby="version-schema">
        <h2 id="version-schema">{t('version.schema')}</h2>
        {schema === null && <Skeleton />}
        {schema === 'none' && <EmptyState title={t('version.noSchema')} />}
        {schema !== null && schema !== 'none' && (
          <>
            <p>
              {t('version.fingerprint')}: <code className="do-hash">{schema.fingerprint}</code>
            </p>
            <DataTable
              caption={t('version.schema')}
              rows={schema.fields}
              rowKey={(field) => field.name}
              empty={<EmptyState title={t('version.noSchema')} />}
              columns={[
                { key: 'name', header: t('version.field'), render: (field) => field.name },
                { key: 'type', header: t('version.fieldType'), render: (field) => field.type },
                {
                  key: 'nullable',
                  header: t('version.nullable'),
                  render: (field) => t(field.nullable ? 'version.nullableYes' : 'version.nullableNo'),
                },
              ]}
            />
            <h3>{t('version.changes')}</h3>
            <SchemaChanges change={schema.change} versionNumber={versionNumber} />
          </>
        )}
      </section>
      {version.state !== 'PURGED' && (
        <VersionQualitySection workspaceId={workspace.workspaceId} assetId={assetId} versionNumber={versionNumber} />
      )}
      <VersionLineageSection workspaceId={workspace.workspaceId} assetId={assetId} versionNumber={versionNumber} />
      <VersionExportsSection workspaceId={workspace.workspaceId} assetId={assetId} versionNumber={versionNumber}
        versionId={version.versionId} label={t('version.title', { name: asset.name, number: versionNumber })}
        canExport={canWrite && version.state === 'AVAILABLE'} />
      <ConfirmDialog
        open={deleting}
        danger
        busy={busy}
        title={t('version.delete', { number: versionNumber })}
        message={t('version.deleteConfirm', { number: versionNumber, name: asset.name })}
        confirmLabel={t('version.delete', { number: versionNumber })}
        onCancel={() => { setDeleting(false); }}
        onConfirm={() => void remove()}
      />
    </>
  );
}

function SchemaChanges({ change, versionNumber }: { change: SchemaChangeBody | null; versionNumber: number }) {
  if (change === null) {
    return <p>{t(versionNumber === 1 ? 'version.firstSchema' : 'version.sameSchema')}</p>;
  }
  const lines = [
    ...change.added.map((field) => t('version.added', { field: field.name, type: field.type })),
    ...change.removed.map((field) => t('version.removed', { field: field.name, type: field.type })),
    ...change.retyped.map((field) => t('version.retyped', { field: field.name, from: field.from, to: field.to })),
    ...change.nullability.map((field) =>
      t(field.to ? 'version.nullabilityAllowed' : 'version.nullabilityGone', { field: field.name })),
  ];
  return (
    <>
      <p>{t('version.changedFrom', { number: change.fromVersionNumber })}</p>
      <ul>
        {lines.map((line) => (
          <li key={line}>{line}</li>
        ))}
      </ul>
    </>
  );
}
