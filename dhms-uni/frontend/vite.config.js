import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// Vite dev server runs on 5173 on every node.
// /api/* requests are proxied to the local Spring Boot backend on 8080 so
// the browser never sees a cross-origin call in dev. For production-like
// builds, set VITE_API_BASE in .env so api.js prepends the absolute URL.
export default defineConfig({
  plugins: [react()],
  server: {
    host: true,
    port: 5173,
    strictPort: true,
    proxy: {
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: false,
      },
    },
  },
  preview: {
    port: 5173,
  },
});
