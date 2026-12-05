import { act, fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';

import { FakeXhr } from '../test/fakeXhr.ts';
import { UploadPanel } from './UploadPanel.tsx';

const ID = '6e0c9db2-39f9-4acd-86d6-3ce521c29af0';

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}

function setup() {
  const xhr = new FakeXhr();
  const onDataset = vi.fn();
  const onStaged = vi.fn();
  render(<UploadPanel onDataset={onDataset} onStaged={onStaged} createRequest={() => xhr.asXhr()} />);
  const file = new File(['id,name\n1,Ada\n'], 'sales.csv', { type: 'text/csv' });
  fireEvent.change(screen.getByLabelText('CSV file'), { target: { files: [file] } });
  return { xhr, onDataset, onStaged, file };
}

describe('UploadPanel', () => {
  it('initializes, shows measured transfer progress and reports staged only after the server answers', async () => {
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockResolvedValue(json(201, { datasetId: ID }));
    const { xhr, onDataset, onStaged, file } = setup();

    fireEvent.click(screen.getByRole('button', { name: 'Upload' }));

    expect(await screen.findByText('Starting the transfer…')).toBeInTheDocument();
    expect(onDataset).toHaveBeenCalledWith(ID);
    expect(fetchMock).toHaveBeenCalledWith(
      'http://127.0.0.1:8080/api/v1/uploads/initialize',
      expect.objectContaining({ body: JSON.stringify({ originalFilename: 'sales.csv', declaredSizeBytes: file.size }) }),
    );

    act(() => {
      xhr.progress(7, 14);
    });
    expect(screen.getByRole('progressbar', { name: 'Upload transfer progress' })).toHaveAttribute('value', '50');
    expect(screen.getByText(/Sent 7 B of 14 B \(50%\)/)).toBeInTheDocument();

    act(() => {
      xhr.progress(14, 14);
    });
    expect(screen.getByText(/Waiting for the server to verify and record the file/)).toBeInTheDocument();
    expect(onStaged).not.toHaveBeenCalled();

    const staged = { datasetId: ID, safeFilename: 'sales.csv', sizeBytes: 14, sha256Checksum: 'cd'.repeat(32) };
    act(() => {
      xhr.respond(200, staged);
    });

    expect(await screen.findByText(/It is ready to process/)).toBeInTheDocument();
    expect(onStaged).toHaveBeenCalledWith(staged);
  });

  it('shows a refused upload with the server message', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(json(201, { datasetId: ID }));
    const { xhr, onStaged } = setup();

    fireEvent.click(screen.getByRole('button', { name: 'Upload' }));
    await screen.findByText('Starting the transfer…');
    act(() => {
      xhr.respond(413, { code: 'UPLOAD_TOO_LARGE', message: 'The file is larger than the upload limit.', datasetId: ID });
    });

    expect(await screen.findByRole('alert')).toHaveTextContent('The file is larger than the upload limit.');
    expect(onStaged).not.toHaveBeenCalled();
  });

  it('can cancel a transfer in flight', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(json(201, { datasetId: ID }));
    const { xhr } = setup();

    fireEvent.click(screen.getByRole('button', { name: 'Upload' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Cancel upload' }));

    expect(xhr.aborted).toBe(true);
    expect(await screen.findByRole('alert')).toHaveTextContent('The upload was cancelled.');
  });

  it('reports a lost upload response as unknown, not as failed processing', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(json(201, { datasetId: ID }));
    const { xhr } = setup();

    fireEvent.click(screen.getByRole('button', { name: 'Upload' }));
    await screen.findByText('Starting the transfer…');
    act(() => {
      xhr.fail();
    });

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'The backend did not answer, so the result is unknown. Check the dataset status for what the server recorded.',
    );
  });
});
