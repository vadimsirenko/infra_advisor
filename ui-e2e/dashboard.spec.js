const { test, expect } = require('@playwright/test');
const { mockUiApi } = require('./mock-ui-api');

test('UI: дашборд открывается и показывает статистику', async ({ page }) => {
  await mockUiApi(page);

  await page.goto('/');

  await expect(page).toHaveTitle(/InfraAdvisor/);
  await expect(page.locator('.layout')).toBeVisible();
  await expect(page.locator('.logo-text')).toHaveText('Infra');
  await expect(page.locator('.logo-tag')).toHaveText('Advisor');

  await expect(page.getByText('Центр управления метриками')).toBeVisible();

  await expect(page.locator('.stat-card', { hasText: 'Сервисов' }).locator('.stat-val')).toHaveText('2');
  await expect(page.locator('.stat-card', { hasText: 'Метрик в каталоге' }).locator('.stat-val')).toHaveText('7');
  await expect(page.locator('.stat-card', { hasText: 'Активных правил' }).locator('.stat-val')).toHaveText('3');
});

test('UI: конфигурация → "Каталог метрик" показывает непустой список', async ({ page }) => {
  await mockUiApi(page);

  await page.goto('/#/config');

  await expect(page.getByRole('heading', { name: 'Конфигурация' })).toBeVisible();

  await page.getByRole('button', { name: 'Каталог метрик' }).click();

  await expect(page.locator('.code-badge', { hasText: 'CPU_USAGE' })).toBeVisible();
});
