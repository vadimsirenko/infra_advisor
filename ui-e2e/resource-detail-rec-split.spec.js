/**
 * Регрессия: на карточке контейнера блок «Рекомендации» — две колонки (.rec-split).
 * Длинный непрерывный текст слева не должен раздувать дорожку grid и наезжать на правую панель sizing.
 */
const { test, expect } = require('@playwright/test');
const { mockUiApi, json } = require('./mock-ui-api');

const SERVICE_ID = 562;

function horizontalOverlap1D(a0, a1, b0, b1) {
  return Math.min(a1, b1) - Math.max(a0, b0);
}

test.describe('Карточка ресурса (контейнер): колонки рекомендаций', () => {
  test('левая и правая части не перекрываются при очень длинном тексте слева', async ({ page }) => {
    await page.setViewportSize({ width: 1200, height: 900 });

    await mockUiApi(page);

    await page.route(
      (url) => {
        const p = new URL(url).pathname;
        return p === `/service/${SERVICE_ID}` || p === `/service/${SERVICE_ID}/`;
      },
      (route) =>
        route.fulfill(
          json({}, {
            id: SERVICE_ID,
            code: 'svc-coll',
            name: 'svc-coll',
            infra_type: 'okd_container',
            product_id: 1,
            environment_id: 10,
          }),
        ),
    );

    await page.route('**/collect-target/resolve**', (route) =>
      route.fulfill(json({}, { collect_target_id: 9001 })),
    );

    const longText = 'W'.repeat(6000);
    const longRec = {
      rule_id: 10,
      result_status: 'add_cpu',
      description: longText,
      methodology_code: 'R-SVC-CPU-UP-01',
      formula: 'ceil(CPU_MAX * K)',
      formula_context: [{ key: 'CPU_MAX', value: 0.9 }],
    };

    await page.route('**/resource-detail/snapshot**', (route) =>
      route.fulfill(
        json({}, {
          status: 'READY',
          recommendations: [longRec],
          triggered_rules: [{ competition_rank: 1, recommendation: longRec }],
          winner_rules: [],
          metric_context: {},
          has_issues: true,
          load_score: 1.25,
          sizing_row: {
            resource_card_type: 'container',
            resource_card_id: SERVICE_ID,
            cpu_as_is: 0.5,
            cpu_delta: 0.1,
            cpu_to_be: 0.6,
            ram_as_is: 0.25,
            ram_delta: 0,
            hdd_as_is: 1,
            hdd_delta: 0,
          },
          analysis_from_ts: '2025-01-01T00:00:00Z',
          analysis_to_ts: '2025-01-31T23:59:59Z',
        }),
      ),
    );

    await page.route((url) => {
      const u = new URL(url);
      return u.pathname === '/metric' || u.pathname === '/metric/';
    }, (route) => route.fulfill(json({}, [])));

    await page.route('**/analyze', async (route) => {
      if (route.request().method() !== 'POST') {
        await route.continue();
        return;
      }
      await route.fulfill(
        json({}, [
          {
            recommendations: [
              {
                rule_id: 10,
                result_status: 'add_cpu',
                description: longText,
                methodology_code: 'R-SVC-CPU-UP-01',
                formula: 'ceil(CPU_MAX * K)',
                formula_context: [{ key: 'CPU_MAX', value: 0.9 }],
              },
            ],
            has_issues: true,
            load_score: 1.25,
          },
        ]),
      );
    });

    await page.route('**/resource-management/table**', async (route) => {
      if (route.request().method() !== 'POST') {
        await route.continue();
        return;
      }
      await route.fulfill(
        json({}, [
          {
            resource_card_type: 'container',
            resource_card_id: SERVICE_ID,
            cpu_as_is: 0.5,
            ram_as_is: 0.25,
            hdd_as_is: 1,
            cpu_delta: 0.1,
            ram_delta: 0,
            hdd_delta: 0,
            cpu_to_be: 0.6,
            cpu_to_be_exact: 0.6,
            cpu_delta_exact: 0.1,
          },
        ]),
      );
    });

    await page.goto(`/#/resource-detail/container/${SERVICE_ID}`);

    const split = page.locator('.rec-split');
    await expect(split).toBeVisible({ timeout: 15000 });

    const left = page.locator('.rec-split__left');
    const right = page.locator('.rec-split__right');
    const lb = await left.boundingBox();
    const rb = await right.boundingBox();
    expect(lb).toBeTruthy();
    expect(rb).toBeTruthy();

    const overlapX = horizontalOverlap1D(lb.x, lb.x + lb.width, rb.x, rb.x + rb.width);
    expect(overlapX).toBeLessThanOrEqual(0);

    // Длинное описание с переносами не раздувает колонку по горизонтали.
    const wrapped = await page.evaluate(() => {
      const el = document.querySelector('.rec-split__left');
      if (!el) return null;
      return { sw: el.scrollWidth, cw: el.clientWidth };
    });
    expect(wrapped).toBeTruthy();
    expect(wrapped.sw).toBeLessThanOrEqual(wrapped.cw + 8);

    // Как «слитная» строка без переносов: контент шире колонки — только overflow-x: auto удерживает его внутри левой панели.
    await page.addStyleTag({
      content: `.rec-split .rec-detail { white-space: nowrap !important; }`,
    });
    const nowrapCase = await page.evaluate(() => {
      const el = document.querySelector('.rec-split__left');
      if (!el) return null;
      return {
        sw: el.scrollWidth,
        cw: el.clientWidth,
        ox: getComputedStyle(el).overflowX,
      };
    });
    expect(nowrapCase.sw).toBeGreaterThan(nowrapCase.cw + 400);
    expect(nowrapCase.ox).toBe('auto');
  });

  /**
   * Регрессия: справа — sizing из единого снэпшота (/resource-detail/snapshot), без второго запроса
   * к таблице управления ресурсами.
   */
  test('правая колонка: Δ CPU из sizing_row в /resource-detail/snapshot; таблица при этом не вызывается', async ({ page }) => {
    await page.setViewportSize({ width: 1200, height: 900 });
    await mockUiApi(page);

    let tablePosts = 0;

    await page.route(
      (url) => {
        const p = new URL(url).pathname;
        return p === `/service/${SERVICE_ID}` || p === `/service/${SERVICE_ID}/`;
      },
      (route) =>
        route.fulfill(
          json({}, {
            id: SERVICE_ID,
            code: 'svc-coll',
            name: 'svc-coll',
            infra_type: 'okd_container',
            product_id: 1,
            environment_id: 10,
          }),
        ),
    );

    await page.route('**/collect-target/resolve**', (route) =>
      route.fulfill(json({}, { collect_target_id: 9001 })),
    );

    await page.route((url) => {
      const u = new URL(url);
      return u.pathname === '/metric' || u.pathname === '/metric/';
    }, (route) => route.fulfill(json({}, [])));

    await page.route('**/resource-detail/snapshot**', (route) =>
      route.fulfill(
        json({}, {
          status: 'READY',
          recommendations: [
            {
              rule_id: 10,
              result_status: 'add_cpu',
              description: 'CPU up',
              methodology_code: 'R-SVC-CPU-UP-01',
              formula: '1 > 0',
              formula_context: [],
            },
          ],
          triggered_rules: [
            {
              competition_rank: 1,
              recommendation: {
                rule_id: 10,
                result_status: 'add_cpu',
                description: 'CPU up',
                methodology_code: 'R-SVC-CPU-UP-01',
                formula: '1 > 0',
                formula_context: [],
              },
            },
          ],
          winner_rules: [],
          metric_context: {},
          has_issues: true,
          load_score: 1.25,
          sizing_row: {
            product_code: 'SNP',
            product_name: 'SNP',
            environment_id: 10,
            resource_type: 'Pod',
            resource_name: 'svc-coll',
            cpu_as_is: 0.1,
            cpu_to_be: 0.877,
            cpu_delta: 0.777,
            ram_as_is: 0.16,
            ram_to_be: 0.16,
            ram_delta: 0,
            hdd_as_is: 0,
            hdd_to_be: 0,
            hdd_delta: 0,
            resource_card_type: 'container',
            resource_card_id: SERVICE_ID,
          },
          analysis_from_ts: '2025-06-01T00:00:00Z',
          analysis_to_ts: '2025-06-30T00:00:00Z',
        }),
      ),
    );

    await page.route('**/resource-management/table**', async (route) => {
      if (route.request().method() !== 'POST') {
        await route.continue();
        return;
      }
      tablePosts += 1;
      await route.fulfill(
        json({}, [
          {
            resource_card_type: 'container',
            resource_card_id: SERVICE_ID,
            cpu_as_is: 0.1,
            cpu_delta: 0.05,
            cpu_to_be: 0.15,
          },
        ]),
      );
    });

    await page.goto(`/#/resource-detail/container/${SERVICE_ID}`);

    const right = page.locator('.rec-split__right');
    await expect(right).toBeVisible({ timeout: 15000 });
    await expect(right.locator('.rec-side-v.rm-delta--up').first()).toHaveText('0.777');
    expect(tablePosts).toBe(0);
  });
});

const VM_ID = 300;
const OKD_ID = 200;

test.describe('Карточка ресурса (VM): единый снапшот', () => {
  test('правая колонка показывает Δ из resource-detail/snapshot (с теми же рекомендациями)', async ({ page }) => {
    await page.setViewportSize({ width: 1200, height: 900 });
    await mockUiApi(page);

    await page.route('**/collect-target/resolve**', (route) => {
      const u = new URL(route.request().url());
      if (u.searchParams.get('infra_type') === 'vm' && u.searchParams.get('virtual_machine_id') === String(VM_ID)) {
        return route.fulfill(json({}, { collect_target_id: 555 }));
      }
      return route.continue();
    });

    await page.route((url) => {
      const u = new URL(url);
      if (u.pathname !== '/resource-detail/snapshot' && u.pathname !== '/resource-detail/snapshot/') {
        return false;
      }
      const q = u.searchParams;
      return q.get('infra_type') === 'vm' && q.get('virtual_machine_id') === String(VM_ID);
    }, (route) =>
      route.fulfill(
        json({}, {
          status: 'READY',
          recommendations: [
            {
              rule_id: 5,
              result_status: 'add_cpu',
              description: 'VM CPU',
              methodology_code: 'R-VM-CPU-UP-01',
              formula: '1 > 0',
              formula_context: [],
            },
          ],
          has_issues: true,
          load_score: 2,
          sizing_row: {
            product_code: 'SNP',
            product_name: 'SNP',
            environment_id: 10,
            resource_type: 'VM',
            resource_name: 'vm-1',
            cpu_as_is: 2,
            cpu_to_be: 5,
            cpu_delta: 3,
            ram_as_is: 4,
            ram_to_be: 4,
            ram_delta: 0,
            hdd_as_is: 0,
            hdd_to_be: 0,
            hdd_delta: 0,
            resource_card_type: 'vm',
            resource_card_id: VM_ID,
          },
          analysis_from_ts: '2025-06-01T00:00:00Z',
          analysis_to_ts: '2025-06-30T00:00:00Z',
        }),
      ));

    await page.route((url) => {
      const u = new URL(url);
      return u.pathname === '/metric' || u.pathname === '/metric/';
    }, (route) => route.fulfill(json({}, [])));

    await page.goto(`/#/resource-detail/vm/${VM_ID}`);

    const right = page.locator('.rec-split__right');
    await expect(right).toBeVisible({ timeout: 15000 });
    await expect(right.locator('.rec-side-v.rm-delta--up').first()).toHaveText('3');
  });
});

test.describe('Карточка ресурса (OKD namespace): единый снапшот', () => {
  test('правая колонка показывает Δ из resource-detail/snapshot', async ({ page }) => {
    await page.setViewportSize({ width: 1200, height: 900 });
    await mockUiApi(page);

    await page.route('**/collect-target/resolve**', (route) => {
      const u = new URL(route.request().url());
      if (u.searchParams.get('infra_type') === 'okd' && u.searchParams.get('okd_id') === String(OKD_ID)) {
        return route.fulfill(json({}, { collect_target_id: 777 }));
      }
      return route.continue();
    });

    await page.route((url) => {
      const u = new URL(url);
      if (u.pathname !== '/resource-detail/snapshot' && u.pathname !== '/resource-detail/snapshot/') {
        return false;
      }
      const q = u.searchParams;
      return q.get('infra_type') === 'okd' && q.get('okd_id') === String(OKD_ID);
    }, (route) =>
      route.fulfill(
        json({}, {
          status: 'READY',
          recommendations: [
            {
              rule_id: 7,
              result_status: 'add_ram',
              description: 'NS RAM',
              methodology_code: 'R-NS-RAM-UP-01',
              formula: '1 > 0',
              formula_context: [],
            },
          ],
          has_issues: true,
          load_score: 1.5,
          sizing_row: {
            product_code: 'SNP',
            product_name: 'SNP',
            environment_id: 10,
            resource_type: 'OKD namespace',
            resource_name: 'ns-dev',
            cpu_as_is: 4,
            cpu_to_be: 4,
            cpu_delta: 0,
            ram_as_is: 8,
            ram_to_be: 10,
            ram_delta: 2,
            hdd_as_is: 0,
            hdd_to_be: 0,
            hdd_delta: 0,
            resource_card_type: 'okd',
            resource_card_id: OKD_ID,
          },
          analysis_from_ts: '2025-06-01T00:00:00Z',
          analysis_to_ts: '2025-06-30T00:00:00Z',
        }),
      ));

    await page.route((url) => {
      const u = new URL(url);
      return u.pathname === '/metric' || u.pathname === '/metric/';
    }, (route) => route.fulfill(json({}, [])));

    await page.goto(`/#/resource-detail/okd/${OKD_ID}`);

    const right = page.locator('.rec-split__right');
    await expect(right).toBeVisible({ timeout: 15000 });
    await expect(right.locator('.rec-side-v.rm-delta--up').first()).toHaveText('2');
  });
});
