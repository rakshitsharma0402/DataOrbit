import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';

import { ApiError } from '../api/client.ts';
import type { ExecuteResponse, StatusResponse } from '../types/api.ts';
import { ProcessingActions } from './ProcessingActions.tsx';

const ID = '6e0c9db2-39f9-4acd-86d6-3ce521c29af0';
const STAGED: StatusResponse = {
  datasetId: ID,
  uploadState: 'STAGED',
  disposition: 'NONE',
  jobId: null,
  jobState: null,
  storageTier: null,
  currentStep: 'Ready to process',
  lastError: null,
  cleanupPending: false,
};
const FAILED: StatusResponse = { ...STAGED, jobId: 'j1', jobState: 'FAILED', currentStep: 'Processing failed' };

describe('ProcessingActions', () => {
  it('offers Execute for a staged dataset and reports the job state the server answered', async () => {
    const execute = vi.fn<(id: string) => Promise<ExecuteResponse>>().mockResolvedValue({ jobId: 'j1', datasetId: ID, state: 'COMPLETED' });
    const onSettled = vi.fn();
    render(<ProcessingActions datasetId={ID} status={STAGED} onSettled={onSettled} execute={execute} />);

    fireEvent.click(screen.getByRole('button', { name: 'Process file' }));

    expect(screen.getByRole('button', { name: 'Process file' })).toBeDisabled();
    expect(await screen.findByText('COMPLETED')).toBeInTheDocument();
    expect(execute).toHaveBeenCalledWith(ID);
    expect(onSettled).toHaveBeenCalledTimes(1);
    expect(screen.queryByRole('progressbar')).not.toBeInTheDocument();
  });

  it('treats a lost Execute response as unknown and reads Status, without retrying', async () => {
    const execute = vi.fn<(id: string) => Promise<ExecuteResponse>>().mockRejectedValue(new TypeError('Failed to fetch'));
    const onSettled = vi.fn();
    render(<ProcessingActions datasetId={ID} status={STAGED} onSettled={onSettled} execute={execute} />);

    fireEvent.click(screen.getByRole('button', { name: 'Process file' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('The response was lost, so the result is unknown here.');
    expect(screen.getByRole('alert')).not.toHaveTextContent(/failed/i);
    expect(onSettled).toHaveBeenCalledTimes(1);
    expect(execute).toHaveBeenCalledTimes(1);
  });

  it('shows a 409 with the server message and reads Status', async () => {
    const execute = vi
      .fn<(id: string) => Promise<ExecuteResponse>>()
      .mockRejectedValue(new ApiError(409, 'The dataset cannot be processed now.', 'PROCESSING_CONFLICT'));
    const onSettled = vi.fn();
    render(<ProcessingActions datasetId={ID} status={STAGED} onSettled={onSettled} execute={execute} />);

    fireEvent.click(screen.getByRole('button', { name: 'Process file' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('The dataset cannot be processed now.');
    expect(onSettled).toHaveBeenCalledTimes(1);
  });

  it('offers retry only after a failed job', () => {
    const retry = vi.fn<(id: string) => Promise<ExecuteResponse>>().mockResolvedValue({ jobId: 'j2', datasetId: ID, state: 'COMPLETED' });
    const { rerender } = render(<ProcessingActions datasetId={ID} status={FAILED} onSettled={vi.fn()} retry={retry} />);

    expect(screen.queryByRole('button', { name: 'Process file' })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Retry processing' }));
    expect(retry).toHaveBeenCalledWith(ID);

    rerender(
      <ProcessingActions
        key="other"
        datasetId={ID}
        status={{ ...FAILED, jobState: 'COMPLETED', disposition: 'STORED' }}
        onSettled={vi.fn()}
      />,
    );
    expect(screen.queryByRole('button')).not.toBeInTheDocument();
  });
});
