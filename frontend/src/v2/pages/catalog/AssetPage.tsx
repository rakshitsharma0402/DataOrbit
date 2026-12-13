import { type SyntheticEvent, useCallback, useEffect, useState } from 'react';

import { ApiError } from '../../api/client.ts';
import { messageFor } from '../../api/errors.ts';
import type { Asset, AssetVersion, Deletion, PageBody, Workspace } from '../../api/types.ts';
import { Button } from '../../components/Button.tsx';
import { DataTable } from '../../components/DataTable.tsx';
import { ConfirmDialog, Dialog } from '../../components/Dialog.tsx';
import { EmptyState, ErrorMessage, Skeleton, StatusBadge } from '../../components/feedback.tsx';
import { TextField } from '../../components/fields.tsx';
import { Link } from '../../components/Link.tsx';
import { useToast } from '../../components/toast.ts';
import { t } from '../../i18n/messages.ts';
import { useLiveEvents } from '../../live/context.ts';
import { useSession } from '../../session/context.ts';
import { catalogApi, catalogPaths, formatBytes, formatDate, formatLabel, parseTags, tierLabel, versionTone } from './catalogFormat.ts';
import { QualityRulesSection } from '../quality/QualityRulesSection.tsx';
import { UploadVersionDialog } from './UploadVersionDialog.tsx';
import { useMemberNames } from './useMemberNames.ts';

const PAGE_SIZE = 25;
const ALL_STATES = 'AVAILABLE,DELETED,PURGED';

/**
 * The asset page (specification 09, Catalog): metadata, tags and owner, the versions table, upload
 * of a new version, editing with the asset's ETag, and deletion with the purge date.
 */
export function AssetPage({ workspace, assetId }: { workspace: Workspace; assetId: string }) {
  const { api } = useSession();
  const toast = useToast();
  const canWrite = workspace.role !== 'VIEWER';
  const names = useMemberNames(workspace.workspaceId);
  const [asset, setAsset] = useState<Asset | null>(null);
  const [versions, setVersions] = useState<PageBody<AssetVersion> | null>(null);
  const [page, setPage] = useState(0);
  const [error, setError] = useState<unknown>(null);
  const [actionError, setActionError] = useState<unknown>(null);
  const [editing, setEditing] = useState(false);
  const [uploading, setUploading] = useState(false);
  const [deleting, setDeleting] = useState(false);
  const [busy, setBusy] = useState(false);

  const load = useCallback(() => {
    api
      .get<Asset>(catalogApi.asset(workspace.workspaceId, assetId))
      .then((body) => {
        setAsset(body);
        setError(null);
      })
      .catch((failure: unknown) => {
        setError(failure);
      });
    api
      .get<PageBody<AssetVersion>>(
        `${catalogApi.versions(workspace.workspaceId, assetId)}?state=${ALL_STATES}&page=${String(page)}&size=${String(PAGE_SIZE)}`,
      )
      .then(setVersions)
      .catch(() => undefined);
  }, [api, workspace.workspaceId, assetId, page]);

  useEffect(load, [load]);
  useLiveEvents((event) => {
    if (event.workspaceId === workspace.workspaceId && (event.type.startsWith('catalog.') || event.type.startsWith('formats.'))) {
      load();
    }
  }, load);

  if (error !== null) {
    return (
      <>
        <ErrorMessage error={error} />
        <Link href={catalogPaths.list(workspace.workspaceId)}>{t('asset.backToCatalog')}</Link>
      </>
    );
  }
  if (asset === null) {
    return <Skeleton />;
  }
  const active = asset.state === 'ACTIVE';

  const remove = async () => {
    setBusy(true);
    setActionError(null);
    try {
      const deletion = await api.delete<Deletion>(catalogApi.asset(workspace.workspaceId, assetId));
      toast.show(t('asset.deleted', { name: asset.name, date: formatDate(deletion.purgeAfter) }));
      load();
    } catch (failure) {
      setActionError(failure);
    } finally {
      setBusy(false);
      setDeleting(false);
    }
  };

  return (
    <>
      <p>
        <Link href={catalogPaths.list(workspace.workspaceId)}>{t('asset.backToCatalog')}</Link>
      </p>
      <h1>{asset.name}</h1>
      {!active && asset.deletedAt !== null && (
        <p className="do-notice" role="status">{t('asset.deletedNotice', { date: formatDate(asset.deletedAt) })}</p>
      )}
      {canWrite && active && (
        <div className="do-actions">
          <Button variant="primary" onClick={() => { setUploading(true); }}>{t('asset.upload')}</Button>
          <Button onClick={() => { setEditing(true); }}>{t('asset.edit')}</Button>
          <Button variant="danger" onClick={() => { setDeleting(true); }}>{t('asset.delete')}</Button>
        </div>
      )}
      {actionError !== null && <ErrorMessage error={actionError} />}
      <section aria-labelledby="asset-details">
        <h2 id="asset-details">{t('asset.details')}</h2>
        <dl className="do-details">
          <dt>{t('asset.description')}</dt>
          <dd>{asset.description ?? t('asset.none')}</dd>
          <dt>{t('asset.type')}</dt>
          <dd>{t(`type.${asset.type}`)}</dd>
          <dt>{t('asset.owner')}</dt>
          <dd>{asset.ownerAccountId === null ? t('asset.none') : names(asset.ownerAccountId)}</dd>
          <dt>{t('asset.tags')}</dt>
          <dd>{asset.tags.length === 0 ? t('asset.none') : asset.tags.join(', ')}</dd>
          <dt>{t('asset.state')}</dt>
          <dd>
            <StatusBadge tone={active ? 'success' : 'neutral'} label={t(`assetState.${asset.state}`)} />
          </dd>
          <dt>{t('asset.created')}</dt>
          <dd>{formatDate(asset.createdAt)}</dd>
          <dt>{t('asset.updated')}</dt>
          <dd>{formatDate(asset.updatedAt)}</dd>
        </dl>
      </section>
      <section aria-labelledby="asset-versions">
        <h2 id="asset-versions">{t('asset.versions')}</h2>
        {versions === null ? (
          <Skeleton />
        ) : (
          <DataTable
            caption={t('asset.versionsTitle', { name: asset.name })}
            rows={versions.items}
            rowKey={(version) => version.versionId}
            empty={<EmptyState title={t('asset.noVersions')} />}
            page={versions.page}
            onPage={setPage}
            columns={[
              {
                key: 'number',
                header: t('version.number'),
                numeric: true,
                render: (version) => (
                  <Link href={catalogPaths.version(workspace.workspaceId, assetId, version.versionNumber)}>
                    {version.versionNumber}
                  </Link>
                ),
              },
              { key: 'format', header: t('version.format'), render: (version) => formatLabel(version.formatId) },
              { key: 'size', header: t('version.size'), numeric: true, render: (version) => formatBytes(version.sizeBytes) },
              { key: 'tier', header: t('version.tier'), render: (version) => tierLabel(version.tier) },
              {
                key: 'state',
                header: t('version.state'),
                render: (version) => (
                  <StatusBadge tone={versionTone(version.state)} label={t(`versionState.${version.state}`)} />
                ),
              },
              { key: 'created', header: t('version.created'), render: (version) => formatDate(version.createdAt) },
              {
                key: 'purgeAfter',
                header: t('version.purgeAfter'),
                render: (version) => (version.purgeAfter === null ? '' : formatDate(version.purgeAfter)),
              },
            ]}
          />
        )}
      </section>
      {active && <QualityRulesSection workspaceId={workspace.workspaceId} assetId={assetId} canWrite={canWrite} />}
      {/* Mounted only while open, so each opening starts from the asset as it is now. */}
      {editing && <EditAssetDialog
        asset={asset}
        onClose={() => { setEditing(false); }}
        onSave={async (change) => {
          try {
            const saved = await api.patch<Asset>(catalogApi.asset(workspace.workspaceId, assetId), change, asset.etag);
            setAsset(saved);
            toast.show(t('asset.saved', { name: saved.name }));
            setEditing(false);
          } catch (failure) {
            if (failure instanceof ApiError && failure.code === 'STALE_RESOURCE') {
              load();
              throw new StaleError();
            }
            throw failure;
          }
        }}
      />}
      {uploading && <UploadVersionDialog
        workspaceId={workspace.workspaceId}
        asset={asset}
        onClose={() => { setUploading(false); }}
        onUploaded={(version) => {
          toast.show(t('asset.uploaded', { number: version.versionNumber, name: asset.name }));
          setUploading(false);
          setPage(0);
          load();
        }}
        onLost={() => {
          toast.show(t('upload.lost'), 'warning');
          setUploading(false);
          load();
        }}
      />}
      <ConfirmDialog
        open={deleting}
        danger
        busy={busy}
        title={t('asset.delete')}
        message={t('asset.deleteConfirm', { name: asset.name, count: asset.availableVersions })}
        confirmLabel={t('asset.delete')}
        onCancel={() => { setDeleting(false); }}
        onConfirm={() => void remove()}
      />
    </>
  );
}

/** The asset changed since the page read it; the dialog says so and keeps the user's input. */
class StaleError extends Error {}

function EditAssetDialog({
  asset,
  onClose,
  onSave,
}: {
  asset: Asset;
  onClose: () => void;
  onSave: (change: { name: string; description: string | null; tags: string[] }) => Promise<void>;
}) {
  const [name, setName] = useState(asset.name);
  const [description, setDescription] = useState(asset.description ?? '');
  const [tags, setTags] = useState(asset.tags.join(', '));
  const [errors, setErrors] = useState<{ name?: string; tags?: string; form?: string }>({});

  const submit = async (event: SyntheticEvent) => {
    event.preventDefault();
    if (name.trim() === '') {
      setErrors({ name: t('field.required') });
      return;
    }
    try {
      await onSave({ name: name.trim(), description: description.trim() === '' ? null : description.trim(), tags: parseTags(tags) });
    } catch (failure) {
      if (failure instanceof StaleError) {
        setErrors({ form: t('asset.stale') });
      } else if (failure instanceof ApiError && failure.code === 'ASSET_NAME_TAKEN') {
        setErrors({ name: messageFor(failure) });
      } else if (failure instanceof ApiError && failure.problem?.fieldErrors?.[0]?.field.startsWith('tags') === true) {
        setErrors({ tags: t('asset.tagsHint') });
      } else {
        setErrors({ form: messageFor(failure) });
      }
    }
  };

  return (
    <Dialog
      open
      title={t('asset.edit')}
      onClose={onClose}
      footer={
        <>
          <Button onClick={onClose}>{t('common.cancel')}</Button>
          <Button variant="primary" type="submit" form="edit-asset-form">
            {t('common.save')}
          </Button>
        </>
      }
    >
      <form id="edit-asset-form" noValidate onSubmit={(event) => void submit(event)}>
        {errors.form !== undefined && (
          <p role="alert" className="do-error">{errors.form}</p>
        )}
        <TextField label={t('asset.name')} value={name} error={errors.name ?? null}
          onChange={(event) => { setName(event.target.value); }} />
        <TextField label={t('asset.description')} value={description}
          onChange={(event) => { setDescription(event.target.value); }} />
        <TextField label={t('asset.tags')} hint={t('asset.tagsHint')} value={tags} error={errors.tags ?? null}
          onChange={(event) => { setTags(event.target.value); }} />
      </form>
    </Dialog>
  );
}
