import { type SyntheticEvent, useCallback, useEffect, useState } from 'react';

import { messageFor } from '../api/errors.ts';
import { type Member, type PageBody, type Role, roles, type Workspace } from '../api/types.ts';
import { Button } from '../components/Button.tsx';
import { DataTable } from '../components/DataTable.tsx';
import { ConfirmDialog, Dialog } from '../components/Dialog.tsx';
import { EmptyState, ErrorMessage, Skeleton, StatusBadge } from '../components/feedback.tsx';
import { useToast } from '../components/toast.ts';
import { SelectField, TextField } from '../components/fields.tsx';
import { t } from '../i18n/messages.ts';
import { useLiveEvents } from '../live/context.ts';
import { useSession } from '../session/context.ts';

const roleOptions = roles.map((role) => ({ value: role, label: t(`role.${role}`) }));

/** Workspace members and roles (specification 09, Workspace settings). Administrators change them. */
export function MembersPage({ workspace }: { workspace: Workspace }) {
  const { api, refresh } = useSession();
  const toast = useToast();
  const admin = workspace.role === 'ADMINISTRATOR';
  const base = `/api/v2/workspaces/${workspace.workspaceId}/members`;
  const [page, setPage] = useState(0);
  const [members, setMembers] = useState<PageBody<Member> | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [adding, setAdding] = useState(false);
  const [removing, setRemoving] = useState<Member | null>(null);
  const [actionError, setActionError] = useState<unknown>(null);

  const load = useCallback(() => {
    api
      .get<PageBody<Member>>(`${base}?page=${String(page)}&size=50`)
      .then((body) => {
        setMembers(body);
        setError(null);
      })
      .catch((failure: unknown) => {
        setError(failure);
      });
  }, [api, base, page]);

  useEffect(load, [load]);
  useLiveEvents((event) => {
    if (event.workspaceId === workspace.workspaceId && event.type.startsWith('identity.membership.')) {
      load();
    }
  }, load);

  const changeRole = async (member: Member, role: Role) => {
    setActionError(null);
    try {
      await api.post(`${base}/${member.accountId}/role`, { role });
      toast.show(t('members.roleChanged', { name: member.displayName, role: t(`role.${role}`) }));
      load();
      void refresh();
    } catch (failure) {
      setActionError(failure);
    }
  };

  const remove = async (member: Member) => {
    setActionError(null);
    try {
      await api.delete(`${base}/${member.accountId}`);
      toast.show(t('members.removed', { name: member.displayName }));
      setRemoving(null);
      load();
    } catch (failure) {
      setRemoving(null);
      setActionError(failure);
    }
  };

  return (
    <>
      <h1>{t('members.title', { workspace: workspace.name })}</h1>
      {admin && (
        <Button variant="primary" onClick={() => { setAdding(true); }}>
          {t('members.add')}
        </Button>
      )}
      {actionError !== null && <ErrorMessage error={actionError} />}
      {error !== null && <ErrorMessage error={error} />}
      {members === null && error === null && <Skeleton />}
      {members !== null && (
        <DataTable
          caption={t('members.title', { workspace: workspace.name })}
          rows={members.items}
          rowKey={(member) => member.accountId}
          empty={<EmptyState title={t('members.empty')} />}
          page={members.page}
          onPage={setPage}
          columns={[
            { key: 'displayName', header: t('members.displayName'), render: (m) => m.displayName },
            { key: 'username', header: t('members.username'), render: (m) => m.username },
            {
              key: 'role',
              header: t('members.role'),
              render: (m) =>
                admin ? (
                  <SelectField
                    label={t('members.changeRole', { name: m.displayName })}
                    className="do-input do-input--compact"
                    options={roleOptions}
                    value={m.role}
                    onChange={(event) => void changeRole(m, event.target.value as Role)}
                  />
                ) : (
                  t(`role.${m.role}`)
                ),
            },
            {
              key: 'status',
              header: t('members.status'),
              render: (m) => (
                <StatusBadge tone={m.active ? 'success' : 'neutral'} label={t(m.active ? 'status.active' : 'status.disabled')} />
              ),
            },
            ...(admin
              ? [
                  {
                    key: 'actions',
                    header: t('members.actions'),
                    render: (m: Member) => (
                      <Button variant="danger" onClick={() => { setRemoving(m); }}>
                        {t('members.remove', { name: m.displayName })}
                      </Button>
                    ),
                  },
                ]
              : []),
          ]}
        />
      )}
      <AddMemberDialog
        open={adding}
        onClose={() => { setAdding(false); }}
        onAdd={async (accountId, role) => {
          const member = await api.post<Member>(base, { accountId, role });
          toast.show(t('members.added', { name: member.displayName }));
          setAdding(false);
          load();
        }}
      />
      <ConfirmDialog
        open={removing !== null}
        danger
        title={t('members.remove', { name: removing?.displayName ?? '' })}
        message={t('members.removeConfirm', { name: removing?.displayName ?? '', workspace: workspace.name })}
        confirmLabel={t('members.remove', { name: removing?.displayName ?? '' })}
        onCancel={() => { setRemoving(null); }}
        onConfirm={() => {
          if (removing !== null) {
            void remove(removing);
          }
        }}
      />
    </>
  );
}

function AddMemberDialog({
  open,
  onClose,
  onAdd,
}: {
  open: boolean;
  onClose: () => void;
  onAdd: (accountId: string, role: Role) => Promise<void>;
}) {
  const [accountId, setAccountId] = useState('');
  const [role, setRole] = useState<Role>('MEMBER');
  const [error, setError] = useState<string | null>(null);

  const submit = async (event: SyntheticEvent) => {
    event.preventDefault();
    if (accountId.trim() === '') {
      setError(t('field.required'));
      return;
    }
    try {
      await onAdd(accountId.trim(), role);
      setAccountId('');
      setError(null);
    } catch (failure) {
      setError(messageFor(failure));
    }
  };

  return (
    <Dialog
      open={open}
      title={t('members.add')}
      onClose={onClose}
      footer={
        <>
          <Button onClick={onClose}>{t('common.cancel')}</Button>
          <Button variant="primary" type="submit" form="add-member-form">
            {t('members.add')}
          </Button>
        </>
      }
    >
      <form id="add-member-form" noValidate onSubmit={(event) => void submit(event)}>
        <TextField label={t('members.account')} value={accountId} error={error}
          onChange={(event) => { setAccountId(event.target.value); }} />
        <SelectField label={t('members.role')} options={roleOptions} value={role}
          onChange={(event) => { setRole(event.target.value as Role); }} />
      </form>
    </Dialog>
  );
}
