import { defineConfig, devices } from '@playwright/test';

const sitio = process.env.CORTE_SITIO;
export default defineConfig({
  testDir: '.',
  testMatch: '*.spec.js',
  timeout: 60_000,
  fullyParallel: true,
  workers: process.env.CI ? 2 : 3,
  reporter: 'list',
  use: { baseURL: sitio ?? 'http://127.0.0.1:4374/' },
  webServer: sitio ? undefined : { command: 'npx http-server sitio -a 127.0.0.1 -p 4374 -c-1 -s', url: 'http://127.0.0.1:4374/', reuseExistingServer: !process.env.CI },
  projects: [
    { name: 'chrome', use: { ...devices['Desktop Chrome'], channel: process.env.CI ? undefined : 'chrome' } },
    { name: 'firefox', use: devices['Desktop Firefox'] },
    { name: 'iphone', use: devices['iPhone 15'] },
  ],
});
