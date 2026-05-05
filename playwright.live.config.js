const { defineConfig, devices } = require('@playwright/test');

module.exports = defineConfig({
  testDir: './ui-e2e',
  testMatch: /.*\.live\.spec\.js/,
  timeout: 90_000,
  expect: {
    timeout: 15_000,
  },
  fullyParallel: false,
  reporter: [['list'], ['html', { open: 'never' }]],
  use: {
    // UI из docker-compose.dev.yml
    baseURL: 'http://127.0.0.1:4200',
    trace: 'retain-on-failure',
  },
  projects: [
    {
      name: 'edge',
      use: {
        ...devices['Desktop Edge'],
        channel: 'msedge',
      },
    },
  ],
});

