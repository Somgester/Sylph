import { defineConfig } from 'vite';

export default defineConfig({
  base: './',
  build: { license: { fileName: 'THIRD-PARTY-LICENSES.md' } },
  server: {
    host: '0.0.0.0',
    allowedHosts: true,
  },
});
