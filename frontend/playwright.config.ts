import { defineConfig, devices } from '@playwright/test';

/**
 * Playwright drives the multiplayer tests, which Cypress cannot: they need several
 * browsers signed in as different accounts at the same table, at the same time.
 *
 * The app and backend are expected to already be running. `npm run dev` from the repo
 * root starts both; the frontend dev server proxies /api to the backend, so one base
 * URL covers both.
 */
const BASE_URL = process.env['E2E_BASE_URL'] ?? 'http://localhost:4200';

export default defineConfig({
  testDir: './e2e',
  // Seats fill, hands deal on a timer and cards arrive over a WebSocket, so the default
  // 30s cap is too tight for a whole hand.
  timeout: 120_000,
  expect: { timeout: 20_000 },

  // These tests share one backend and take real seats at real tables; running them at
  // once would have them joining each other's games.
  fullyParallel: false,
  workers: 1,

  forbidOnly: !!process.env['CI'],
  retries: process.env['CI'] ? 1 : 0,
  reporter: process.env['CI'] ? [['list'], ['html', { open: 'never' }]] : [['list']],

  use: {
    baseURL: BASE_URL,
    // The app marks its test hooks with data-cy, as the Cypress suite does.
    testIdAttribute: 'data-cy',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
    video: 'retain-on-failure',
  },

  projects: [
    {
      name: 'chromium',
      use: { ...devices['Desktop Chrome'] },
    },
  ],
});
