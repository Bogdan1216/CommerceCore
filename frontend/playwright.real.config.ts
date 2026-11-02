import { defineConfig } from '@playwright/test';
import { randomUUID } from 'node:crypto';
process.env.E2E_RUN_ID ??= randomUUID().replaceAll('-', '');

// Pinned Playwright's failure context can include typed credentials; disable it for real auth.
process.env.PLAYWRIGHT_NO_COPY_PROMPT = '1';

export default defineConfig({
  testDir: './e2e',
  testMatch: /real\.spec\.ts/,
  outputDir: '../.local/full-product-e2e/real-browser-artifacts',
  reporter: [['./e2e/safe-reporter.ts']],
  fullyParallel: false,
  workers: 1,
  retries: 0,
  timeout: 120_000,
  expect: { timeout: 20_000 },
  use: {
    actionTimeout: 20_000,
    // Stripe localizes field labels and frame titles using the browser locale.
    locale: 'en-US',
    headless: process.env.E2E_STRIPE_HEADED !== 'true',
    baseURL: 'http://127.0.0.1:5175',
    trace: 'off',
    screenshot: 'off',
    video: 'off',
  },
  webServer: {
    command:
      'node node_modules/vite/bin/vite.js --config playwright.vite.config.ts --host 127.0.0.1 --port 5175 --strictPort',
    url: 'http://127.0.0.1:5175',
    reuseExistingServer: false,
  },
  projects: [
    {
      name: 'real-chromium',
      use: { browserName: 'chromium', viewport: { width: 1440, height: 1000 } },
    },
  ],
});
