import type { Export } from '../../api/types.ts';
import type { Tone } from '../../components/feedback.tsx';
import { t } from '../../i18n/messages.ts';
import { jobTone } from '../ingestion/ingestionFormat.ts';

/** The /api/v2 paths of delivery. */
export const deliveryApi = {
  exports: (workspaceId: string) => `/api/v2/workspaces/${workspaceId}/exports`,
  export: (workspaceId: string, exportId: string) => `/api/v2/workspaces/${workspaceId}/exports/${exportId}`,
  content: (workspaceId: string, exportId: string) => `/api/v2/workspaces/${workspaceId}/exports/${exportId}/content`,
  request: (workspaceId: string, assetId: string, versionNumber: number) =>
    `/api/v2/workspaces/${workspaceId}/assets/${assetId}/versions/${String(versionNumber)}/exports`,
};

/** The page address of the delivery history. */
export function deliveryPath(workspaceId: string): string {
  return `/workspaces/${workspaceId}/delivery`;
}

/** What an export delivered, or while it waits, what its job is doing. */
export function exportStatus(item: Export): { tone: Tone; label: string } {
  if (item.state === 'COMPLETED') {
    return { tone: 'success', label: t('exportState.COMPLETED') };
  }
  if (item.state === 'FAILED') {
    return { tone: 'danger', label: t('exportState.FAILED') };
  }
  return item.jobState === null
    ? { tone: 'neutral', label: t('exportState.REQUESTED') }
    : { tone: jobTone(item.jobState), label: t(`jobState.${item.jobState}`) };
}
