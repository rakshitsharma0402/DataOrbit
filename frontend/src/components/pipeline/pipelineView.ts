import type { StatusResponse } from '../../types/api.ts';

/** The five fixed logical steps of V1 processing (handbook chapter 16). */
export type StepId = 'upload' | 'validation' | 'classification' | 'storage' | 'quarantine';

/**
 * How a step is presented. `active` is the step the server has recorded as in progress; nothing
 * is shown as active because of elapsed time.
 */
export type StepState = 'waiting' | 'active' | 'done' | 'skipped' | 'attention';

export interface StepView {
  readonly id: StepId;
  readonly title: string;
  readonly state: StepState;
  /** One short line, from committed facts only. */
  readonly detail: string;
}

export interface PipelineView {
  readonly steps: readonly StepView[];
  /** Whether the invalid-content branch is the path taken. */
  readonly quarantineBranch: boolean;
}

export const STEP_TITLES: Readonly<Record<StepId, string>> = {
  upload: 'Upload',
  validation: 'Validation',
  classification: 'Classification',
  storage: 'Storage',
  quarantine: 'Quarantine',
};

type Partial5 = Partial<Record<StepId, readonly [StepState, string]>>;

/**
 * Derives the diagram from the server's committed status alone (handbook chapter 16, table "Backend
 * state → UI behavior"). A quarantined file never shows a classification result, and a tier is shown
 * only when the server reports one.
 */
export function pipelineView(status: StatusResponse | null): PipelineView {
  const steps = (overrides: Partial5, quarantineBranch = false): PipelineView => ({
    quarantineBranch,
    steps: (['upload', 'validation', 'classification', 'storage', 'quarantine'] as const).map((id) => {
      const [state, detail] = overrides[id] ?? (['waiting', 'Not started'] as const);
      return { id, title: STEP_TITLES[id], state, detail };
    }),
  });

  if (status === null) {
    return steps({ upload: ['waiting', 'Choose a CSV file to upload'] });
  }
  const staged = ['done', 'Staged with its SHA-256 recorded'] as const;
  const valid = ['done', 'Valid CSV'] as const;
  const invalid = ['done', 'Invalid CSV content found'] as const;
  const notApplicable = ['skipped', 'Not used for invalid content'] as const;
  const notUsed = ['skipped', 'Not used for valid content'] as const;

  switch (status.uploadState) {
    case 'INITIALIZED':
      return steps({ upload: ['active', 'Ready for the file bytes'] });
    case 'UPLOADING':
      return steps({ upload: ['active', 'Receiving the file'] });
    case 'RECOVERY_REQUIRED':
      return steps({ upload: ['attention', 'Recovery required; the received bytes were kept'] });
    case 'STAGED':
      break;
  }

  switch (status.jobState) {
    case null:
      return steps({ upload: staged, validation: ['waiting', 'Ready to process'] });
    case 'PENDING':
      return steps({ upload: staged, validation: ['active', 'Job claimed; starting'] });
    case 'VALIDATING':
      return steps({ upload: staged, validation: ['active', 'Checking the CSV'] });
    case 'CLASSIFYING':
      return steps({ upload: staged, validation: valid, classification: ['active', 'Choosing a storage tier'] });
    case 'STORING':
      return steps({
        upload: staged,
        validation: valid,
        classification: ['done', 'Tier chosen'],
        storage: ['active', 'Copying and verifying'],
        quarantine: notUsed,
      });
    case 'QUARANTINING':
      return steps(
        {
          upload: staged,
          validation: invalid,
          classification: notApplicable,
          storage: notApplicable,
          quarantine: ['active', 'Copying to quarantine and verifying'],
        },
        true,
      );
    case 'FAILED':
      // Status does not say which step failed, so no step is blamed; the error is shown as text.
      return steps({
        upload: staged,
        validation: ['attention', 'Processing failed; see the error'],
      });
    case 'COMPLETED':
      break;
  }

  switch (status.disposition) {
    case 'STORED':
      return steps({
        upload: staged,
        validation: valid,
        classification: ['done', status.storageTier === null ? 'Tier chosen' : `${status.storageTier} tier`],
        storage: ['done', status.storageTier === null ? 'Stored and verified' : `Stored in ${status.storageTier}, verified`],
        quarantine: notUsed,
      });
    case 'QUARANTINED':
      return steps(
        {
          upload: staged,
          validation: invalid,
          classification: notApplicable,
          storage: notApplicable,
          quarantine: ['done', 'Kept in quarantine for seven days'],
        },
        true,
      );
    case 'EXPIRED':
      return steps(
        {
          upload: staged,
          validation: invalid,
          classification: notApplicable,
          storage: notApplicable,
          quarantine: ['done', 'Quarantine period ended; the file was removed'],
        },
        true,
      );
    case 'NONE':
      return steps({ upload: staged, validation: ['attention', 'Completed without an outcome; check the history'] });
  }
}
