/// <reference types="vitest/config" />
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

// Dev and preview servers listen only on the loopback address (handbook chapter 17), on a fixed
// port: the backend allows exactly one browser origin (dataorbit.frontend-origin), so the page must
// always be served from http://127.0.0.1:5173. strictPort fails instead of silently moving ports.
const loopback = { host: '127.0.0.1', port: 5173, strictPort: true } as const;

// The v2 web application calls /api/v2 on its own origin, so the session cookie (SameSite=Strict,
// Path=/api) and the CSRF header need no cross-origin requests. In development the Vite server
// forwards /api/v2, including the /api/v2/ws WebSocket, to the backend, keeping the browser's Origin
// header so the backend's origin check still applies. V1 screens keep calling the backend directly.
const proxy = { '/api/v2': { target: 'http://127.0.0.1:8080', ws: true } };

export default defineConfig({
  plugins: [react()],
  // The committed OpenAPI document is read by the API type check (src/v2/api/types.test.ts).
  server: { ...loopback, proxy, fs: { allow: ['.', '../docs/api'] } },
  preview: { ...loopback, proxy },
  test: {
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.ts'],
    restoreMocks: true,
  },
});
