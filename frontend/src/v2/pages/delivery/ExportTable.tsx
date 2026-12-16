import type { Export } from '../../api/types.ts';
import { DataTable } from '../../components/DataTable.tsx';
import { EmptyState, StatusBadge } from '../../components/feedback.tsx';
import { Link } from '../../components/Link.tsx';
import { isMessageKey, t } from '../../i18n/messages.ts';
import { catalogPaths, formatBytes, formatDate } from '../catalog/catalogFormat.ts';
import { deliveryApi, exportStatus } from './deliveryFormat.ts';

/** Exports with destination, status, size and checksum, and a download link once completed. */
export function ExportTable({ caption, workspaceId, exports, showVersion, page, onPage }: {
  caption: string;
  workspaceId: string;
  exports: readonly Export[];
  showVersion: boolean;
  page?: { number: number; totalPages: number };
  onPage?: (number: number) => void;
}) {
  return (
    <DataTable
      caption={caption}
      rows={exports}
      rowKey={(item) => item.exportId}
      empty={<EmptyState title={t(showVersion ? 'delivery.empty' : 'delivery.emptyVersion')} />}
      {...(page === undefined ? {} : { page })}
      {...(onPage === undefined ? {} : { onPage })}
      columns={[
        ...(showVersion ? [{
          key: 'version',
          header: t('delivery.version'),
          render: (item: Export) => item.assetId === null || item.versionNumber === null
            ? t('delivery.unknownVersion')
            : (
              <Link href={catalogPaths.version(workspaceId, item.assetId, item.versionNumber)}>
                {t('delivery.versionName', { name: item.assetName ?? '', number: item.versionNumber })}
              </Link>
            ),
        }] : []),
        { key: 'destination', header: t('delivery.destination'), render: (item: Export) => t(`destination.${item.destination}`) },
        {
          key: 'status',
          header: t('delivery.status'),
          render: (item: Export) => {
            const status = exportStatus(item);
            return (
              <>
                <StatusBadge tone={status.tone} label={status.label} />
                {item.failureCode !== null && <> {failure(item.failureCode)}</>}
              </>
            );
          },
        },
        {
          key: 'size',
          header: t('delivery.size'),
          numeric: true,
          render: (item: Export) => item.sizeBytes === null ? t('delivery.none') : formatBytes(item.sizeBytes),
        },
        {
          key: 'sha256',
          header: t('delivery.sha256'),
          render: (item: Export) => item.sha256 === null ? t('delivery.none') : <code className="do-hash">{item.sha256}</code>,
        },
        { key: 'created', header: t('delivery.created'), render: (item: Export) => formatDate(item.createdAt) },
        {
          key: 'file',
          header: t('delivery.file'),
          render: (item: Export) => item.state === 'COMPLETED'
            ? (
              <a href={deliveryApi.content(workspaceId, item.exportId)} download
                aria-label={t('delivery.downloadNamed', { file: item.filename })}>
                {t('delivery.download')}
              </a>
            )
            : t('delivery.none'),
        },
      ]}
    />
  );
}

function failure(code: string): string {
  const key = `exportFailure.${code}`;
  return isMessageKey(key) ? t(key) : code;
}
