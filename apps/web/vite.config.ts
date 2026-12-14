import { defineConfig } from 'vitest/config';
import react from '@vitejs/plugin-react';

// Em desenvolvimento o Vite faz proxy de /api para o BFF (ADR-0013). O login volta para o BFF
// (callback em localhost:3000), então o fluxo completo se testa no build servido pelo BFF.
export default defineConfig({
  plugins: [react()],
  server: { proxy: { '/api': 'http://localhost:3000' } },
  test: { environment: 'jsdom' },
});
