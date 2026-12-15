import { useCallback, useEffect, useState } from 'react';

import type { Export, PageBody } from '../../api/types.ts';
import { Button } from '../../components/Button.tsx';
import { ErrorMessage, Skeleton } from '../../components/feedback.tsx';
import { Link } from '../../components/Link.tsx';
import { useToast } from '../../components/toast.ts';
import { t } from '../../i18n/messages.ts';
import { useLiveEvents } from '../../live/context.ts';
import { useSession } from '../../session/context.ts';
import { deliveryApi, deliveryPath } from './deliveryFormat.ts';
import { ExportDialog } from './ExportDialog.tsx';
import { ExportTable } from './ExportTable.tsx';

/** The version page's exports: request an export, and the version's exports with their status. */
export function VersionExportsSection({ workspaceId, assetId, versionNumber, versionId, label, canExport }: {
  workspaceId: string;
  assetId: string;
  versionNumber: number;
  versionId: string;
  label: string;
  canExport: boolean;
}) {
  const { api } = useSession();
  const toast = useToast();
  const [exports, setExports] = useState<Export[] | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [open, setOpen] = useState(false);

  const load = useCallback(() => {
    api.get<PageBody<Export>>(`${deliveryApi.exports(workspaceId)}?versionId=${versionId}&size=10`)
      .then((body) => {
        setExports(body.items);
        setError(null);
      })
      .catch((failure: unknown) => {
        setError(failure);
      });
  }, [api, workspaceId, versionId]);

  useEffect(load, [load]);
  useLiveEvents((event) => {
    if (event.workspaceId === workspaceId
      && (event.type.startsWith('delivery.') || event.type.startsWith('execution.job.'))) {
      load();
    }
  }, load);

  return (
    <section aria-labelledby="version-exports">
      <h2 id="version-exports">{t('export.heading')}</h2>
      <div className="do-actions">
        {canExport && <Button onClick={() => { setOpen(true); }}>{t('export.open')}</Button>}
        <Link href={deliveryPath(workspaceId)}>{t('export.history')}</Link>
      </div>
      {error !== null && <ErrorMessage error={error} />}
      {exports === null && error === null && <Skeleton lines={2} />}
      {exports !== null && (
        <ExportTable caption={t('export.heading')} workspaceId={workspaceId} exports={exports} showVersion={false} />
      )}
      <ExportDialog open={open} workspaceId={workspaceId} assetId={assetId} versionNumber={versionNumber} label={label}
        onClose={() => { setOpen(false); }}
        onRequested={() => {
          setOpen(false);
          toast.show(t('export.requested'));
          load();
        }} />
    </section>
  );
}
