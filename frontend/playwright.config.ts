import { defineConfig, devices } from '@playwright/test';

export default defineConfig({
  testDir: './e2e',
  testMatch: /controlled\.spec\.ts/,
  outputDir: '../.local/full-product-e2e/browser-artifacts',
  reporter: [['./e2e/safe-reporter.ts']],
  fullyParallel: true,
  forbidOnly: !!process.env.CI,
  retries: 0,
  workers: process.platform === 'win32' ? 1 : 2,
  timeout: 30_000,
  expect: { timeout: 8000 },
  use: {
    baseURL: 'http://127.0.0.1:5174',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
    video: 'off',
  },
  webServer: {
    command: 'node node_modules/vite/bin/vite.js --host 127.0.0.1 --port 5174 --strictPort',
    url: 'http://127.0.0.1:5174',
    reuseExistingServer: false,
    env: { VITE_STRIPE_PUBLISHABLE_KEY: 'pk_test_SYNTHETICBROWSERFIXTURE' },
  },
  projects: [
    {
      name: 'chromium-desktop',
      use: { ...devices['Desktop Chrome'], viewport: { width: 1440, height: 1000 } },
    },
    {
      name: 'chromium-mobile',
      use: {
        browserName: 'chromium',
        viewport: { width: 375, height: 812 },
        isMobile: true,
        hasTouch: true,
      },
    },
    {
      name: 'chromium-tablet',
      use: { browserName: 'chromium', viewport: { width: 768, height: 1024 } },
    },
    { name: 'firefox-desktop', use: { ...devices['Desktop Firefox'] } },
    // Windows WebKit native number-input keys contend for focus across parallel windows.
    { name: 'webkit-desktop', workers: 1, use: { ...devices['Desktop Safari'] } },
  ],
});
