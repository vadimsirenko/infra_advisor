const { test, expect } = require('@playwright/test');
const { mockUiApi, mockCollectorsApi } = require('./mock-ui-api');

function rejectNativeDialog(page) {
  page.on('dialog', (dialog) => {
    throw new Error(`Не ожидался нативный диалог: ${dialog.type()} — ${dialog.message()}`);
  });
}

test.describe('Модалки: клавиатура, фон, alert', () => {
  test('подтверждение «Собрать все» закрывается по Escape', async ({ page }) => {
    rejectNativeDialog(page);
    await mockUiApi(page);
    await mockCollectorsApi(page);
    await page.goto('/#/collectors');
    await expect(page.getByRole('heading', { name: 'Журнал запусков коллекторов' })).toBeVisible();

    await page.getByRole('button', { name: 'Запуск…' }).click();
    await page.getByRole('button', { name: 'Собрать все' }).click();
    await expect(page.locator('#app-confirm-title')).toHaveText('Собрать все задачи');

    await page.keyboard.press('Escape');
    await expect(page.locator('#app-confirm-title')).toBeHidden();
    await expect(page.getByRole('heading', { name: 'Запуск сбора' })).toBeVisible();
  });

  test('подтверждение «Собрать все» закрывается по клику по затемнению', async ({ page }) => {
    rejectNativeDialog(page);
    await mockUiApi(page);
    await mockCollectorsApi(page);
    await page.goto('/#/collectors');
    await page.getByRole('button', { name: 'Запуск…' }).click();
    await page.getByRole('button', { name: 'Собрать все' }).click();
    await expect(page.locator('#app-confirm-title')).toBeVisible();

    const backdrop = page.locator('[role="dialog"]').filter({ has: page.locator('#app-confirm-title') });
    await backdrop.click({ position: { x: 6, y: 6 } });

    await expect(page.locator('#app-confirm-title')).toBeHidden();
  });

  test('appNotifyAlert: текст, Escape, возврат фокуса на кнопку-жертву', async ({ page }) => {
    rejectNativeDialog(page);
    await mockUiApi(page);
    await mockCollectorsApi(page);
    await page.goto('/#/collectors');
    await page.waitForFunction(() => typeof window.Alpine !== 'undefined');

    const opener = page.getByRole('button', { name: 'Запуск…' });
    await opener.focus();
    await page.evaluate(() => {
      Alpine.store('appNotify').openAlertModal('Сообщение E2E', 'Многострочный\nтекст');
    });

    await expect(page.locator('#app-notify-alert-title')).toHaveText('Сообщение E2E');
    await expect(page.locator('.app-notify-alert-body')).toContainText('Многострочный');

    await page.keyboard.press('Escape');
    await expect(page.locator('#app-notify-alert-title')).toBeHidden();
    await expect(opener).toBeFocused();
  });

  test('appNotifyAlert закрывается по клику по затемнению и возвращает фокус', async ({ page }) => {
    rejectNativeDialog(page);
    await mockUiApi(page);
    await page.goto('/');
    await page.waitForFunction(() => typeof window.Alpine !== 'undefined');

    const firstNav = page.getByRole('button', { name: 'Дашборд' });
    await firstNav.focus();
    await page.evaluate(() => {
      Alpine.store('appNotify').openAlertModal('Заголовок', 'Тело');
    });

    const backdrop = page.locator('[role="dialog"]').filter({ has: page.locator('#app-notify-alert-title') });
    await backdrop.click({ position: { x: 8, y: 8 } });

    await expect(page.locator('#app-notify-alert-title')).toBeHidden();
    await expect(firstNav).toBeFocused();
  });
});
