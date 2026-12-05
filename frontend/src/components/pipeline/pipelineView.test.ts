import { describe, expect, it } from 'vitest';

import type { StatusResponse } from '../../types/api.ts';
import { pipelineView, type StepId, type StepState } from './pipelineView.ts';

const BASE: StatusResponse = {
  datasetId: 'd',
  uploadState: 'STAGED',
  disposition: 'NONE',
  jobId: null,
  jobState: null,
  storageTier: null,
  currentStep: '',
  lastError: null,
  cleanupPending: false,
};

function states(status: StatusResponse | null): Record<StepId, StepState> {
  return Object.fromEntries(pipelineView(status).steps.map((step) => [step.id, step.state])) as Record<StepId, StepState>;
}

describe('pipelineView: every row of the chapter 16 table', () => {
  it('INITIALIZED and UPLOADING: only the upload step is in progress', () => {
    for (const uploadState of ['INITIALIZED', 'UPLOADING'] as const) {
      expect(states({ ...BASE, uploadState })).toEqual({
        upload: 'active',
        validation: 'waiting',
        classification: 'waiting',
        storage: 'waiting',
        quarantine: 'waiting',
      });
    }
  });

  it('STAGED: the upload is done and processing has not started', () => {
    expect(states(BASE)).toMatchObject({ upload: 'done', validation: 'waiting' });
  });

  it('VALIDATING highlights validation', () => {
    expect(states({ ...BASE, jobState: 'VALIDATING' })).toMatchObject({ validation: 'active', classification: 'waiting' });
  });

  it('CLASSIFYING highlights the tier decision without a tier', () => {
    const view = pipelineView({ ...BASE, jobState: 'CLASSIFYING' });
    expect(states({ ...BASE, jobState: 'CLASSIFYING' })).toMatchObject({ validation: 'done', classification: 'active' });
    expect(view.steps.map((step) => step.detail).join(' ')).not.toMatch(/HOT|WARM|COLD|%/);
  });

  it('STORING shows verified retention in progress', () => {
    expect(states({ ...BASE, jobState: 'STORING' })).toMatchObject({
      classification: 'done',
      storage: 'active',
      quarantine: 'skipped',
    });
  });

  it('QUARANTINING shows the invalid-content branch and never a classification', () => {
    const view = pipelineView({ ...BASE, jobState: 'QUARANTINING' });
    expect(view.quarantineBranch).toBe(true);
    expect(states({ ...BASE, jobState: 'QUARANTINING' })).toMatchObject({
      validation: 'done',
      classification: 'skipped',
      storage: 'skipped',
      quarantine: 'active',
    });
  });

  it('COMPLETED / STORED shows the tier the server reports', () => {
    const view = pipelineView({ ...BASE, jobState: 'COMPLETED', disposition: 'STORED', storageTier: 'WARM' });
    expect(view.steps.find((step) => step.id === 'storage')).toMatchObject({ state: 'done', detail: 'Stored in WARM, verified' });
    expect(view.quarantineBranch).toBe(false);
  });

  it('COMPLETED / QUARANTINED shows quarantine retention, and EXPIRED its end', () => {
    const quarantined = pipelineView({ ...BASE, jobState: 'COMPLETED', disposition: 'QUARANTINED' });
    expect(quarantined.steps.find((step) => step.id === 'quarantine')?.detail).toBe('Kept in quarantine for seven days');
    expect(quarantined.steps.find((step) => step.id === 'classification')?.state).toBe('skipped');
    const expired = pipelineView({ ...BASE, jobState: 'COMPLETED', disposition: 'EXPIRED' });
    expect(expired.steps.find((step) => step.id === 'quarantine')?.detail).toMatch(/removed/);
  });

  it('FAILED and RECOVERY_REQUIRED need attention, without blaming a step the server did not name', () => {
    expect(states({ ...BASE, jobState: 'FAILED' })).toMatchObject({
      upload: 'done',
      validation: 'attention',
      classification: 'waiting',
      storage: 'waiting',
    });
    expect(states({ ...BASE, uploadState: 'RECOVERY_REQUIRED' })).toMatchObject({ upload: 'attention', validation: 'waiting' });
  });

  it('no status yet: nothing is shown as in progress', () => {
    expect(Object.values(states(null))).not.toContain('active');
  });
});
