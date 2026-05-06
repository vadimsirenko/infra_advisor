/**
 * Общие моки REST для статического UI в Playwright (Alpine + справочники).
 */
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
  const alpineCdnPath = require.resolve('alpinejs/dist/cdn.min.js');
  const alpineCdn = fs.readFileSync(alpineCdnPath, 'utf8');
  await page.route('**/vendor/alpine.min.js', (route) => route.fulfill(js(alpineCdn)));

  await page.route('**/dict/infra-types', (route) => {
    route.fulfill(
      json({}, [
        { code: 'okd_container', name: 'OKD контейнер', description: '', default_handler_type: 'prometheus' },
        { code: 'vm', name: 'VM', description: '', default_handler_type: 'prometheus' },
      ]),
    );
  });

  await page.route('**/ui-config', (route) => route.fulfill(json({}, {})));
  await page.route('**/product/', (route) => route.fulfill(json({}, [{ id: 1, code: 'SNP', name: 'SNP' }])));
  await page.route('**/environment/', (route) => route.fulfill(json({}, [{ id: 10, code: 'dev', name: 'dev' }])));
  const servicePayload = json({}, [
    { id: 100, code: 'bff', name: 'BFF', infra_type: 'okd_container', product_id: 1, environment_id: 10 },
    { id: 101, code: 'api', name: 'API', infra_type: 'okd_container', product_id: 1, environment_id: 10 },
  ]);
  await page.route((url) => {
    const p = new URL(url).pathname;
    return p === '/service' || p === '/service/';
  }, (route) => route.fulfill(servicePayload));
  await page.route('**/recommendation-rules/', (route) =>
    route.fulfill(
      json({}, [
        { id: 1, name: 'Rule 1', infra_type: 'okd_container', result_status: 'overload', formula: 'X>0', description: '', priority: 10, enabled: true },
        { id: 2, name: 'Rule 2', infra_type: 'vm', result_status: 'ok', formula: 'Y>=0', description: '', priority: 20, enabled: true },
        { id: 3, name: 'Rule 3', infra_type: 'vm', result_status: 'ok', formula: 'Z>=0', description: '', priority: 30, enabled: true },
      ]),
    ),
  );
  // Иначе Promise.all в load() конфигурации падает на 404 и каталог метрик остаётся пустым.
  await page.route((url) => {
    const p = new URL(url).pathname;
    return p === '/rule-thresholds' || p === '/rule-thresholds/' || p.startsWith('/rule-thresholds/');
  }, (route) => route.fulfill(json({}, [])));
  await page.route('**/okd/', (route) =>
    route.fulfill(json({}, [{ id: 200, namespace: 'ns-dev', product_id: 1, environment_id: 10 }])),
  );
  await page.route('**/virtual-machine/', (route) =>
    route.fulfill(json({}, [{ id: 300, host_name: 'vm-1', product_id: 1, environment_id: 10 }])),
  );
  const catalogBody = json(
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
  );
  await page.route((url) => {
    const p = new URL(url).pathname;
    return p === '/metric-catalog' || p === '/metric-catalog/' || p.startsWith('/metric-catalog/');
  }, (route) => route.fulfill(catalogBody));

  await page.route('**/dict/handler-types', (route) => route.fulfill(json({}, [{ value: 'prometheus' }])));
  await page.route('**/dict/aggregation-policies', (route) =>
    route.fulfill(json({}, [{ value: 'max' }, { value: 'min' }, { value: 'avg' }, { value: 'last' }])),
  );
  await page.route('**/product-env-config/**', (route) => route.fulfill(json({}, [])));
}

/** Доп. маршруты для страницы «Журнал сбора». */
async function mockCollectorsApi(page) {
  await page.route('**/collector/runs/stats**', (route) =>
    route.fulfill(json({}, { queued: 0, running: 0, success: 0, failed: 0, avg_duration_sec: 0 })),
  );
  await page.route('**/collector/runs/cleanup**', (route) =>
    route.fulfill(json({}, { to_delete: 0, deleted: 0 })),
  );
  await page.route('**/collector/runs/*/errors**', (route) => route.fulfill(json({}, [])));
  await page.route('**/collector/runs**', (route) => {
    const u = new URL(route.request().url());
    if (u.pathname.endsWith('/stats') || u.pathname.endsWith('/cleanup') || /\/collector\/runs\/[^/]+\/errors$/.test(u.pathname)) {
      return route.continue();
    }
    if (route.request().method() !== 'GET') {
      return route.continue();
    }
    return route.fulfill(json({}, []));
  });
}

module.exports = { mockUiApi, mockCollectorsApi, json, js };
