import { render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';

import { App } from './App.tsx';

describe('App', () => {
  it('composes the backend check and the upload panel', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response(JSON.stringify({ name: 'DataOrbit', version: '0.1.0-SNAPSHOT' }), { status: 200 }),
    );

    render(<App />);

    expect(screen.getByRole('heading', { name: 'DataOrbit', level: 1 })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Upload a CSV file' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Upload' })).toBeDisabled();
    expect(await screen.findByText('0.1.0-SNAPSHOT')).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Processing' })).not.toBeInTheDocument();
  });
});
