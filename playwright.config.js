// Playwright config (JS, без TypeScript), чтобы не тянуть лишние зависимости.
// Цель: проверить, что статический UI открывается и не падает на базовых запросах к API.

const { defineConfig, devices } = require('@playwright/test');

/**
 * В удалённом CI Edge обычно недоступен — используем Chromium.
 * Не опираемся на общий `CI=true`: он встречается и локально и заставляет тянуть Chromium без установки.
 */
const inRemoteCi =
    process.env.GITHUB_ACTIONS === 'true' || process.env.GITLAB_CI === 'true';

module.exports = defineConfig({
  testDir: './ui-e2e',
  testIgnore: /.*\.live\.spec\.js/,
  timeout: 60_000,
  expect: {
    timeout: 10_000,
  },
  fullyParallel: true,
  reporter: [['list'], ['html', { open: 'never' }]],
  use: {
    baseURL: 'http://127.0.0.1:4173',
    trace: 'retain-on-failure',
  },
  projects: inRemoteCi
    ? [
        {
          name: 'chromium',
          use: { ...devices['Desktop Chrome'] },
        },
      ]
    : [
        {
          name: 'edge',
          use: {
            ...devices['Desktop Edge'],
            channel: 'msedge',
          },
        },
      ],
  webServer: {
    // Важно: корнем должен быть docker/ui/static, чтобы пути вида /app.js работали как в Docker/nginx.
    command: 'npx http-server docker/ui/static -p 4173 -c-1 --silent',
    url: 'http://127.0.0.1:4173',
    reuseExistingServer: !inRemoteCi,
    timeout: 30_000,
  },
});

