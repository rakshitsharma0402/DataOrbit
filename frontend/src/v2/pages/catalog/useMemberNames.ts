import { useCallback, useEffect, useState } from 'react';

import type { Member, PageBody } from '../../api/types.ts';
import { useSession } from '../../session/context.ts';
import { catalogApi } from './catalogFormat.ts';

/**
 * The display names of the workspace's members, for showing owners and authors. An account that
 * is not (or no longer) a member shows as its ID.
 */
export function useMemberNames(workspaceId: string): (accountId: string) => string {
  const { api } = useSession();
  const [names, setNames] = useState<ReadonlyMap<string, string>>(new Map());

  useEffect(() => {
    let current = true;
    api
      .get<PageBody<Member>>(`${catalogApi.members(workspaceId)}?size=200`)
      .then((body) => {
        if (current) {
          setNames(new Map(body.items.map((member) => [member.accountId, member.displayName])));
        }
      })
      .catch(() => undefined);
    return () => {
      current = false;
    };
  }, [api, workspaceId]);

  return useCallback((accountId: string) => names.get(accountId) ?? accountId, [names]);
}
