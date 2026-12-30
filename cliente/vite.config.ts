import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

export default defineConfig({
  plugins: [react()],
  clearScreen: false,
  server: {
    port: 1420,
    strictPort: true,
    // Os testes lêem a referência de paridade, que fica do lado do servidor.
    fs: { allow: ['.', '../servidor/src/test/resources/paridade'] },
  },
  test: { environment: 'jsdom', setupFiles: './src/preparar-testes.ts' },
});
