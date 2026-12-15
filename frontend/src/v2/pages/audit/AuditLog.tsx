import { useCallback, useEffect, useState } from 'react';

import type { AuditRecord, AuditRecordPage, ListBody } from '../../api/types.ts';
import { Button } from '../../components/Button.tsx';
import { DataTable } from '../../components/DataTable.tsx';
import { EmptyState, ErrorMessage, Skeleton } from '../../components/feedback.tsx';
import { SelectField, TextField } from '../../components/fields.tsx';
import { t } from '../../i18n/messages.ts';
import { useSession } from '../../session/context.ts';
import { formatDate } from '../catalog/catalogFormat.ts';
import { actionLabel, auditApi, dayBoundary, detailsText } from './auditFormat.ts';

const PAGE_SIZE = 50;

interface Filters {
  actor: string;
  action: string;
  resourceType: string;
  resourceId: string;
  from: string;
  to: string;
}

const NO_FILTERS: Filters = { actor: '', action: '', resourceType: '', resourceId: '', from: '', to: '' };

/**
 * An audit log (specification 09, Governance): records newest first, filtered by actor, action,
 * resource and date. The server checks who may read it; this only shows what it answers.
 *
 * @param path   the log's /api/v2 path (a workspace's or the platform's)
 * @param actors the accounts to offer in the actor filter, with their names
 * @param name   the display name of an account ID
 */
export function AuditLog({ path, caption, actors, name, reloadKey = 0 }: {
  path: string;
  caption: string;
  actors: readonly { accountId: string; displayName: string }[];
  name: (accountId: string) => string;
  /** Changing it reads the log again (live updates). */
  reloadKey?: number;
}) {
  const { api } = useSession();
  const [actions, setActions] = useState<string[]>([]);
  const [draft, setDraft] = useState<Filters>(NO_FILTERS);
  const [filters, setFilters] = useState<Filters>(NO_FILTERS);
  const [page, setPage] = useState(0);
  const [records, setRecords] = useState<AuditRecordPage | null>(null);
  const [error, setError] = useState<unknown>(null);

  useEffect(() => {
    let current = true;
    api.get<ListBody<string>>(auditApi.actions)
      .then((body) => {
        if (current) {
          setActions(body.items);
        }
      })
      .catch(() => undefined);
    return () => {
      current = false;
    };
  }, [api]);

  const load = useCallback(() => {
    const params = new URLSearchParams({ page: String(page), size: String(PAGE_SIZE) });
    const from = dayBoundary(filters.from, false);
    const to = dayBoundary(filters.to, true);
    const values: [string, string][] = [['actor', filters.actor], ['action', filters.action],
      ['resourceType', filters.resourceType.trim()], ['resourceId', filters.resourceId.trim()], ['from', from], ['to', to]];
    values.forEach(([key, value]) => {
      if (value !== '') {
        params.set(key, value);
      }
    });
    api.get<AuditRecordPage>(`${path}?${params.toString()}`)
      .then((body) => {
        setRecords(body);
        setError(null);
      })
      .catch((failure: unknown) => {
        setError(failure);
      });
  }, [api, path, filters, page]);

  useEffect(load, [load, reloadKey]);

  const filtered = Object.values(filters).some((value) => value !== '');
  const actor = (record: AuditRecord) =>
    record.actorAccountId === null ? t('audit.system') : name(record.actorAccountId);

  return (
    <>
      <form
        className="do-filters"
        aria-label={t('audit.filters')}
        onSubmit={(event) => {
          event.preventDefault();
          setPage(0);
          setFilters(draft);
        }}
      >
        <fieldset className="do-filters__group">
          <legend>{t('audit.filters')}</legend>
          <SelectField label={t('audit.actor')} value={draft.actor}
            options={[{ value: '', label: t('audit.anyActor') },
              ...actors.map((account) => ({ value: account.accountId, label: account.displayName }))]}
            onChange={(event) => { setDraft({ ...draft, actor: event.target.value }); }} />
          <SelectField label={t('audit.action')} value={draft.action}
            options={[{ value: '', label: t('audit.anyAction') },
              ...actions.map((action) => ({ value: action, label: actionLabel(action) }))]}
            onChange={(event) => { setDraft({ ...draft, action: event.target.value }); }} />
          <TextField label={t('audit.resourceType')} value={draft.resourceType} maxLength={200}
            onChange={(event) => { setDraft({ ...draft, resourceType: event.target.value }); }} />
          <TextField label={t('audit.resourceId')} value={draft.resourceId} maxLength={200}
            onChange={(event) => { setDraft({ ...draft, resourceId: event.target.value }); }} />
          <TextField label={t('audit.from')} type="date" value={draft.from} hint={t('audit.dateHint')}
            onChange={(event) => { setDraft({ ...draft, from: event.target.value }); }} />
          <TextField label={t('audit.to')} type="date" value={draft.to}
            onChange={(event) => { setDraft({ ...draft, to: event.target.value }); }} />
        </fieldset>
        <Button type="submit">{t('audit.apply')}</Button>
        {filtered && (
          <Button onClick={() => { setDraft(NO_FILTERS); setFilters(NO_FILTERS); setPage(0); }}>
            {t('audit.clear')}
          </Button>
        )}
      </form>
      {error !== null && <ErrorMessage error={error} />}
      {records === null && error === null && <Skeleton />}
      {records !== null && (
        <>
          <p role="status">{t('audit.found', { count: records.page.totalItems })}</p>
          <DataTable
            caption={caption}
            rows={records.items}
            rowKey={(record) => String(record.sequence)}
            empty={<EmptyState title={t('audit.empty')} />}
            page={records.page}
            onPage={setPage}
            columns={[
              { key: 'when', header: t('audit.when'), render: (record) => formatDate(record.occurredAt) },
              { key: 'actor', header: t('audit.actor'), render: actor },
              { key: 'action', header: t('audit.action'), render: (record) => actionLabel(record.action) },
              {
                key: 'resource',
                header: t('audit.resource'),
                render: (record) => record.resourceType === null
                  ? t('audit.none')
                  : <>{record.resourceType} <code className="do-hash">{record.resourceId}</code></>,
              },
              { key: 'details', header: t('audit.details'), render: detailsText },
            ]}
          />
        </>
      )}
    </>
  );
}
