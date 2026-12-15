import { type SyntheticEvent, useCallback, useEffect, useState } from 'react';

import { ApiError } from '../api/client.ts';
import { messageFor } from '../api/errors.ts';
import type { Account, PageBody, Workspace } from '../api/types.ts';
import { Button } from '../components/Button.tsx';
import { DataTable } from '../components/DataTable.tsx';
import { ConfirmDialog, Dialog } from '../components/Dialog.tsx';
import { EmptyState, ErrorMessage, Skeleton, StatusBadge } from '../components/feedback.tsx';
import { useToast } from '../components/toast.ts';
import { Checkbox, TextField } from '../components/fields.tsx';
import { Tabs } from '../components/Tabs.tsx';
import { t } from '../i18n/messages.ts';
import { useSession, useSignedIn } from '../session/context.ts';
import { AuditLog } from './audit/AuditLog.tsx';
import { auditApi } from './audit/auditFormat.ts';

/** Platform administration (specification 09): accounts and workspaces. */
export function AdminPage() {
  return (
    <>
      <h1>{t('admin.title')}</h1>
      <Tabs
        label={t('admin.title')}
        tabs={[
          { id: 'accounts', label: t('admin.accounts'), content: <Accounts /> },
          { id: 'workspaces', label: t('admin.workspaces'), content: <Workspaces /> },
          { id: 'audit', label: t('audit.platformTitle'), content: <PlatformAudit /> },
        ]}
      />
    </>
  );
}

/** The platform audit log: sign-ins, sessions and accounts. */
function PlatformAudit() {
  const { api } = useSession();
  const [accounts, setAccounts] = useState<Account[]>([]);

  useEffect(() => {
    let current = true;
    api.get<PageBody<Account>>('/api/v2/accounts?size=200')
      .then((body) => {
        if (current) {
          setAccounts(body.items);
        }
      })
      .catch(() => undefined);
    return () => {
      current = false;
    };
  }, [api]);

  const name = useCallback((accountId: string) =>
    accounts.find((account) => account.accountId === accountId)?.displayName ?? accountId, [accounts]);

  return (
    <>
      <p>{t('audit.platformIntro')}</p>
      <AuditLog path={auditApi.platform} caption={t('audit.platformTitle')} actors={accounts} name={name} />
    </>
  );
}

function Accounts() {
  const { api } = useSession();
  const toast = useToast();
  const [page, setPage] = useState(0);
  const [accounts, setAccounts] = useState<PageBody<Account> | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [creating, setCreating] = useState(false);
  const [disabling, setDisabling] = useState<Account | null>(null);

  const load = useCallback(() => {
    api
      .get<PageBody<Account>>(`/api/v2/accounts?page=${String(page)}&size=50`)
      .then(setAccounts)
      .catch((failure: unknown) => {
        setError(failure);
      });
  }, [api, page]);
  useEffect(load, [load]);

  const disable = async (account: Account) => {
    try {
      await api.post(`/api/v2/accounts/${account.accountId}/disable`);
      toast.show(t('admin.accountDisabled', { name: account.username }));
      load();
    } catch (failure) {
      setError(failure);
    }
    setDisabling(null);
  };

  return (
    <>
      <Button variant="primary" onClick={() => { setCreating(true); }}>
        {t('admin.createAccount')}
      </Button>
      {error !== null && <ErrorMessage error={error} />}
      {accounts === null && error === null && <Skeleton />}
      {accounts !== null && (
        <DataTable
          caption={t('admin.accounts')}
          rows={accounts.items}
          rowKey={(account) => account.accountId}
          empty={<EmptyState title={t('members.empty')} />}
          page={accounts.page}
          onPage={setPage}
          columns={[
            { key: 'username', header: t('members.username'), render: (a) => a.username },
            { key: 'displayName', header: t('members.displayName'), render: (a) => a.displayName },
            { key: 'accountId', header: t('members.account'), render: (a) => <code>{a.accountId}</code> },
            {
              key: 'status',
              header: t('members.status'),
              render: (a) => (
                <StatusBadge tone={a.active ? 'success' : 'neutral'} label={t(a.active ? 'status.active' : 'status.disabled')} />
              ),
            },
            {
              key: 'actions',
              header: t('members.actions'),
              render: (a) =>
                a.active && (
                  <Button variant="danger" onClick={() => { setDisabling(a); }}>
                    {t('admin.disable', { name: a.username })}
                  </Button>
                ),
            },
          ]}
        />
      )}
      <CreateAccountDialog
        open={creating}
        onClose={() => { setCreating(false); }}
        onCreated={(account) => {
          toast.show(t('admin.accountCreated', { name: account.username }));
          setCreating(false);
          load();
        }}
      />
      <ConfirmDialog
        open={disabling !== null}
        danger
        title={t('admin.disable', { name: disabling?.username ?? '' })}
        message={t('admin.disableConfirm', { name: disabling?.username ?? '' })}
        confirmLabel={t('admin.disable', { name: disabling?.username ?? '' })}
        onCancel={() => { setDisabling(null); }}
        onConfirm={() => {
          if (disabling !== null) {
            void disable(disabling);
          }
        }}
      />
    </>
  );
}

/** Field errors of a 400 by field name, and a general message for anything else. */
function fieldErrors(failure: unknown): { fields: Record<string, string>; general: string | null } {
  if (failure instanceof ApiError && failure.problem?.fieldErrors && failure.problem.fieldErrors.length > 0) {
    return { fields: Object.fromEntries(failure.problem.fieldErrors.map((e) => [e.field, e.message])), general: null };
  }
  return { fields: {}, general: messageFor(failure) };
}

function CreateAccountDialog({
  open,
  onClose,
  onCreated,
}: {
  open: boolean;
  onClose: () => void;
  onCreated: (account: Account) => void;
}) {
  const { api } = useSession();
  const [values, setValues] = useState({ username: '', displayName: '', password: '', platformAdmin: false });
  const [errors, setErrors] = useState<{ fields: Record<string, string>; general: string | null }>({ fields: {}, general: null });

  const submit = async (event: SyntheticEvent) => {
    event.preventDefault();
    try {
      onCreated(await api.post<Account>('/api/v2/accounts', values));
      setValues({ username: '', displayName: '', password: '', platformAdmin: false });
      setErrors({ fields: {}, general: null });
    } catch (failure) {
      setErrors(fieldErrors(failure));
    }
  };

  return (
    <Dialog
      open={open}
      title={t('admin.createAccount')}
      onClose={onClose}
      footer={
        <>
          <Button onClick={onClose}>{t('common.cancel')}</Button>
          <Button variant="primary" type="submit" form="create-account-form">
            {t('admin.createAccount')}
          </Button>
        </>
      }
    >
      <form id="create-account-form" noValidate onSubmit={(event) => void submit(event)}>
        {errors.general !== null && <p role="alert" className="do-field__error">{errors.general}</p>}
        <TextField label={t('login.username')} autoComplete="off" value={values.username} error={errors.fields['username']}
          onChange={(event) => { setValues({ ...values, username: event.target.value }); }} />
        <TextField label={t('field.displayName')} value={values.displayName} error={errors.fields['displayName']}
          onChange={(event) => { setValues({ ...values, displayName: event.target.value }); }} />
        <TextField label={t('login.password')} type="password" autoComplete="new-password" value={values.password}
          error={errors.fields['password']} onChange={(event) => { setValues({ ...values, password: event.target.value }); }} />
        <Checkbox label={t('field.platformAdmin')} checked={values.platformAdmin}
          onChange={(event) => { setValues({ ...values, platformAdmin: event.target.checked }); }} />
      </form>
    </Dialog>
  );
}

function Workspaces() {
  const session = useSignedIn();
  const { api, refresh } = useSession();
  const toast = useToast();
  const [values, setValues] = useState({ slug: '', name: '' });
  const [errors, setErrors] = useState<{ fields: Record<string, string>; general: string | null }>({ fields: {}, general: null });

  const submit = async (event: SyntheticEvent) => {
    event.preventDefault();
    try {
      const created = await api.post<Workspace>('/api/v2/workspaces', values);
      toast.show(t('admin.workspaceCreated', { name: created.name }));
      setValues({ slug: '', name: '' });
      setErrors({ fields: {}, general: null });
      await refresh();
    } catch (failure) {
      setErrors(fieldErrors(failure));
    }
  };

  return (
    <>
      <DataTable
        caption={t('admin.workspaces')}
        rows={session.workspaces}
        rowKey={(w) => w.workspaceId}
        empty={<EmptyState title={t('members.empty')} />}
        columns={[
          { key: 'name', header: t('field.name'), render: (w) => w.name },
          { key: 'slug', header: t('field.slug'), render: (w) => <code>{w.slug}</code> },
          { key: 'role', header: t('members.role'), render: (w) => t(`role.${w.role}`) },
        ]}
      />
      <form className="do-inline-form" noValidate onSubmit={(event) => void submit(event)}>
        <h2>{t('admin.createWorkspace')}</h2>
        {errors.general !== null && <p role="alert" className="do-field__error">{errors.general}</p>}
        <TextField label={t('field.slug')} value={values.slug} error={errors.fields['slug']}
          onChange={(event) => { setValues({ ...values, slug: event.target.value }); }} />
        <TextField label={t('field.name')} value={values.name} error={errors.fields['name']}
          onChange={(event) => { setValues({ ...values, name: event.target.value }); }} />
        <Button type="submit" variant="primary">{t('admin.createWorkspace')}</Button>
      </form>
    </>
  );
}
