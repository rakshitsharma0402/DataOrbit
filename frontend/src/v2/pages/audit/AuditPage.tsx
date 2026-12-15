import { useCallback, useEffect, useState } from 'react';

import type { Member, PageBody, Workspace } from '../../api/types.ts';
import { t } from '../../i18n/messages.ts';
import { useLiveEvents } from '../../live/context.ts';
import { useSession } from '../../session/context.ts';
import { catalogApi } from '../catalog/catalogFormat.ts';
import { AuditLog } from './AuditLog.tsx';
import { auditApi } from './auditFormat.ts';

/** A workspace's audit log, for its administrators (specification 09, Governance). */
export function AuditPage({ workspace }: { workspace: Workspace }) {
  const { api } = useSession();
  const [members, setMembers] = useState<Member[]>([]);
  const [reloadKey, setReloadKey] = useState(0);

  useEffect(() => {
    let current = true;
    api.get<PageBody<Member>>(`${catalogApi.members(workspace.workspaceId)}?size=200`)
      .then((body) => {
        if (current) {
          setMembers(body.items);
        }
      })
      .catch(() => undefined);
    return () => {
      current = false;
    };
  }, [api, workspace.workspaceId]);

  // An actor who is no longer a member shows as its account ID.
  const name = useCallback((accountId: string) =>
    members.find((member) => member.accountId === accountId)?.displayName ?? accountId, [members]);

  useLiveEvents((event) => {
    if (event.workspaceId === workspace.workspaceId) {
      setReloadKey((key) => key + 1);
    }
  }, () => { setReloadKey((key) => key + 1); });

  return (
    <>
      <h1>{t('audit.title')}</h1>
      <p>{t('audit.intro')}</p>
      <AuditLog path={auditApi.workspace(workspace.workspaceId)} caption={t('audit.title')} actors={members}
        name={name} reloadKey={reloadKey} />
    </>
  );
}
