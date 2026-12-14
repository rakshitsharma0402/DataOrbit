import type { PipelineSchedule, StepState } from '../../api/types.ts';
import type { Tone } from '../../components/toast.ts';
import { t } from '../../i18n/messages.ts';
import { formatDate } from '../catalog/catalogFormat.ts';

/** The pipeline paths of a workspace. */
export const pipelinePaths = {
  list: (workspaceId: string) => `/workspaces/${workspaceId}/pipelines`,
  create: (workspaceId: string) => `/workspaces/${workspaceId}/pipelines/new`,
  pipeline: (workspaceId: string, pipelineId: string) => `/workspaces/${workspaceId}/pipelines/${pipelineId}`,
  run: (workspaceId: string, pipelineId: string, runId: string) =>
    `/workspaces/${workspaceId}/pipelines/${pipelineId}/runs/${runId}`,
};

/** The /api/v2 paths of pipelines, their versions, runs and schedules. */
export const pipelineApi = {
  pipelines: (workspaceId: string) => `/api/v2/workspaces/${workspaceId}/pipelines`,
  validate: (workspaceId: string) => `/api/v2/workspaces/${workspaceId}/pipelines/validate`,
  pipeline: (workspaceId: string, pipelineId: string) => `/api/v2/workspaces/${workspaceId}/pipelines/${pipelineId}`,
  versions: (workspaceId: string, pipelineId: string) => `/api/v2/workspaces/${workspaceId}/pipelines/${pipelineId}/versions`,
  version: (workspaceId: string, pipelineId: string, versionNumber: number) =>
    `/api/v2/workspaces/${workspaceId}/pipelines/${pipelineId}/versions/${String(versionNumber)}`,
  runs: (workspaceId: string, pipelineId: string) => `/api/v2/workspaces/${workspaceId}/pipelines/${pipelineId}/runs`,
  run: (workspaceId: string, pipelineId: string, runId: string) =>
    `/api/v2/workspaces/${workspaceId}/pipelines/${pipelineId}/runs/${runId}`,
  schedules: (workspaceId: string, pipelineId: string) =>
    `/api/v2/workspaces/${workspaceId}/pipelines/${pipelineId}/schedules`,
};

export function stepTone(state: StepState): Tone {
  switch (state) {
    case 'SUCCEEDED':
      return 'success';
    case 'FAILED':
    case 'INTERRUPTED':
      return 'danger';
    case 'RUNNING':
      return 'info';
    case 'CANCELLED':
      return 'warning';
    default:
      return 'neutral';
  }
}

/** One line for a schedule: when it fires and, for an active one, its next time. */
export function scheduleText(schedule: PipelineSchedule): string {
  const when = schedule.type === 'CRON'
    ? t('schedule.cron', { cron: schedule.cron ?? '', zone: schedule.timeZone ?? 'UTC' })
    : t('schedule.once', { at: schedule.at === null ? '' : formatDate(schedule.at) });
  return schedule.nextFireAt === null ? when : `${when}, ${t('schedule.next', { at: formatDate(schedule.nextFireAt) })}`;
}

/** Elapsed time between two instants, in seconds with one decimal below a minute. */
export function formatDuration(from: string | null, to: string | null): string {
  if (from === null || to === null) {
    return t('run.noTime');
  }
  const millis = Math.max(0, Date.parse(to) - Date.parse(from));
  if (millis < 60_000) {
    return t('run.seconds', { value: (millis / 1000).toFixed(1) });
  }
  const minutes = Math.floor(millis / 60_000);
  return t('run.minutes', { minutes, seconds: Math.round((millis % 60_000) / 1000) });
}

/** Parameter values as one readable line, in name order. */
export function parametersText(parameters: Record<string, unknown>): string {
  const entries = Object.entries(parameters).sort(([a], [b]) => a.localeCompare(b));
  return entries.length === 0 ? t('run.noParameters') : entries.map(([name, value]) => `${name} = ${JSON.stringify(value)}`).join(', ');
}
