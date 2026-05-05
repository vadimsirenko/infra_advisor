const { test, expect } = require('@playwright/test');

function attachFailOnPageErrors(page) {
  const errors = [];
  const consoleErrors = [];

  page.on('pageerror', (err) => {
    errors.push(String(err && err.stack ? err.stack : err));
  });
  page.on('console', (msg) => {
    // Важно: не валим на warning/info, но console.error — сигнал поломки UI.
    if (msg.type() === 'error') {
      const t = msg.text() || '';
      // В Edge часто бывает "Failed to load resource: ... 404" (например favicon).
      // Это шум, который не говорит о поломке логики UI, поэтому фильтруем.
      if (!t.startsWith('Failed to load resource:')) {
        consoleErrors.push(t);
      }
    }
  });

  return async () => {
    const all = [
      ...errors.map((e) => `pageerror: ${e}`),
      ...consoleErrors.map((e) => `console.error: ${e}`),
    ];
    expect(all, `На странице есть JS ошибки:\n${all.join('\n\n')}`).toEqual([]);
  };
}

test('UI (live): главная страница открывается и без JS ошибок', async ({ page }) => {
  const assertNoErrors = attachFailOnPageErrors(page);

  await page.goto('/#/');

  // На главной странице есть “герой”-блок с описанием.
  await expect(
    page.getByText('Рекомендации по ресурсам', { exact: false })
  ).toBeVisible();

  await assertNoErrors();
});

test('UI (live): "Ресурсы" открываются и список не пустой', async ({ page }) => {
  const assertNoErrors = attachFailOnPageErrors(page);

  await page.goto('/#/services');
  await expect(page.getByRole('heading', { name: 'Ресурсы' })).toBeVisible();

  // По сиду должны быть хотя бы какие-то строки (продукты/контуры/контейнеры).
  await expect(page.locator('table.data-table tbody tr').first()).toBeVisible();

  await assertNoErrors();
});

test('UI (live): "Активность пользователей (Keycloak)" открывается', async ({ page }) => {
  const assertNoErrors = attachFailOnPageErrors(page);

  await page.goto('/#/keycloak');
  await expect(page.getByRole('heading', { name: 'Активность пользователей (Keycloak)' })).toBeVisible();

  await assertNoErrors();
});

test('UI (live): "Параметры сбора метрик" открываются', async ({ page }) => {
  const assertNoErrors = attachFailOnPageErrors(page);

  await page.goto('/#/templates');
  await expect(page.getByRole('heading', { name: 'Параметры сбора метрик' })).toBeVisible();

  await assertNoErrors();
});

test('UI (live): "Журнал запусков коллекторов" открывается', async ({ page }) => {
  const assertNoErrors = attachFailOnPageErrors(page);

  await page.goto('/#/collectors');
  await expect(page.getByRole('heading', { name: 'Журнал запусков коллекторов' })).toBeVisible();

  await assertNoErrors();
});

test('UI (live): "Проверка запросов" открывается', async ({ page }) => {
  const assertNoErrors = attachFailOnPageErrors(page);

  await page.goto('/#/collector-test');
  await expect(page.getByRole('heading', { name: 'Проверка запросов' })).toBeVisible();

  await assertNoErrors();
});

test('UI (live): конфигурация → "Каталог метрик" содержит сидовую метрику CPU_USAGE', async ({ page }) => {
  const assertNoErrors = attachFailOnPageErrors(page);

  await page.goto('/#/config');

  await expect(page.getByRole('heading', { name: 'Конфигурация' })).toBeVisible();
  await page.getByRole('button', { name: 'Каталог метрик' }).click();

  // В live-режиме dev каталог метрик приходит из Flyway (V2) после старта API.
  await expect(page.locator('.code-badge', { hasText: 'CPU_USAGE' })).toBeVisible();

  await assertNoErrors();
});

