const { test, expect } = require('@playwright/test');
const fs = require('node:fs');

function json(headers, body) {
  return {
    status: 200,
    headers: {
      'content-type': 'application/json; charset=utf-8',
      ...headers,
    },
    body: JSON.stringify(body),
  };
}

function js(body) {
  return {
    status: 200,
    headers: {
      'content-type': 'application/javascript; charset=utf-8',
    },
    body,
  };
}

async function mockUiApi(page) {
  // В проекте UI зависит от Alpine.js, который в index.html грузится так:
  // 1) /vendor/alpine.min.js (локально, в docker build)
  // 2) fallback CDN (если локального файла нет)
  //
  // В корпоративной сети CDN часто недоступен, а в репозиторий vendor мы не коммитим.
  // Поэтому в тесте подсовываем Alpine из node_modules.
  const alpineCdnPath = require.resolve('alpinejs/dist/cdn.min.js');
  const alpineCdn = fs.readFileSync(alpineCdnPath, 'utf8');
  await page.route('**/vendor/alpine.min.js', (route) => route.fulfill(js(alpineCdn)));

  // UI сначала делает «пробу» /dict/infra-types, чтобы понять префикс /api или нет.
  await page.route('**/dict/infra-types', (route) => {
    route.fulfill(
      json({}, [
        { code: 'okd_container', name: 'OKD контейнер', description: '', default_handler_type: 'prometheus' },
        { code: 'vm', name: 'VM', description: '', default_handler_type: 'prometheus' },
      ]),
    );
  });

  // Дашборд грузит справочники и считает статистику по длине массивов.
  await page.route('**/ui-config', (route) => route.fulfill(json({}, {})));
  await page.route('**/product/', (route) => route.fulfill(json({}, [{ id: 1, code: 'SNP', name: 'SNP' }])));
  await page.route('**/environment/', (route) => route.fulfill(json({}, [{ id: 10, code: 'dev', name: 'dev' }])));
  await page.route('**/service/', (route) =>
    route.fulfill(
      json({}, [
        { id: 100, code: 'bff', name: 'BFF', infra_type: 'okd_container' },
        { id: 101, code: 'api', name: 'API', infra_type: 'okd_container' },
      ]),
    ),
  );
  await page.route('**/recommendation-rules/', (route) =>
    route.fulfill(
      json({}, [
        { id: 1, name: 'Rule 1', infra_type: 'okd_container', result_status: 'overload', formula: 'X>0', description: '', priority: 10, enabled: true },
        { id: 2, name: 'Rule 2', infra_type: 'vm', result_status: 'ok', formula: 'Y>=0', description: '', priority: 20, enabled: true },
        { id: 3, name: 'Rule 3', infra_type: 'vm', result_status: 'ok', formula: 'Z>=0', description: '', priority: 30, enabled: true },
      ]),
    ),
  );
  await page.route('**/okd/', (route) => route.fulfill(json({}, [{ id: 200, name: 'okd-dev' }])));
  await page.route('**/virtual-machine/', (route) => route.fulfill(json({}, [{ id: 300, host_name: 'vm-1' }])));
  await page.route('**/metric-catalog/**', (route) =>
    route.fulfill(
      json(
        {},
        [
          {
            id: 1,
            code: 'CPU_USAGE',
            name: 'CPU usage',
            infra_type: 'okd_container',
            unit: 'cores',
            aggregation: 'max',
            handler_type: 'prometheus',
            description: '',
            metric_coeff: 1,
          },
          {
            id: 2,
            code: 'RAM_USAGE',
            name: 'RAM usage',
            infra_type: 'okd_container',
            unit: 'bytes',
            aggregation: 'avg',
            handler_type: 'prometheus',
            description: '',
            metric_coeff: 1024 * 1024,
          },
          {
            id: 3,
            code: 'DISK_USAGE',
            name: 'Disk usage',
            infra_type: 'vm',
            unit: 'bytes',
            aggregation: 'max',
            handler_type: 'prometheus',
            description: '',
            metric_coeff: 1,
          },
          // ещё 4 метрики, чтобы счётчик на дашборде был 7
          ...new Array(4).fill(0).map((_, i) => ({
            id: 4 + i,
            code: 'M' + (4 + i),
            name: 'Metric ' + (4 + i),
            infra_type: 'okd_container',
            unit: '',
            aggregation: 'max',
            handler_type: 'prometheus',
            description: '',
            metric_coeff: 1,
          })),
        ],
      ),
    ),
  );

  // Для вкладки "Конфигурация": справочники и product-env-config.
  await page.route('**/dict/handler-types', (route) => route.fulfill(json({}, [{ value: 'prometheus' }])));
  await page.route('**/dict/aggregation-policies', (route) =>
    route.fulfill(json({}, [{ value: 'max' }, { value: 'min' }, { value: 'avg' }, { value: 'last' }])),
  );
  await page.route('**/product-env-config/**', (route) => route.fulfill(json({}, [])));
}

test('UI: дашборд открывается и показывает статистику', async ({ page }) => {
  await mockUiApi(page);

  await page.goto('/');

  await expect(page).toHaveTitle(/InfraAdvisor/);
  await expect(page.locator('.layout')).toBeVisible();
  await expect(page.locator('.logo-text')).toHaveText('Infra');
  await expect(page.locator('.logo-tag')).toHaveText('Advisor');

  await expect(page.getByText('Центр управления метриками')).toBeVisible();

  // Ключевой “живой” признак: статистика на карточках считается из ответов API.
  await expect(page.locator('.stat-card', { hasText: 'Сервисов' }).locator('.stat-val')).toHaveText('2');
  await expect(page.locator('.stat-card', { hasText: 'Метрик в каталоге' }).locator('.stat-val')).toHaveText('7');
  await expect(page.locator('.stat-card', { hasText: 'Активных правил' }).locator('.stat-val')).toHaveText('3');
});

test('UI: конфигурация → "Каталог метрик" показывает непустой список', async ({ page }) => {
  await mockUiApi(page);

  await page.goto('/#/config');

  await expect(page.getByRole('heading', { name: 'Конфигурация' })).toBeVisible();

  await page.getByRole('button', { name: 'Каталог метрик' }).click();

  // Проверяем, что отрисовалась хотя бы одна строка каталога.
  await expect(page.locator('.code-badge', { hasText: 'CPU_USAGE' })).toBeVisible();
});

