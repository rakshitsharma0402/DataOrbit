import type { QualityRule } from '../../api/types.ts';
import { t } from '../../i18n/messages.ts';

/** The /api/v2 paths of quality. */
export const qualityApi = {
  rules: (workspaceId: string, assetId: string) => `/api/v2/workspaces/${workspaceId}/assets/${assetId}/quality-rules`,
  reports: (workspaceId: string, assetId: string, versionNumber: number) =>
    `/api/v2/workspaces/${workspaceId}/assets/${assetId}/versions/${String(versionNumber)}/quality-reports`,
  profile: (workspaceId: string, assetId: string, versionNumber: number) =>
    `/api/v2/workspaces/${workspaceId}/assets/${assetId}/versions/${String(versionNumber)}/profile`,
};

const bound = (value: number | null | undefined) => (value === null || value === undefined ? t('quality.unbounded') : String(value));

/** A rule as one plain sentence. */
export function describeRule(rule: QualityRule): string {
  return t(`quality.describe.${rule.type}`, {
    column: rule.column ?? '',
    min: bound(rule.min),
    max: bound(rule.max),
    pattern: rule.pattern ?? '',
    values: (rule.values ?? []).join(', '),
  });
}

/** Whether a rule type names a column. */
export function needsColumn(type: QualityRule['type']): boolean {
  return type !== 'ROW_COUNT';
}
