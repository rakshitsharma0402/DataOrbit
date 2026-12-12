import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';

const root = document.getElementById('root');
if (!root) {
  throw new Error('Missing #root element in index.html');
}

/**
 * Two applications share the page while V2 is built (ADR-0014): the V1 screens under /v1, which
 * call /api/v1 as before, and the v2 web application everywhere else. Each loads only its own
 * styles. V1 screens are removed in M6 once their flows move to /api/v2.
 */
async function start(element: HTMLElement) {
  if (window.location.pathname === '/v1' || window.location.pathname.startsWith('/v1/')) {
    const [{ App }] = await Promise.all([import('./App.tsx'), import('./index.css')]);
    createRoot(element).render(
      <StrictMode>
        <App />
      </StrictMode>,
    );
    return;
  }
  const [{ V2App }] = await Promise.all([import('./v2/V2App.tsx'), import('./v2/styles.css')]);
  createRoot(element).render(
    <StrictMode>
      <V2App />
    </StrictMode>,
  );
}

void start(root);
