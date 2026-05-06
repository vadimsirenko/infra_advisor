const { test, expect } = require('@playwright/test');
const { mockUiApi, mockCollectorsApi } = require('./mock-ui-api');

test('UI: журнал сбора — «Собрать все» открывает приложение-подтверждение, не window.confirm', async ({
  page,
}) => {
  page.on('dialog', (dialog) => {
    throw new Error(`Не ожидался нативный диалог: ${dialog.type()} — ${dialog.message()}`);
  });

  await mockUiApi(page);
  await mockCollectorsApi(page);

  await page.goto('/#/collectors');

  await expect(page.getByRole('heading', { name: 'Журнал запусков коллекторов' })).toBeVisible();

  await page.getByRole('button', { name: 'Запуск…' }).click();
  await expect(page.getByRole('heading', { name: 'Запуск сбора' })).toBeVisible();

  await page.getByRole('button', { name: 'Собрать все' }).click();

  await expect(page.locator('#app-confirm-title')).toHaveText('Собрать все задачи');
  await expect(page.getByRole('button', { name: 'Запустить' }).last()).toBeVisible();

  await page.getByRole('button', { name: 'Отмена' }).last().click();

  await expect(page.getByRole('heading', { name: 'Запуск сбора' })).toBeVisible();
});
