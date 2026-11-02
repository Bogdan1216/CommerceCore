import { defineConfig } from 'vitest/config';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';
import { loadEnv } from 'vite';

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, '.', 'VITE_');
  if (Object.keys(env).some((name) => name !== 'VITE_STRIPE_PUBLISHABLE_KEY')) {
    throw new Error(
      'Only the documented public Stripe test publishable key is allowed in VITE_ configuration.',
    );
  }
  if (
    env.VITE_STRIPE_PUBLISHABLE_KEY &&
    !/^pk_test_[A-Za-z0-9]+$/.test(env.VITE_STRIPE_PUBLISHABLE_KEY)
  ) {
    throw new Error(
      'Frontend Stripe configuration requires a test publishable key; confidential and live keys are forbidden.',
    );
  }
  return {
    plugins: [react(), tailwindcss()],
    server: {
      host: '127.0.0.1',
      port: 5173,
      strictPort: true,
      forwardConsole: false,
      proxy: { '^/api/v1(?:/|\\?|$)': { target: 'http://127.0.0.1:8087', changeOrigin: false } },
      fs: {
        deny: ['**/.env', '**/.env.*', '**/.git/**', '**/.local/**', '**/*.{pem,key,p12,pfx}'],
      },
    },
    test: {
      include: ['src/test/**/*.test.{ts,tsx}'],
      environment: 'jsdom',
      setupFiles: ['./src/test/setup.ts'],
      restoreMocks: true,
    },
  };
});
