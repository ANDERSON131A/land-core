import { defineConfig } from 'vite';
import preact from '@preact/preset-vite';

// Build output is committed so `sh tools/verify.sh` and offline runs never need Node.
export default defineConfig({
  plugins: [preact()],
  build: { outDir: '../src/main/resources/webapp', emptyOutDir: true, sourcemap: true },
  server: { proxy: { '/api': 'http://127.0.0.1:8080' } },
});
