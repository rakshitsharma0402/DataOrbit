import { fireEvent, render, screen, within } from '@testing-library/react';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';

import type { StatusResponse } from '../../types/api.ts';
import { PipelineGraph } from './PipelineGraph.tsx';

const originalResizeObserver = globalThis.ResizeObserver;

beforeAll(() => {
  // jsdom has no layout; React Flow only needs these to exist.
  globalThis.ResizeObserver = class {
    observe(): void {}
    unobserve(): void {}
    disconnect(): void {}
  };
});

afterAll(() => {
  globalThis.ResizeObserver = originalResizeObserver;
});

const STORED: StatusResponse = {
  datasetId: 'd',
  uploadState: 'STAGED',
  disposition: 'STORED',
  jobId: 'j',
  jobState: 'COMPLETED',
  storageTier: 'HOT',
  currentStep: 'Processing completed',
  lastError: null,
  cleanupPending: false,
};

describe('PipelineGraph', () => {
  it('lists every step with its state as text next to the diagram', () => {
    render(<PipelineGraph status={STORED} />);

    const steps = within(screen.getByRole('list', { name: 'Processing steps' })).getAllByRole('button');
    expect(steps.map((step) => step.textContent)).toEqual([
      'Upload: done',
      'Validation: done',
      'Classification: done',
      'Storage: done',
      'Quarantine: not used',
    ]);
  });

  it('opens a step’s details from the keyboard-accessible list', () => {
    render(<PipelineGraph status={STORED} />);

    fireEvent.click(screen.getByRole('button', { name: 'Storage: done' }));

    const details = screen.getByRole('region', { name: 'Storage details' });
    expect(details).toHaveTextContent('Stored in HOT, verified');
    expect(screen.getByRole('button', { name: 'Storage: done' })).toHaveAttribute('aria-pressed', 'true');
  });

  it('renders the fixed React Flow diagram with the five steps', () => {
    const { container } = render(<PipelineGraph status={STORED} />);

    expect(container.querySelector('.react-flow')).not.toBeNull();
    expect(container.querySelectorAll('.react-flow__node')).toHaveLength(5);
  });
});
