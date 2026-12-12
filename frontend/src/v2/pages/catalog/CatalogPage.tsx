import { type SyntheticEvent, useCallback, useEffect, useState } from 'react';

import { ApiError } from '../../api/client.ts';
import { messageFor } from '../../api/errors.ts';
import type { Asset, AssetState, ListBody, PageBody, Workspace } from '../../api/types.ts';
import { Button } from '../../components/Button.tsx';
import { DataTable, type Sort } from '../../components/DataTable.tsx';
import { Dialog } from '../../components/Dialog.tsx';
import { EmptyState, ErrorMessage, Skeleton, StatusBadge } from '../../components/feedback.tsx';
import { SelectField, TextField } from '../../components/fields.tsx';
import { Link } from '../../components/Link.tsx';
import { useToast } from '../../components/toast.ts';
import { t } from '../../i18n/messages.ts';
import { useLiveEvents } from '../../live/context.ts';
import { navigate } from '../../router.ts';
import { useSession, useSignedIn } from '../../session/context.ts';
import { catalogApi, catalogPaths, formatDate, parseTags } from './catalogFormat.ts';
import { useMemberNames } from './useMemberNames.ts';

const PAGE_SIZE = 25;
const SORT_KEYS: Readonly<Record<string, string>> = { name: 'name', createdAt: 'createdAt', updatedAt: 'updatedAt' };

interface Filters {
  q: string;
  tag: string;
  type: string;
  owner: string;
  state: AssetState;
}

const NO_FILTERS: Filters = { q: '', tag: '', type: '', owner: '', state: 'ACTIVE' };

/**
 * The asset list (specification 09, Catalog): metadata search with tag, type, owner and state
 * filters, sorting and paging. It reloads when a catalog event of the workspace arrives.
 */
export function CatalogPage({ workspace }: { workspace: Workspace }) {
  const { api } = useSession();
  const session = useSignedIn();
  const toast = useToast();
  const canWrite = workspace.role !== 'VIEWER';
  const [query, setQuery] = useState('');
  const [filters, setFilters] = useState<Filters>(NO_FILTERS);
  const [sort, setSort] = useState<Sort>({ key: 'updatedAt', direction: 'descending' });
  const [page, setPage] = useState(0);
  const [assets, setAssets] = useState<PageBody<Asset> | null>(null);
  const [tags, setTags] = useState<string[]>([]);
  const [error, setError] = useState<unknown>(null);
  const [creating, setCreating] = useState(false);
  const names = useMemberNames(workspace.workspaceId);

  const load = useCallback(() => {
    const params = new URLSearchParams({
      sort: `${SORT_KEYS[sort.key] ?? 'updatedAt'},${sort.direction === 'ascending' ? 'asc' : 'desc'}`,
      page: String(page),
      size: String(PAGE_SIZE),
      state: filters.state,
    });
    if (filters.q !== '') {
      params.set('q', filters.q);
    }
    if (filters.tag !== '') {
      params.set('tag', filters.tag);
    }
    if (filters.type !== '') {
      params.set('type', filters.type);
    }
    if (filters.owner !== '') {
      params.set('owner', filters.owner);
    }
    api
      .get<PageBody<Asset>>(`${catalogApi.assets(workspace.workspaceId)}?${params.toString()}`)
      .then((body) => {
        setAssets(body);
        setError(null);
      })
      .catch((failure: unknown) => {
        setError(failure);
      });
    api
      .get<ListBody<string>>(catalogApi.tags(workspace.workspaceId))
      .then((body) => {
        setTags(body.items);
      })
      .catch(() => undefined);
  }, [api, workspace.workspaceId, filters, sort, page]);

  useEffect(load, [load]);
  useLiveEvents((event) => {
    if (event.workspaceId === workspace.workspaceId && event.type.startsWith('catalog.')) {
      load();
    }
  }, load);

  const change = (next: Partial<Filters>) => {
    setFilters((current) => ({ ...current, ...next }));
    setPage(0);
  };

  const filtered = filters.q !== '' || filters.tag !== '' || filters.type !== '' || filters.owner !== '' || filters.state !== 'ACTIVE';

  return (
    <>
      <h1>{t('catalog.title', { workspace: workspace.name })}</h1>
      {canWrite && (
        <Button variant="primary" onClick={() => { setCreating(true); }}>
          {t('catalog.newAsset')}
        </Button>
      )}
      <form
        role="search"
        className="do-filters"
        onSubmit={(event) => {
          event.preventDefault();
          change({ q: query.trim() });
        }}
      >
        <TextField label={t('catalog.search')} hint={t('catalog.searchHint')} type="search" value={query}
          onChange={(event) => { setQuery(event.target.value); }} />
        <Button type="submit">{t('catalog.searchSubmit')}</Button>
        <fieldset className="do-filters__group">
          <legend>{t('catalog.filters')}</legend>
          <SelectField label={t('catalog.tag')} value={filters.tag}
            options={[{ value: '', label: t('catalog.any') }, ...tags.map((tag) => ({ value: tag, label: tag }))]}
            onChange={(event) => { change({ tag: event.target.value }); }} />
          <SelectField label={t('catalog.type')} value={filters.type}
            options={[{ value: '', label: t('catalog.any') }, { value: 'DATASET', label: t('type.DATASET') }]}
            onChange={(event) => { change({ type: event.target.value }); }} />
          <SelectField label={t('catalog.owner')} value={filters.owner}
            options={[{ value: '', label: t('catalog.any') }, { value: session.account.accountId, label: t('catalog.ownedByMe') }]}
            onChange={(event) => { change({ owner: event.target.value }); }} />
          <SelectField label={t('catalog.state')} value={filters.state}
            options={[{ value: 'ACTIVE', label: t('assetState.ACTIVE') }, { value: 'DELETED', label: t('assetState.DELETED') }]}
            onChange={(event) => { change({ state: event.target.value as AssetState }); }} />
        </fieldset>
        {filtered && (
          <Button onClick={() => { setQuery(''); change(NO_FILTERS); }}>{t('catalog.clearFilters')}</Button>
        )}
      </form>
      {error !== null && <ErrorMessage error={error} />}
      {assets === null && error === null && <Skeleton />}
      {assets !== null && (
        <>
          <p role="status">{t('catalog.results', { count: assets.page.totalItems })}</p>
          <DataTable
            caption={t('catalog.title', { workspace: workspace.name })}
            rows={assets.items}
            rowKey={(asset) => asset.assetId}
            empty={<EmptyState title={t(filtered ? 'catalog.empty' : 'catalog.emptyAll')} />}
            sort={sort}
            onSort={(next) => { setSort(next); setPage(0); }}
            page={assets.page}
            onPage={setPage}
            columns={[
              {
                key: 'name',
                header: t('asset.name'),
                sortable: true,
                render: (asset) => (
                  <Link href={catalogPaths.asset(workspace.workspaceId, asset.assetId)}>{asset.name}</Link>
                ),
              },
              { key: 'tags', header: t('asset.tags'), render: (asset) => asset.tags.join(', ') },
              { key: 'type', header: t('asset.type'), render: (asset) => t(`type.${asset.type}`) },
              {
                key: 'owner',
                header: t('asset.owner'),
                render: (asset) => (asset.ownerAccountId === null ? t('asset.none') : names(asset.ownerAccountId)),
              },
              { key: 'versions', header: t('asset.versions'), numeric: true, render: (asset) => asset.availableVersions },
              {
                key: 'state',
                header: t('asset.state'),
                render: (asset) => (
                  <StatusBadge tone={asset.state === 'ACTIVE' ? 'success' : 'neutral'} label={t(`assetState.${asset.state}`)} />
                ),
              },
              { key: 'createdAt', header: t('asset.created'), sortable: true, render: (asset) => formatDate(asset.createdAt) },
              { key: 'updatedAt', header: t('asset.updated'), sortable: true, render: (asset) => formatDate(asset.updatedAt) },
            ]}
          />
        </>
      )}
      <NewAssetDialog
        open={creating}
        onClose={() => { setCreating(false); }}
        onCreate={async (name, description, tagList) => {
          const created = await api.post<Asset>(catalogApi.assets(workspace.workspaceId), {
            name,
            description: description === '' ? null : description,
            tags: tagList,
          });
          toast.show(t('catalog.created', { name: created.name }));
          setCreating(false);
          navigate(catalogPaths.asset(workspace.workspaceId, created.assetId));
        }}
      />
    </>
  );
}

function NewAssetDialog({
  open,
  onClose,
  onCreate,
}: {
  open: boolean;
  onClose: () => void;
  onCreate: (name: string, description: string, tags: string[]) => Promise<void>;
}) {
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [tags, setTags] = useState('');
  const [errors, setErrors] = useState<{ name?: string; tags?: string; form?: unknown }>({});

  const submit = async (event: SyntheticEvent) => {
    event.preventDefault();
    if (name.trim() === '') {
      setErrors({ name: t('field.required') });
      return;
    }
    try {
      await onCreate(name.trim(), description.trim(), parseTags(tags));
      setName('');
      setDescription('');
      setTags('');
      setErrors({});
    } catch (failure) {
      const field = failure instanceof ApiError ? failure.problem?.fieldErrors?.[0]?.field : undefined;
      if (failure instanceof ApiError && failure.code === 'ASSET_NAME_TAKEN') {
        setErrors({ name: messageFor(failure) });
      } else if (field?.startsWith('tags') === true) {
        setErrors({ tags: t('asset.tagsHint') });
      } else {
        setErrors({ form: failure });
      }
    }
  };

  return (
    <Dialog
      open={open}
      title={t('catalog.newAsset')}
      onClose={onClose}
      footer={
        <>
          <Button onClick={onClose}>{t('common.cancel')}</Button>
          <Button variant="primary" type="submit" form="new-asset-form">
            {t('catalog.newAsset')}
          </Button>
        </>
      }
    >
      <form id="new-asset-form" noValidate onSubmit={(event) => void submit(event)}>
        {errors.form !== undefined && <ErrorMessage error={errors.form} />}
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
