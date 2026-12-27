import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import path from 'node:path';

// SERVER_PORT is the variable the backend reads its own port from.
const backendUrl = `http://localhost:${process.env.SERVER_PORT ?? '8080'}`;

// https://vitejs.dev/config/
export default defineConfig({
  plugins: [react()],
  resolve: {
    alias: {
      '@': path.resolve(__dirname, './src'),
    },
  },
  build: {
    // The CSP allows fonts only from our own files (font-src 'self'), so never
    // embed a small font into the CSS as a data: URL.
    assetsInlineLimit: (file) => (/\.(woff2?|ttf|otf)$/.test(file) ? false : undefined),
  },
  server: {
    port: 5173,
    // Lets the dev server be opened through VS Code Port Forwarding.
    allowedHosts: ['.devtunnels.ms'],
    proxy: {
      '/api': {
        target: backendUrl,
        changeOrigin: true,
      },
      '/ws': {
        target: backendUrl,
        changeOrigin: true,
        ws: true,
      },
    },
  },
});
