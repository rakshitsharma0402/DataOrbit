import type { Disposition, JobState, QualityOutcome, TaskState, UploadState } from '../../api/types.ts';
import type { Tone } from '../../components/toast.ts';
import { isMessageKey, t } from '../../i18n/messages.ts';

/** The ingestion paths of a workspace. */
export const ingestionPaths = {
  list: (workspaceId: string) => `/workspaces/${workspaceId}/ingestion`,
  create: (workspaceId: string) => `/workspaces/${workspaceId}/ingestion/new`,
  request: (workspaceId: string, requestId: string) => `/workspaces/${workspaceId}/ingestion/${requestId}`,
  review: (workspaceId: string) => `/workspaces/${workspaceId}/review`,
};

/** The /api/v2 paths of ingestion, jobs and maintenance tasks. */
export const ingestionApi = {
  requests: (workspaceId: string) => `/api/v2/workspaces/${workspaceId}/ingestion-requests`,
  request: (workspaceId: string, requestId: string) => `/api/v2/workspaces/${workspaceId}/ingestion-requests/${requestId}`,
  jobs: (workspaceId: string) => `/api/v2/workspaces/${workspaceId}/jobs`,
  job: (workspaceId: string, jobId: string) => `/api/v2/workspaces/${workspaceId}/jobs/${jobId}`,
  tasks: (workspaceId: string) => `/api/v2/workspaces/${workspaceId}/maintenance-tasks`,
  task: (workspaceId: string, taskId: string) => `/api/v2/workspaces/${workspaceId}/maintenance-tasks/${taskId}`,
};

export function uploadTone(state: UploadState): Tone {
  return state === 'STAGED' ? 'success' : state === 'RECOVERY_REQUIRED' ? 'danger' : state === 'UPLOADING' ? 'info' : 'neutral';
}

export function jobTone(state: JobState | null): Tone {
  switch (state) {
    case 'SUCCEEDED':
      return 'success';
    case 'FAILED':
    case 'RECOVERY_REQUIRED':
      return 'danger';
    case 'RUNNING':
    case 'QUEUED':
      return 'info';
    case 'RETRY_PENDING':
      return 'warning';
    default:
      return 'neutral';
  }
}

export function dispositionTone(disposition: Disposition): Tone {
  return disposition === 'REGISTERED' ? 'success' : disposition === 'QUARANTINED' ? 'warning' : 'neutral';
}

export function outcomeTone(outcome: QualityOutcome): Tone {
  return outcome === 'PASSED' ? 'success' : outcome === 'FAILED' ? 'danger' : 'warning';
}

export function taskTone(state: TaskState): Tone {
  return state === 'BLOCKED' ? 'danger' : state === 'COMPLETED' ? 'success' : 'neutral';
}

/** The label of a job step, or the step itself when it has none. */
export function stepLabel(step: string | null): string {
  if (step === null) {
    return t('ingestion.noStep');
  }
  const key = `step.${step}`;
  return isMessageKey(key) ? t(key) : step;
}

/**
 * Suggests a CSV dialect from the start of a file: the delimiter that splits the first lines most
 * consistently, and whether the file starts with {@code #} comment lines. Only a suggestion: the
 * user declares the dialect and the server checks the whole file.
 */
export function suggestDialect(head: string): { delimiter: string; comments: string } {
  const lines = head.split(/\r?\n/);
  const comments = lines[0]?.startsWith('#') === true ? 'hash' : 'none';
  const data = lines.filter((line) => line !== '' && !line.startsWith('#')).slice(0, 20);
  const candidates: [string, string][] = [[',', ','], [';', ';'], ['|', '|'], ['tab', '\t']];
  let best = ',';
  let bestScore = 0;
  for (const [name, character] of candidates) {
    const counts = data.map((line) => line.split(character).length - 1);
    const first = counts[0] ?? 0;
    if (first > 0 && counts.every((count) => count === first) && first > bestScore) {
      best = name;
      bestScore = first;
    }
  }
  return { delimiter: best, comments };
}

/** The CSV format options for a declared dialect (none for other formats). */
export function formatOptionsOf(format: string, delimiter: string, comments: string): Record<string, string> {
  return format === 'csv' ? { delimiter, comments } : {};
}
