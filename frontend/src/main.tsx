import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { V2App } from './v2/V2App.tsx';
import './v2/styles.css';

const root = document.getElementById('root');
if (!root) {
  throw new Error('Missing #root element in index.html');
}

createRoot(root).render(
  <StrictMode>
    <V2App />
  </StrictMode>,
);
