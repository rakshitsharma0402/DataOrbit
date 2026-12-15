import { useCallback, useEffect, useState } from 'react';

import type { Export, PageBody, Workspace } from '../../api/types.ts';
import { ErrorMessage, Skeleton } from '../../components/feedback.tsx';
import { t } from '../../i18n/messages.ts';
import { useLiveEvents } from '../../live/context.ts';
import { useSession } from '../../session/context.ts';
import { deliveryApi } from './deliveryFormat.ts';
import { ExportTable } from './ExportTable.tsx';

const PAGE_SIZE = 25;

/**
 * The delivery history (specification 09, Delivery): every export of the workspace with
 * destination, status, size and checksum, newest first. Reloads on delivery and job events.
 */
export function DeliveryPage({ workspace }: { workspace: Workspace }) {
  const { api } = useSession();
  const [page, setPage] = useState(0);
  const [exports, setExports] = useState<PageBody<Export> | null>(null);
  const [error, setError] = useState<unknown>(null);

  const load = useCallback(() => {
    const params = new URLSearchParams({ page: String(page), size: String(PAGE_SIZE) });
    api.get<PageBody<Export>>(`${deliveryApi.exports(workspace.workspaceId)}?${params.toString()}`)
      .then((body) => {
        setExports(body);
        setError(null);
      })
      .catch((failure: unknown) => {
        setError(failure);
      });
  }, [api, workspace.workspaceId, page]);

  useEffect(load, [load]);
  useLiveEvents((event) => {
    if (event.workspaceId === workspace.workspaceId
      && (event.type.startsWith('delivery.') || event.type.startsWith('execution.job.'))) {
      load();
    }
  }, load);

  return (
    <>
      <h1>{t('delivery.title')}</h1>
      <p>{t('delivery.intro')}</p>
      {error !== null && <ErrorMessage error={error} />}
      {exports === null && error === null && <Skeleton />}
      {exports !== null && (
        <ExportTable caption={t('delivery.title')} workspaceId={workspace.workspaceId} exports={exports.items}
          showVersion page={{ number: exports.page.number, totalPages: exports.page.totalPages }} onPage={setPage} />
      )}
    </>
  );
}
