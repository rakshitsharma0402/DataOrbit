import type { AuditRecord } from '../../api/types.ts';
import { isMessageKey, t } from '../../i18n/messages.ts';

/** The /api/v2 paths of the audit log. */
export const auditApi = {
  workspace: (workspaceId: string) => `/api/v2/workspaces/${workspaceId}/audit-log`,
  platform: '/api/v2/audit-log',
  actions: '/api/v2/audit-actions',
};

/** The page address of a workspace's audit log. */
export function auditPath(workspaceId: string): string {
  return `/workspaces/${workspaceId}/audit`;
}

/** The readable name of an audited action, or the action itself when it has none. */
export function actionLabel(action: string): string {
  const key = `auditAction.${action}`;
  return isMessageKey(key) ? t(key) : action;
}

/** The details of a record as "name: value" pairs; nested values are written as JSON. */
export function detailsText(record: AuditRecord): string {
  const entries = Object.entries(record.details);
  if (entries.length === 0) {
    return t('audit.none');
  }
  return entries
    .map(([name, value]) => `${name}: ${value !== null && typeof value === 'object' ? JSON.stringify(value) : String(value)}`)
    .join(', ');
}

/**
 * The instant at the start of a local day ("2026-12-15"), or of the following day when
 * {@code endOfDay}, so that both days of a range are included. Empty for no day.
 */
export function dayBoundary(day: string, endOfDay: boolean): string {
  if (day === '') {
    return '';
  }
  const start = new Date(`${day}T00:00:00`);
  if (Number.isNaN(start.getTime())) {
    return '';
  }
  if (endOfDay) {
    start.setDate(start.getDate() + 1);
  }
  return start.toISOString();
}
