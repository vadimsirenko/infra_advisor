// API helper вынесен в `api.js`, чтобы `app.js` был проще.

/**
 * Замена нативного confirm(): модальное окно из confirm.js + index.html.
 * Вызывать из async-обработчиков после загрузки Alpine.
 * @param {{ title?: string, message: string, confirmLabel?: string, cancelLabel?: string, variant?: 'default'|'danger' }} opts
 */
function appConfirmAsk(opts) {
  return Alpine.store('appConfirm').ask(opts);
}

/** Короткое уведомление (вместо alert). */
function appToast(message, opts) {
  return Alpine.store('appNotify').toast(message, opts || {});
}

/** Длинный или многострочный текст в модальном окне. */
function appNotifyAlert(title, message) {
  Alpine.store('appNotify').openAlertModal(title, message);
}

/** Целое ≥ 1 из каталога метрик (поле metric_coeff); иначе 1 — без масштабирования. */
function parseMetricCoeff(raw) {
  const n = parseInt(raw, 10);
  if (Number.isFinite(n) && n >= 1) return n;
  return 1;
}

function isMemoryMetricCode(code) {
  const c = String(code || '').toUpperCase();
  return c.includes('RAM') || c.includes('MEM');
}

function isMemoryMetric(chart) {
  return isMemoryMetricCode(chart?.code);
}

/** Деление сырого значения на коэффициент из каталога (по умолчанию 1). */
function toDisplayMemory(v, coeff) {
  const n = Number(v);
  const c = coeff == null ? 1 : parseMetricCoeff(coeff);
  if (!Number.isFinite(n)) return v;
  return n / c;
}

function displayUnit(unit, isMem) {
  if (!isMem) return unit || '';
  return 'MB';
}

/** Диск / ФС / квоты storage — в GiB как в sizing справа (эвристика по коду каталога). */
function isStorageMetricCode(code) {
  const c = String(code || '').toUpperCase();
  if (!c) return false;
  return (
    c.includes('FS_') ||
    c.includes('STOR') ||
    c.includes('EPH') ||
    c.includes('DISK') ||
    c.includes('QUOTA_STOR') ||
    c.includes('NS_QUOTA_STOR')
  );
}

/** RAM без storage-кодов. */
function isRamMetricCode(code) {
  if (isStorageMetricCode(code)) return false;
  return isMemoryMetricCode(code);
}

/** CPU в ядрах; throttling и служебные запросы не смешиваем с «ядрами sizing». */
function isCpuMetricCode(code) {
  const c = String(code || '').toUpperCase();
  if (!c.includes('CPU')) return false;
  if (c.includes('THROTTLE') || c.includes('THROTTL')) return false;
  if (c === 'FIND_CONTAINERS') return false;
  return true;
}

/** Как ось/формат на карточке: cpu | ram | storage | other. */
function metricSeriesAxisKind(code) {
  if (isCpuMetricCode(code)) return 'cpu';
  if (isRamMetricCode(code)) return 'ram';
  if (isStorageMetricCode(code)) return 'storage';
  return 'other';
}

/**
 * Сырое значение из БД и metric_coeff → GiB (как RAM/HDD в правой колонке).
 * coeff ≥ 1024³ — уже GiB после деления; 1024² — МиБ → /1024; иначе считаем байты при coeff=1.
 */
function rawToGiB(raw, metricCoeff) {
  const n = Number(raw);
  const c = metricCoeff == null ? 1 : parseMetricCoeff(metricCoeff);
  if (!Number.isFinite(n) || !Number.isFinite(c) || c < 1) return NaN;
  const after = n / c;
  if (c >= 1024 * 1024 * 1024) return after;
  if (c >= 1024 * 1024) return after / 1024;
  return after / (1024 * 1024 * 1024);
}

/** Текст подсказки «i»: список метрик группы (название группы уже на карточке графика). */
function buildChartGroupInfoBody(series) {
  return (series || [])
    .map((s) => {
      const desc = (s.description && String(s.description).trim()) ? String(s.description).trim() : 'описание не задано';
      let unitLine = s.unit || '—';
      if (s.axisKind === 'cpu') unitLine = 'ядра';
      else if (s.axisKind === 'ram' || s.axisKind === 'storage') unitLine = 'GiB';
      const code = s.code || ('#' + s.metricId);
      return `• ${code} — ${s.title} · ${unitLine}\n  ${desc}`;
    })
    .join('\n\n');
}

/** Минимум знаков после запятой, чтобы соседние тики оси Y не сливались (напр. 1,05 и 1,10). */
function chartYTickDecimals(ticks) {
  const vals = (ticks || [])
    .map((t) => (t != null && typeof t === 'object' && 'value' in t ? Number(t.value) : Number(t)))
    .filter((v) => Number.isFinite(v))
    .sort((a, b) => a - b);
  if (!vals.length) return 0;
  if (vals.length === 1) {
    const av = Math.abs(vals[0]);
    if (av === 0) return 2;
    if (av >= 100) return 0;
    if (av >= 10) return 1;
    if (av >= 1) return 2;
    return Math.min(6, Math.max(2, Math.ceil(-Math.log10(av)) + 1));
  }
  let minStep = Infinity;
  for (let i = 1; i < vals.length; i++) {
    const d = Math.abs(vals[i] - vals[i - 1]);
    if (d > 0 && d < minStep) minStep = d;
  }
  if (!Number.isFinite(minStep) || minStep <= 0) return 0;
  if (minStep >= 1) return 0;
  return Math.min(8, Math.ceil(-Math.log10(minStep) - 1e-12));
}

/** Подпись тика оси Y: ru-RU, без группировки тысяч. */
function formatChartYTickNumber(v, decimals) {
  const n = Number(v);
  if (!Number.isFinite(n)) return '—';
  const d = Math.max(0, decimals | 0);
  return n.toLocaleString('ru-RU', {
    minimumFractionDigits: d > 0 ? d : 0,
    maximumFractionDigits: d,
    useGrouping: false,
  });
}

/** Стабильный id canvas для группы графиков. */
function chartGroupDomId(chartLabel, index) {
  const s = String(chartLabel || 'g');
  let h = 0;
  for (let i = 0; i < s.length; i++) h = ((h << 5) - h) + s.charCodeAt(i) | 0;
  return 'cg_' + (h >>> 0).toString(16) + '_' + index;
}

/** Число для графика: ядра / GiB (общая логика карточки и HTML-отчёта). */
function chartDisplayNumberForSeries(s, raw) {
  if (raw == null || raw === undefined) return null;
  const k = s.axisKind;
  if (k === 'cpu') {
    const n = Number(raw);
    return Number.isFinite(n) ? +Number(n).toFixed(6) : null;
  }
  if (k === 'ram' || k === 'storage') {
    const g = rawToGiB(raw, s.metricCoeff);
    return Number.isFinite(g) ? +Number(g).toFixed(6) : null;
  }
  if (isMemoryMetric(s)) {
    const v = toDisplayMemory(raw, s.metricCoeff);
    return Number.isFinite(Number(v)) ? +Number(v).toFixed(6) : null;
  }
  const n = Number(raw);
  return Number.isFinite(n) ? +Number(n).toFixed(6) : null;
}

/** Сырые метрики → плоский список рядов (как _loadMetrics на карточке). */
function metricsToChartSeriesList(metrics, catalog) {
  const byMetric = {};
  for (const m of metrics || []) {
    if (!byMetric[m.metric_id]) byMetric[m.metric_id] = {};
    const day = (m.metric_date || m.ts || '').slice(0, 10);
    if (!day) continue;
    if (!byMetric[m.metric_id][day]) byMetric[m.metric_id][day] = [];
    byMetric[m.metric_id][day].push({ ts: m.metric_date || m.ts, value: m.value });
  }
  return Object.entries(byMetric).map(([metricId, dailyPoints]) => {
    const catEntry = (catalog || []).find((c) => c.id == metricId);
    const aggregation = catEntry?.aggregation || 'max';
    const daily = {};
    for (const [day, pts] of Object.entries(dailyPoints)) {
      const v = aggregateMetricPointsForDay(pts, aggregation);
      if (v !== null && v !== undefined) daily[day] = v;
    }
    const code = catEntry?.code || '';
    const chartLabelEff =
      (catEntry && String(catEntry.chart_label || '').trim()) ||
      (catEntry?.name && String(catEntry.name).trim()) ||
      ('Метрика ' + metricId);
    return {
      metricId,
      code,
      title: catEntry?.name || ('Метрика ' + metricId),
      chartLabel: chartLabelEff,
      unit: displayUnit(catEntry?.unit || '', isMemoryMetricCode(code)),
      aggregation,
      metricCoeff: parseMetricCoeff(catEntry?.metric_coeff),
      daily,
      axisKind: metricSeriesAxisKind(code),
    };
  });
}

function chartYAxisTitleForReportSeries(series) {
  if (!series || !series.length) return '';
  const k0 = series[0].axisKind;
  if (!series.every((s) => s.axisKind === k0)) return '';
  if (k0 === 'cpu') return 'Ядра';
  if (k0 === 'ram') return 'GiB (RAM)';
  if (k0 === 'storage') return 'GiB (Диск)';
  if (k0 === 'other') {
    const units = [...new Set(series.map((s) => String(s.unit || '').trim()).filter(Boolean))];
    if (units.length === 1) return units[0];
  }
  return '';
}

const REPORT_CHART_COLORS = ['#1976d2', '#e53935', '#43a047', '#fb8c00', '#8e24aa', '#0097a7'];

/** Группы графиков для HTML-отчёта: готовые labels/datasets для Chart.js. */
function serializeChartGroupsForReport(seriesList, fromDate, toDate) {
  if (!fromDate || !toDate) return [];
  const from = new Date(fromDate);
  const to = new Date(toDate);
  if (Number.isNaN(from.getTime()) || Number.isNaN(to.getTime())) return [];
  const days = [];
  for (let d = new Date(from); d <= to; d.setDate(d.getDate() + 1)) {
    days.push(d.toISOString().slice(0, 10));
  }
  const labelToSeries = new Map();
  for (const s of seriesList || []) {
    const key = s.chartLabel;
    if (!labelToSeries.has(key)) labelToSeries.set(key, []);
    labelToSeries.get(key).push(s);
  }
  const sortedLabels = [...labelToSeries.keys()].sort((a, b) =>
    String(a).localeCompare(String(b), 'ru', { sensitivity: 'base' }),
  );
  return sortedLabels.map((chartLabel, gi) => {
    const series = labelToSeries.get(chartLabel) || [];
    const datasets = series.map((ch, dsi) => {
      const color = REPORT_CHART_COLORS[dsi % REPORT_CHART_COLORS.length];
      const data = days.map((day) => {
        const raw = ch.daily[day];
        if (raw == null || raw === undefined) return null;
        return chartDisplayNumberForSeries(ch, raw);
      });
      return {
        label: ch.title,
        data,
        borderColor: color,
        axisKind: ch.axisKind,
        unit: ch.unit || '',
      };
    });
    let yScaleMax;
    let yDataMax = 0;
    for (const ds of datasets) {
      for (const v of ds.data) {
        if (v != null && Number.isFinite(Number(v)) && Number(v) > yDataMax) yDataMax = Number(v);
      }
    }
    if (yDataMax > 0) yScaleMax = yDataMax * 1.2;
    return {
      id: chartGroupDomId(chartLabel, gi),
      chartLabel,
      yAxisTitle: chartYAxisTitleForReportSeries(series),
      labels: days,
      datasets: datasets.map(({ label, data, borderColor }) => ({ label, data, borderColor })),
      seriesMeta: datasets.map(({ axisKind, unit }) => ({ axisKind, unit })),
      yScaleMax,
    };
  });
}

/** Одна строка рекомендации для отчёта: «код — текст», без дублирования кода в description. */
function formatRecommendationReportLine(r) {
  const code = String(r?.methodology_code || r?.methodologyCode || r?.rule_name || r?.ruleName || '').trim();
  const desc = String(r?.description || '').trim();
  if (!desc && !code) return '';
  if (!code) return desc;
  if (!desc) return code;
  const dl = desc.toLowerCase();
  const cl = code.toLowerCase();
  if (dl === cl || dl.startsWith(cl + ' —') || dl.startsWith(cl + ' -')) return desc;
  return `${code} — ${desc}`;
}

function recommendationsLinesFromSnapshot(snap) {
  const tr = snap?.triggered_rules != null ? snap.triggered_rules : snap?.triggeredRules;
  const recs = Array.isArray(tr) && tr.length
    ? tr.map((x) => (x.recommendation != null ? x.recommendation : x))
    : (snap?.recommendations || []);
  return (recs || []).map(formatRecommendationReportLine).filter(Boolean);
}

function buildRmReportRowId(row) {
  const t = String(row?.resource_card_type || 'x').toLowerCase();
  const id = row?.resource_card_id ?? '0';
  const eid = row?.environment_id ?? row?.environmentId ?? '0';
  return `${t}_${id}_${eid}`;
}

/** Параллельная обработка с ограничением concurrency. */
async function mapPool(items, limit, fn, onProgress) {
  const list = items || [];
  const results = new Array(list.length);
  let idx = 0;
  let done = 0;
  async function worker() {
    while (idx < list.length) {
      const i = idx++;
      results[i] = await fn(list[i], i);
      done += 1;
      if (onProgress) onProgress(done, list.length);
    }
  }
  const n = Math.max(1, Math.min(limit, list.length || 1));
  await Promise.all(Array.from({ length: n }, () => worker()));
  return results;
}

/** Несколько записей за одну дату — сводка по политике агрегации метрики (как в каталоге и /analyze). */
function aggregateMetricPointsForDay(points, policy) {
  const p = (policy || 'max').toLowerCase();
  if (!points.length) return null;
  const sorted = [...points].sort((a, b) => (a.ts < b.ts ? -1 : a.ts > b.ts ? 1 : 0));
  const nums = sorted.map((x) => Number(x.value)).filter((x) => !Number.isNaN(x));
  if (!nums.length) return null;
  if (p === 'last') return sorted[sorted.length - 1].value;
  if (p === 'min') return Math.min(...nums);
  if (p === 'avg') return nums.reduce((a, b) => a + b, 0) / nums.length;
  return Math.max(...nums);
}

/**
 * Ключ строки сервиса в конфигурации: приоритет okd_pod_id, иначе id+продукт+контур.
 */
function svcContextKey(s) {
  if (!s) return '';
  if (s.okd_pod_id != null && s.okd_pod_id !== '') return 'pod:' + String(s.okd_pod_id);
  const pid = s.product_id == null ? '' : String(s.product_id);
  const eid = s.environment_id == null ? '' : String(s.environment_id);
  return `${s.id}:${pid}:${eid}`;
}

function serviceNumericIdFromContextKey(key) {
  if (key == null || key === '') return null;
  const k = String(key);
  if (k.startsWith('pod:')) {
    const n = parseInt(k.slice(4), 10);
    return Number.isNaN(n) ? null : n;
  }
  const head = k.split(':')[0];
  const n = parseInt(head, 10);
  return Number.isNaN(n) ? null : n;
}

function syncDomRefs(self, refValues) {
  try {
    if (!self || !self.$refs || !refValues) return;
    for (const [refName, value] of Object.entries(refValues)) {
      const el = self.$refs[refName];
      if (!el) continue;
      el.value = value == null ? '' : String(value);
    }
  } catch (_) {
    /* ignore */
  }
}

function applyValuesTwice(self, applyModel, refValues) {
  applyModel();
  syncDomRefs(self, refValues);
  setTimeout(() => {
    applyModel();
    syncDomRefs(self, refValues);
  }, 0);
}

/* =========================================================
   Hash router store (мгновенная навигация, нет двойного клика)
   ========================================================= */
document.addEventListener('alpine:init', () => {

  Alpine.store('nav', {
    page: 'dashboard',
    resourceType: null,
    resourceId: null,
    /** query-параметры текущего hash (пример: #/services?tab=vm&product=12). */
    query: {},
    collapsed: false,
    toggleCollapse() { this.collapsed = !this.collapsed; },
    fromDate: null,   // передаётся при переходе с дашборда
    toDate: null,

    _parseQuery(qs) {
      const out = {};
      const s = String(qs || '').replace(/^\?/, '');
      if (!s) return out;
      for (const part of s.split('&')) {
        if (!part) continue;
        const idx = part.indexOf('=');
        const kRaw = idx >= 0 ? part.slice(0, idx) : part;
        const vRaw = idx >= 0 ? part.slice(idx + 1) : '';
        const k = decodeURIComponent(kRaw || '').trim();
        if (!k) continue;
        const v = decodeURIComponent(vRaw || '');
        out[k] = v;
      }
      return out;
    },

    _stringifyQuery(obj) {
      const o = obj && typeof obj === 'object' ? obj : {};
      const pairs = [];
      for (const [k, v] of Object.entries(o)) {
        const key = String(k || '').trim();
        if (!key) continue;
        if (v == null) continue;
        const val = String(v);
        if (val === '') continue;
        pairs.push(encodeURIComponent(key) + '=' + encodeURIComponent(val));
      }
      return pairs.length ? ('?' + pairs.join('&')) : '';
    },

    _buildHash(page, pathParts = [], query = {}) {
      const base = '#/' + String(page || 'dashboard');
      const extra =
        Array.isArray(pathParts) && pathParts.length
          ? '/' + pathParts.map((p) => encodeURIComponent(String(p))).join('/')
          : '';
      return base + extra + this._stringifyQuery(query);
    },

    /** Обновить hash, не добавляя запись в историю браузера. */
    replace(page, opts = {}) {
      const pathParts = Array.isArray(opts.pathParts) ? opts.pathParts : [];
      const query = (opts.query && typeof opts.query === 'object') ? opts.query : {};
      this.page = page;
      this.query = { ...query };
      if (opts.params && typeof opts.params === 'object') Object.assign(this, opts.params);
      window.location.replace(this._buildHash(page, pathParts, query));
    },

    /** Переход с добавлением записи в историю браузера. */
    go(page, params = {}) {
      this.page = page;
      if (params && typeof params === 'object') Object.assign(this, params);
      const pathParts = params && params.serviceId ? [params.serviceId] : [];
      const query = (params && typeof params.query === 'object') ? params.query : {};
      this.query = { ...query };
      window.location.hash = this._buildHash(page, pathParts, query);
    },

    goService(id, fromDate, toDate, ctxQuery) {
      // Единая навигация на «Карточка ресурса» (даты опциональны — по умолчанию период из снапшота).
      this.goResource('container', id, fromDate, toDate, ctxQuery);
    },
    goResource(type, id, fromDate, toDate, ctxQuery) {
      this.resourceType = type;
      this.resourceId = id;
      this.fromDate  = fromDate != null && String(fromDate).trim() !== '' ? String(fromDate).trim() : null;
      this.toDate    = toDate != null && String(toDate).trim() !== '' ? String(toDate).trim() : null;
      const q = (ctxQuery && typeof ctxQuery === 'object') ? { ...ctxQuery } : {};
      if (this.fromDate) q.from = this.fromDate;
      if (this.toDate) q.to = this.toDate;
      this.page = 'resource-detail';
      this.query = { ...q };
      window.location.hash = this._buildHash('resource-detail', [type, id], q);
    },
  });

  // Синхронизация hash при загрузке
  const parseHash = () => {
    const raw = window.location.hash.replace(/^#\//, '');
    const qIdx = raw.indexOf('?');
    const pathPart = qIdx >= 0 ? raw.slice(0, qIdx) : raw;
    const queryPart = qIdx >= 0 ? raw.slice(qIdx) : '';
    const parts = String(pathPart || '').split('/');
    const page = parts[0] || 'dashboard';
    const nav = Alpine.store('nav');
    nav.page = page;
    nav.query = nav._parseQuery(queryPart);
    if (page === 'resource-detail' && parts[1] && parts[2]) {
      nav.resourceType = decodeURIComponent(parts[1]);
      nav.resourceId = decodeURIComponent(parts[2]);
      // Даты только из URL; иначе сбрасываем (иначе «прилипнут» даты с прошлой карточки).
      const q = nav.query || {};
      nav.fromDate = q.from ? q.from : null;
      nav.toDate = q.to ? q.to : null;
    }
  };
  parseHash();
  window.addEventListener('hashchange', parseHash);

});

/* =========================================================
   Shell (корневой компонент)
   ========================================================= */
function shell() {
  return {
    loading: false,
    get page() { return Alpine.store('nav').page; },
    get navCollapsed() { return Alpine.store('nav').collapsed; },
    toggleNav() { Alpine.store('nav').toggleCollapse(); },
    navGroups: [
      {
        id: 'overview',
        label: 'Обзор',
        items: [
          {
            page: 'dashboard',
            label: 'Дашборд',
            icon: 'space_dashboard',
            hint: 'Рекомендации и нагрузка',
          },
          {
            page: 'resource-mgmt',
            label: 'Управление ресурсами',
            icon: 'table_chart',
            hint: 'As-Is / To-Be по CPU, RAM, диску',
          },
        ],
      },
      {
        id: 'data',
        label: 'Ресурсы',
        items: [
          { page: 'services', label: 'Ресурсы', icon: 'dns', hint: 'Контейнеры, OKD, VM, приложения' },
          { page: 'keycloak', label: 'Keycloak', icon: 'badge', hint: 'Активность пользователей' },
        ],
      },
      {
        id: 'collect',
        label: 'Сбор данных',
        items: [
          { page: 'templates', label: 'Параметры сбора', icon: 'tune', hint: 'Шаблоны и интервалы' },
          { page: 'collectors', label: 'Журнал сбора', icon: 'schedule', hint: 'История запусков' },
          {
            page: 'collector-test',
            label: 'Проверка запросов',
            icon: 'science',
            hint: 'Запрос к источнику без записи',
          },
        ],
      },
      {
        id: 'system',
        label: 'Система',
        items: [
          { page: 'config', label: 'Конфигурация', icon: 'database', hint: 'Продукты, контуры, правила' },
        ],
      },
    ],
    titles: {
      dashboard: 'Дашборд',
      'resource-mgmt': 'Управление ресурсами',
      services: 'Ресурсы',
      keycloak: 'Keycloak',
      templates: 'Параметры сбора',
      collectors: 'Журнал сбора',
      'collector-test': 'Проверка запросов',
      config: 'Конфигурация',
      'resource-detail': 'Карточка ресурса',
    },
    pageSubtitles: {
      dashboard: 'Сводка по сервисам и правилам рекомендаций',
      'resource-mgmt': 'Таблица лимитов и целевых значений по методологии',
      services: 'Контейнеры, OKD namespace, VM и приложения',
      keycloak: 'Сводные таблицы активности по продуктам и контурам',
      templates: 'Каталог метрик и связка с сервисами',
      collectors: 'Запуск сбора и мониторинг последних прогонов',
      'collector-test': 'Prometheus, Keycloak, Docker — проверка до продакшена',
      config: 'Справочники и правила — единая точка настройки',
      'resource-detail': 'Временные ряды и рекомендации по ресурсу',
    },
    async init() {
      await ensureApiPrefix();
    },
    go(page) { Alpine.store('nav').go(page); },
    pageTitle() { return this.titles[this.page] || ''; },
    pageSubtitle() { return this.pageSubtitles[this.page] || ''; },
  };
}

/* =========================================================
   Dashboard
   ========================================================= */
function pageDashboard() {
  return {
    _restoringFromUrl: false,
    filterProduct: '',
    filterEnv: '',
    // Множественный выбор: Alpine для <select multiple> отдаёт массив.
    // По умолчанию: OKD + VM (основные ресурсы).
    filterInfras: ['okd', 'vm'],

    // Данные
    products: [], envs: [],
    okds: [],
    vms: [],
    /** Каталог метрик (поле metric_coeff для масштаба в подсказках формул). */
    _metricsCatalog: [],
    results: [],
    stats: { services: '…', metrics: '…', rules: '…' },
    loading: false,
    analyzed: false,
    get canAnalyze() { return !!(this.filterProduct && this.filterEnv) && !this.loading; },
    get envEnabled() { return !!this.filterProduct; },
    get infraEnabled() { return !!(this.filterProduct && this.filterEnv); },
    infraSelectedLabel() {
      const xs = Array.isArray(this.filterInfras) ? this.filterInfras : [];
      const set = new Set(xs.map(x => String(x || '').toLowerCase()).filter(Boolean));
      if (!set.size) return 'Все';
      const order = [
        ['okd', 'OKD'],
        ['vm', 'VM'],
        ['okd_container', 'Контейнеры'],
        ['docker', 'Docker'],
      ];
      const labels = order.filter(([k]) => set.has(k)).map(([, l]) => l);
      return labels.join(', ') || 'Все';
    },

    STATUS_ICON: {
      add_cpu:         { icon: '▲', color: '#e53935', label: 'Увеличить CPU'     },
      reduce_cpu:      { icon: '▼', color: '#43a047', label: 'Снизить CPU'       },
      add_ram:         { icon: '▲', color: '#fb8c00', label: 'Увеличить RAM'     },
      reduce_ram:      { icon: '▼', color: '#66bb6a', label: 'Снизить RAM'       },
      expand_disk:     { icon: '▲', color: '#8e24aa', label: 'Расширить диск'    },
      plan_disk_shrink:{ icon: '◁', color: '#7b1fa2', label: 'Диск: следующий цикл' },
      gate:            { icon: '⛔', color: '#c62828', label: 'Gate (проверка)'   },
      ok:              { icon: '✓', color: '#26a69a', label: 'Норма'             },
      overload:        { icon: '!', color: '#b71c1c', label: 'Перегрузка'        },
      security_review: { icon: '⚠', color: '#f57f17', label: 'Проверить безоп.' },
    },

    _restoreFromUrl() {
      const nav = Alpine.store('nav');
      const q = nav?.query || {};
      this._restoringFromUrl = true;
      this._autoRunFromUrl = (String(q.run || '').trim() === '1');
      if (q.product != null) this.filterProduct = String(q.product || '');
      if (q.env != null) this.filterEnv = String(q.env || '');
      if (q.infras != null) {
        const xs = String(q.infras || '')
          .split(',')
          .map((x) => String(x || '').trim().toLowerCase())
          .filter(Boolean);
        this.filterInfras = xs;
      }
    },

    _syncUrlReplace() {
      const nav = Alpine.store('nav');
      const infras = Array.isArray(this.filterInfras)
        ? this.filterInfras.map((x) => String(x || '').trim().toLowerCase()).filter(Boolean)
        : [];
      const q = {
        product: this.filterProduct || '',
        env: this.filterEnv || '',
        infras: infras.length ? infras.join(',') : '',
        // run=1 означает: «на этой странице уже был запущен анализ; при возврате восстанови результаты»
        run: this.analyzed ? '1' : '0',
      };
      nav.replace('dashboard', { query: q });
    },

    onFiltersChanged() {
      this.filterProduct = String(this.filterProduct || '');
      this.filterEnv = String(this.filterEnv || '');
      if (!this.filterProduct) this.filterEnv = '';
      // При смене фильтров считаем, что результаты “устарели” и требуют нового запуска.
      this.analyzed = false;
      this.results = [];
      this._syncUrlReplace();
    },

    /** Растровая иконка типа инфраструктуры для карточки дашборда (пусто — не показывать). */
    dashboardInfraIconUrl(infraType) {
      const k = String(infraType || '').toLowerCase();
      const v = '6'; // bump when replacing raster icons (cache bust)
      const map = {
        okd: `/icons/infra-okd.png?v=${v}`,
        okd_container: `/icons/infra-okd_container.png?v=${v}`,
        vm: `/icons/infra-vm.png?v=${v}`,
        docker: `/icons/infra-docker.png?v=${v}`,
      };
      return map[k] || '';
    },

    async load() {
      this._restoreFromUrl();
      const [p, e, svcs, rules, okdList, vmList, cat] = await Promise.all([
        get('/product/'), get('/environment/'),
        get('/service/'), get('/recommendation-rules/'),
        get('/okd/'), get('/virtual-machine/'),
        get('/metric-catalog/'),
      ]);
      this.products = p; this.envs = e;
      this.okds = okdList || [];
      this.vms  = vmList || [];
      this.stats.services = svcs.length;
      this.stats.rules = rules.filter(r => r.enabled).length;
      this._metricsCatalog = Array.isArray(cat) ? cat : [];
      this.stats.metrics = this._metricsCatalog.length;

      // options в <select> появляются после загрузки справочников.
      // Подтверждаем значения модели и синхронизируем DOM-контролы.
      const fp = String(this.filterProduct || '');
      const fe = String(this.filterEnv || '');
      this.$nextTick(() => {
        this.$nextTick(async () => {
          applyValuesTwice(
            this,
            () => {
              this.filterProduct = fp;
              this.filterEnv = fe;
            },
            {
              dashProduct: fp,
              dashEnv: fe,
            },
          );

          // С этого момента пользовательские onChange уже “настоящие”.
          this._restoringFromUrl = false;

          // Если пришли по ссылке/вернулись назад и run=1 — автоприменяем фильтры (пересчитываем результаты).
          if (this._autoRunFromUrl && this.filterProduct && this.filterEnv) {
            await this.analyze();
          }
        });
      });

    },

    onProductChange() {
      if (this._restoringFromUrl) return;
      this.filterProduct = String(this.filterProduct || '');
      this.filterEnv = '';
      this.filterInfras = ['okd', 'vm'];
      this._syncUrlReplace();
    },

    onEnvChange() {
      if (this._restoringFromUrl) return;
      this.filterEnv = String(this.filterEnv || '');
      this.filterInfras = ['okd', 'vm'];
      this._syncUrlReplace();
    },

    _scopeMatch(row) {
      const fp = this.filterProduct ? String(this.filterProduct) : '';
      const fe = this.filterEnv ? String(this.filterEnv) : '';
      if (fp && String(row.product_id ?? '') !== fp) return false;
      if (fe && String(row.environment_id ?? '') !== fe) return false;
      return true;
    },

    _vmTitle(vm) {
      const label = (vm?.host_name || vm?.ip || 'VM').trim();
      return label || 'VM';
    },

    _okdTitle(okd) {
      const ns = (okd?.namespace || '').trim();
      return ns || 'OKD';
    },

    async analyze() {
      if (!this.filterProduct || !this.filterEnv) {
        appToast('Выберите продукт и контур для анализа.', { variant: 'warn' });
        return;
      }
      this._syncUrlReplace();
      this.loading = true; this.results = []; this.analyzed = false;
      try {
        const selected = Array.isArray(this.filterInfras) ? this.filterInfras.map(x => String(x || '').toLowerCase()) : [];
        const selectedSet = new Set(selected.filter(Boolean));
        // Если пользователь снял всё — считаем, что он не фильтрует (аналог "Все").
        const effectiveSet = selectedSet.size ? selectedSet : new Set(['okd', 'vm', 'okd_container', 'docker']);

        const body = {
          product_id: +this.filterProduct,
          environment_id: +this.filterEnv,
          infra_types: Array.from(effectiveSet),
        };
        const cards = await post('/dashboard/analysis-run', body) || [];
        const unified = (cards || []).map(c => {
          const sizingRow = c.sizing_row != null ? c.sizing_row : (c.sizingRow ?? null);
          if (c.kind === 'container') {
            return {
              kind: 'container',
              card_key: c.card_key,
              infra_type: c.infra_type,
              product_id: c.product_id,
              environment_id: c.environment_id,
              title_code: c.title_code,
              title_name: c.title_name || '',
              service_id: c.service_id,
              load_score: c.load_score,
              has_issues: c.has_issues,
              sizing_row: sizingRow,
              recommendations: c.recommendations || [],
            };
          }
          return {
            kind: 'resource',
            resource_type: c.resource_type,
            resource_id: c.resource_id,
            card_key: c.card_key,
            infra_type: c.infra_type,
            product_id: c.product_id,
            environment_id: c.environment_id,
            title_code: c.title_code,
            title_name: c.title_name || '',
            load_score: c.load_score,
            has_issues: c.has_issues,
            sizing_row: sizingRow,
            recommendations: c.recommendations || [],
          };
        });

        // Фильтр по выбранным типам (на случай, если /analyze вернул больше, чем нужно).
        const filteredUnified = unified.filter(x => effectiveSet.has(String(x?.infra_type || '').toLowerCase()));

        // Сортировка: сначала проблемные, потом по load_score
        filteredUnified.sort((a, b) => {
          if (!!a.has_issues !== !!b.has_issues) return a.has_issues ? -1 : 1;
          return (b.load_score || 0) - (a.load_score || 0);
        });

        this.results = filteredUnified;
        this.analyzed = true;
        // Важно: URL должен зафиксировать run=1, чтобы при возврате назад
        // страница гарантированно восстановила таблицу (через auto-run).
        this._syncUrlReplace();
      } catch (e) { appToast('Ошибка анализа: ' + e.message, { variant: 'error' }); }
      this.loading = false;
    },

    statusInfo(s) { return this.STATUS_ICON[s] || { icon: '?', color: '#9e9e9e', label: s }; },

    /**
     * Число в скобках к подписи рекомендации на дашборде (как Δ в «Управление ресурсами»):
     * VM/OKD — целые, контейнеры — CPU три знака, RAM/диск — два.
     */
    fmtDashboardRecDelta(n, axis, infraType) {
      const infra = String(infraType || '').toLowerCase();
      if (n == null || n === '') return null;
      const x = Number(n);
      if (!Number.isFinite(x) || Math.abs(x) < 1e-9) return null;
      if (infra === 'vm' || infra === 'okd') {
        return String(Math.round(x));
      }
      return axis === 'cpu' ? x.toFixed(3) : x.toFixed(2);
    },

    /** Какое поле sizing_row даёт дельту для статуса правила (add_ram → ram_delta). */
    _dashboardSizingDeltaField(resultStatus) {
      const s = String(resultStatus || '').toLowerCase();
      if (s === 'add_cpu' || s === 'reduce_cpu') return 'cpu_delta';
      if (s === 'add_ram' || s === 'reduce_ram') return 'ram_delta';
      if (s === 'expand_disk' || s === 'plan_disk_shrink') return 'hdd_delta';
      return null;
    },

    _dashboardSizingDeltaAxis(field) {
      if (field === 'cpu_delta') return 'cpu';
      if (field === 'ram_delta') return 'ram';
      if (field === 'hdd_delta') return 'hdd';
      return 'ram';
    },

    /**
     * Текст в списке рекомендаций карточки дашборда: «Увеличить RAM (+0.25)».
     * Берём дельту из той же строки сайзинга, что и блок «Текущий сайзинг» на карточке.
     */
    dashboardRecStatusLabel(rec, card) {
      const base = this.statusInfo(rec?.result_status).label;
      const sizing = card?.sizing_row != null ? card.sizing_row : card?.sizingRow;
      const field = this._dashboardSizingDeltaField(rec?.result_status);
      if (!sizing || !field) return base;
      const raw = sizing[field];
      const axis = this._dashboardSizingDeltaAxis(field);
      const txt = this.fmtDashboardRecDelta(raw, axis, card?.infra_type);
      if (!txt) return base;
      const n = Number(raw);
      const signed = (Number.isFinite(n) && n > 0) ? `+${txt}` : txt;
      return `${base} (${signed})`;
    },

    productName(id) { return this.products.find(p => p.id === id)?.name || '—'; },
    envName(id)     { return this.envs.find(e => e.id === id)?.name || '—'; },

    loadColor(score) {
      if (score > 1.5) return '#b71c1c';
      if (score > 0.8) return '#e53935';
      if (score > 0.5) return '#fb8c00';
      return '#43a047';
    },
    /** Значения из /analyze уже с учётом metric_coeff на бэкенде — только форматирование. */
    formatFormulaCtxValue(k, v) {
      if (typeof v !== 'number') return v;
      return Number(v).toFixed(4);
    },

    /** Подпись диска/storage на карточке дашборда (как на странице ресурса). */
    diskLabelForDashboardInfra(infraType) {
      const infra = String(infraType || '').toLowerCase();
      if (infra === 'vm') return 'HDD (/)';
      if (infra === 'okd' || infra === 'okd_container') return 'Storage';
      return 'HDD';
    },

    /** Формат As-Is на карточке дашборда: VM/OKD — целые, контейнеры — десятичные. */
    fmtDashboardCardSizing(n, kind, infraType) {
      const infra = String(infraType || '').toLowerCase();
      if (n == null || n === '') return '—';
      const x = Number(n);
      if (!Number.isFinite(x)) return '—';
      if (infra === 'vm' || infra === 'okd') {
        return String(Math.ceil(x));
      }
      return kind === 'cpu' ? x.toFixed(3) : x.toFixed(2);
    },
  };
}

/* =========================================================
   Управление ресурсами (As-Is / To-Be)
   ========================================================= */
function pageResourceManagement() {
  return {
    _restoringFromUrl: false,
    filterProduct: '',
    filterEnv: '',
    filterInfras: [],
    onlyWithRecommendations: true,
    products: [],
    envs: [],
    rows: [],
    loading: false,
    loaded: false,
    exportModalOpen: false,
    exportLoading: false,
    exportKind: 'excel',
    exportProgress: '',
    _exportAbort: null,

    get canLoad() {
      return !!(this.filterProduct && this.filterEnv && !this.loading && !this.exportLoading);
    },
    get envEnabled() { return !!this.filterProduct; },
    /** Тип ресурса доступен только после выбора конкретного контура (не «Все контуры»). */
    get infraEnabled() { return !!this.filterEnv; },
    /** Excel / HTML-отчёт: только при выбранном продукте; недоступен во время загрузки или выгрузки. */
    get canExportExcel() {
      return !!this.filterProduct && !this.loading && !this.exportLoading;
    },
    get canExportReport() {
      return this.canExportExcel;
    },
    get exportActionTitle() {
      if (!this.filterProduct) return 'Сначала выберите продукт';
      return 'Выгрузка с учётом фильтров: продукт, контур, тип ресурса, флаг «только с рекомендациями»';
    },
    get exportModalTitle() {
      return this.exportKind === 'report' ? 'Формирование HTML-отчёта' : 'Формирование отчета';
    },

    infraSelectedLabel() {
      const xs = Array.isArray(this.filterInfras) ? this.filterInfras : [];
      const set = new Set(xs.map(x => String(x || '').toLowerCase()).filter(Boolean));
      if (!set.size) return 'Все типы';
      const order = [
        ['okd', 'OKD'],
        ['vm', 'VM'],
        ['okd_container', 'Контейнеры'],
        ['docker', 'Docker'],
      ];
      const labels = order.filter(([k]) => set.has(k)).map(([, l]) => l);
      return labels.join(', ') || 'Все';
    },

    _autoRunFromUrl: false,

    _restoreFromUrl() {
      const nav = Alpine.store('nav');
      const q = nav?.query || {};
      this._restoringFromUrl = true;
      this._autoRunFromUrl = (String(q.run || '').trim() === '1');
      if (q.product != null) this.filterProduct = String(q.product || '');
      if (q.env != null) this.filterEnv = String(q.env || '');
      if (q.onlyRec != null) {
        const s = String(q.onlyRec).toLowerCase();
        this.onlyWithRecommendations = !(s === '0' || s === 'false' || s === 'no');
      }
      if (q.infras != null) {
        const raw = String(q.infras || '');
        const xs = raw
          .split(',')
          .map((x) => String(x || '').trim().toLowerCase())
          .filter(Boolean);
        this.filterInfras = xs;
      }
    },

    _syncUrlReplace() {
      const nav = Alpine.store('nav');
      const infras = Array.isArray(this.filterInfras)
        ? this.filterInfras.map((x) => String(x || '').trim().toLowerCase()).filter(Boolean)
        : [];
      const q = {
        product: this.filterProduct || '',
        env: this.filterEnv || '',
        infras: infras.length ? infras.join(',') : '',
        onlyRec: this.onlyWithRecommendations ? '1' : '0',
        // run=1 означает: «таблица уже была построена; при возврате восстанови её»
        run: this.loaded ? '1' : '0',
      };
      nav.replace('resource-mgmt', { query: q });
    },

    onFiltersChanged() {
      // Нормализация для предсказуемого URL (в т.ч. когда пользователь очищает поля)
      this.filterProduct = String(this.filterProduct || '');
      this.filterEnv = String(this.filterEnv || '');
      if (!this.filterProduct) this.filterEnv = '';
      if (!this.filterEnv) this.filterInfras = [];
      // При смене фильтров прежняя таблица уже не актуальна.
      this.rows = [];
      this.loaded = false;
      this._syncUrlReplace();
    },

    async load() {
      this._restoreFromUrl();
      const [p, e] = await Promise.all([get('/product/'), get('/environment/')]);
      this.products = p;
      this.envs = e;
      // options в <select> появляются после загрузки справочников.
      // Подтверждаем значения модели ПОСЛЕ появления options, иначе select может
      // визуально остаться пустым (особенно при возврате назад).
      const fp = String(this.filterProduct || '');
      const fe = String(this.filterEnv || '');
      const infras = Array.isArray(this.filterInfras) ? this.filterInfras.slice() : [];
      const onlyRec = !!this.onlyWithRecommendations;
      // Иногда одного nextTick недостаточно: <option> из x-for могут появиться
      // уже ПОСЛЕ первого DOM-такта, и тогда <select> визуально остаётся пустым.
      // Делаем подтверждение на втором такте.
      this.$nextTick(() => {
        this.$nextTick(async () => {
          applyValuesTwice(
            this,
            () => {
              this.filterProduct = fp;
              this.filterEnv = fe;
              this.filterInfras = infras;
              this.onlyWithRecommendations = onlyRec;
            },
            {
              rmProduct: fp,
              rmEnv: fe,
            },
          );

          // Если вернулись назад и run=1 — автоматически строим таблицу.
          if (this._autoRunFromUrl && this.filterProduct && this.filterEnv) {
            await this.fetchTable();
          }

          // Только после того как DOM стабилизировался (options появились)
          // и автозагрузка таблицы (если была) завершилась — включаем обработчики @change.
          this._restoringFromUrl = false;
        });
      });
    },

    onProductChange() {
      if (this._restoringFromUrl) return;
      this.filterProduct = String(this.filterProduct || '');
      this.filterEnv = '';
      this.filterInfras = [];
      this._syncUrlReplace();
    },

    onEnvChange() {
      if (this._restoringFromUrl) return;
      this.filterEnv = String(this.filterEnv || '');
      if (!this.filterEnv) {
        this.filterInfras = [];
      } else if (!Array.isArray(this.filterInfras) || this.filterInfras.length === 0) {
        this.filterInfras = ['okd', 'vm'];
      }
      this._syncUrlReplace();
    },

    /** Тело POST /resource-management/table (таблица и Excel используют одни и те же фильтры). */
    buildTableRequestBody() {
      const body = {
        from_ts: null,
        to_ts: null,
        use_latest_analysis_snapshots: true,
        product_id: this.filterProduct ? +this.filterProduct : null,
        environment_id: this.filterEnv ? +this.filterEnv : null,
        only_with_recommendations: !!this.onlyWithRecommendations,
      };
      if (this.infraEnabled) {
        const selected = Array.isArray(this.filterInfras) ? this.filterInfras.map((x) => String(x || '').toLowerCase()) : [];
        const selectedSet = new Set(selected.filter(Boolean));
        const effectiveSet = selectedSet.size ? selectedSet : new Set(['okd', 'vm', 'okd_container', 'docker']);
        body.infra_types = Array.from(effectiveSet);
      } else {
        body.infra_types = null;
      }
      return body;
    },

    async fetchTable() {
      this._syncUrlReplace();
      this.loading = true;
      this.rows = [];
      this.loaded = false;
      try {
        const body = this.buildTableRequestBody();
        this.rows = await post('/resource-management/table', body) || [];
        this.loaded = true;
        // Если таблица пустая, но период/фильтры валидны — вероятно снапшоты ещё не готовы.
        // Бэкенд в этом случае ставит расчёт в очередь, поэтому даём подсказку.
        if (!this.rows || this.rows.length === 0) {
          appToast('Данные ещё считаются (снапшоты). Обновите таблицу позже.', { variant: 'info' });
        }
        // Важно: URL должен зафиксировать run=1, чтобы при возврате назад
        // страница гарантированно восстановила таблицу (через auto-run).
        this._syncUrlReplace();
      } catch (e) {
        appToast('Ошибка: ' + e.message, { variant: 'error' });
      }
      this.loading = false;
    },

    cancelExport() {
      if (this._exportAbort) {
        try {
          this._exportAbort.abort();
        } catch (_) {
          /* ignore */
        }
        this._exportAbort = null;
      }
      this.exportModalOpen = false;
      this.exportLoading = false;
    },

    _isAbortError(e) {
      return (
        (e && e.name === 'AbortError') ||
        (e instanceof DOMException && e.name === 'AbortError') ||
        (e && String(e.message || '').toLowerCase().includes('aborted'))
      );
    },

    /** Excel: запрос данных с сервера в модальном окне; отмена через AbortController. */
    async exportExcel() {
      if (typeof XLSX === 'undefined' || !XLSX.utils || !XLSX.writeFile) {
        appToast('Не удалось загрузить библиотеку для Excel. Проверьте доступ к сети и обновите страницу.', { variant: 'warn' });
        return;
      }
      if (!this.filterProduct) {
        appToast('Сначала выберите продукт', { variant: 'warn' });
        return;
      }
      if (this.exportLoading || this.loading) return;

      this.exportKind = 'excel';
      this.exportProgress = '';
      this.exportModalOpen = true;
      this.exportLoading = true;
      const ac = new AbortController();
      this._exportAbort = ac;

      try {
        const body = this.buildTableRequestBody();
        this.exportProgress = 'Загрузка данных для Excel…';
        const exportRows =
          (await post('/resource-management/table', body, {
            signal: ac.signal,
            timeoutMs: 600000,
          })) || [];

        if (ac.signal.aborted) return;

        const envById = new Map((this.envs || []).map((e) => [Number(e.id), e]));
        const data = exportRows.map((r) => ({
          'Код продукта': r.product_code ?? '',
          'Наименование продукта': r.product_name ?? '',
          'Контур': (() => {
            const eid = r.environment_id == null ? null : Number(r.environment_id);
            const e = eid == null ? null : envById.get(eid);
            if (e) return e.name || e.code || String(eid);
            return eid == null ? '' : String(eid);
          })(),
          'Тип ресурса': r.resource_type ?? '',
          'Наименование ресурса': r.resource_name ?? '',
          'CPU As-Is': r.cpu_as_is,
          'CPU To-Be': r.cpu_to_be,
          'CPU Δ': r.cpu_delta,
          'RAM As-Is (GiB)': r.ram_as_is,
          'RAM To-Be (GiB)': r.ram_to_be,
          'RAM Δ (GiB)': r.ram_delta,
          'HDD As-Is (GiB)': r.hdd_as_is,
          'HDD To-Be (GiB)': r.hdd_to_be,
          'HDD Δ (GiB)': r.hdd_delta,
        }));
        const ws = XLSX.utils.json_to_sheet(data);
        const wb = XLSX.utils.book_new();
        XLSX.utils.book_append_sheet(wb, ws, 'Ресурсы');
        const prod = (this.products || []).find((p) => String(p.id) === String(this.filterProduct));
        const prodSlug = String(prod?.code || prod?.name || this.filterProduct)
          .replace(/[^\w\u0400-\u04FF.-]+/g, '_')
          .slice(0, 48) || 'product';
        const fname = `infraadvisor-resources_${prodSlug}_${new Date().toISOString().slice(0, 10)}.xlsx`;
        XLSX.writeFile(wb, fname);
      } catch (e) {
        if (this._isAbortError(e)) return;
        appToast('Ошибка: ' + (e && e.message ? e.message : String(e)), { variant: 'error' });
      } finally {
        this.exportLoading = false;
        this.exportModalOpen = false;
        this.exportProgress = '';
        this._exportAbort = null;
      }
    },

    _envNameForReport(eid, envById) {
      if (eid == null) return '';
      const e = envById.get(Number(eid));
      return e ? (e.name || e.code || String(eid)) : String(eid);
    },

    _reportFiltersMeta(envById) {
      const fe = String(this.filterEnv || '').trim();
      const envLabel = fe
        ? (this.envs.find((e) => String(e.id) === fe)?.name || fe)
        : 'все';
      return {
        envLabel,
        infraLabel: this.infraSelectedLabel(),
        onlyWithRecommendations: !!this.onlyWithRecommendations,
      };
    },

    async _fetchReportRowDetail(row, catalog, signal) {
      const typ = String(row.resource_card_type || '').toLowerCase();
      const rid = row.resource_card_id;
      if (!typ || rid == null) {
        return { status: 'EMPTY', recommendations: [], chartGroups: [] };
      }
      const q = { infra_type: typ };
      if (typ === 'vm') q.virtual_machine_id = Number(rid);
      if (typ === 'okd') q.okd_id = Number(rid);
      let collectTargetId = null;
      try {
        const qs = Object.entries(q).map(([k, v]) => `${encodeURIComponent(k)}=${encodeURIComponent(String(v))}`).join('&');
        const ct = await api(`/collect-target/resolve?${qs}`, { signal });
        collectTargetId = ct?.collect_target_id ?? null;
      } catch (_) {
        collectTargetId = null;
      }
      let snap = null;
      try {
        const snapQs = { ...q };
        const qs = Object.entries(snapQs).map(([k, v]) => `${encodeURIComponent(k)}=${encodeURIComponent(String(v))}`).join('&');
        snap = await api(`/resource-detail/snapshot?${qs}`, { signal });
      } catch (_) {
        snap = null;
      }
      const status = String(snap?.status || 'EMPTY');
      let recommendations = recommendationsLinesFromSnapshot(snap);
      let fromDate = '';
      let toDate = '';
      if (snap?.analysis_from_ts && snap?.analysis_to_ts) {
        fromDate = String(snap.analysis_from_ts).slice(0, 10);
        toDate = String(snap.analysis_to_ts).slice(0, 10);
      }
      if (status !== 'READY' && recommendations.length === 0) {
        try {
          const body = { infra_type: typ };
          if (typ === 'okd') body.okd_id = Number(rid);
          if (typ === 'vm') body.virtual_machine_id = Number(rid);
          const ar = await post('/analyze-resource', body, { signal });
          recommendations = (ar?.recommendations || []).map(formatRecommendationReportLine).filter(Boolean);
        } catch (_) { /* ignore */ }
      }
      let chartGroups = [];
      if (collectTargetId && fromDate && toDate) {
        try {
          const from = encodeURIComponent(fromDate + 'T00:00:00');
          const to = encodeURIComponent(toDate + 'T23:59:59');
          const metrics = await api(`/metric/?collect_target_id=${collectTargetId}&from_ts=${from}&to_ts=${to}`, { signal });
          const seriesList = metricsToChartSeriesList(metrics, catalog);
          chartGroups = serializeChartGroupsForReport(seriesList, fromDate, toDate);
        } catch (_) {
          chartGroups = [];
        }
      }
      return { status, recommendations, chartGroups, period: fromDate && toDate ? `${fromDate} — ${toDate}` : '' };
    },

    async _fetchReportPayload(body, signal, onProgress) {
      const tableRows = (await post('/resource-management/table', body, {
        signal,
        timeoutMs: 600000,
      })) || [];
      const okdVmRows = tableRows.filter((r) => {
        const t = String(r.resource_card_type || '').toLowerCase();
        return t === 'okd' || t === 'vm';
      });
      if (!okdVmRows.length) return null;

      const [catalog, envs] = await Promise.all([
        api('/metric-catalog/', { signal }),
        this.envs?.length ? Promise.resolve(this.envs) : api('/environment/', { signal }),
      ]);
      const envById = new Map((envs || []).map((e) => [Number(e.id), e]));
      const prod = (this.products || []).find((p) => String(p.id) === String(this.filterProduct));

      const details = {};
      const entries = await mapPool(
        okdVmRows,
        5,
        async (row) => {
          const rowId = buildRmReportRowId(row);
          const eid = row.environment_id ?? row.environmentId;
          const envName = this._envNameForReport(eid, envById);
          const detail = await this._fetchReportRowDetail(row, catalog, signal);
          details[rowId] = detail;
          const searchParts = [
            row.product_code,
            row.product_name,
            envName,
            row.resource_type,
            row.resource_name,
          ];
          return {
            rowId,
            row: {
              ...row,
              environment_name: envName,
            },
            searchText: searchParts.filter(Boolean).join(' '),
          };
        },
        onProgress,
      );

      const okdEntries = entries.filter((e) => String(e.row.resource_card_type || '').toLowerCase() === 'okd');
      const vmEntries = entries.filter((e) => String(e.row.resource_card_type || '').toLowerCase() === 'vm');

      return {
        productName: prod?.name || okdVmRows[0]?.product_name || 'Продукт',
        productCode: prod?.code || '',
        meta: {
          generatedAt: new Date().toLocaleString('ru-RU'),
          ...this._reportFiltersMeta(envById),
        },
        okdEntries,
        vmEntries,
        details,
      };
    },

    _deliverHtmlReport(html, filename) {
      const blob = new Blob([html], { type: 'text/html;charset=utf-8' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = filename;
      a.rel = 'noopener';
      document.body.appendChild(a);
      a.click();
      a.remove();
      window.open(url, '_blank', 'noopener,noreferrer');
      setTimeout(() => URL.revokeObjectURL(url), 120000);
    },

    /** HTML-отчёт: те же фильтры, что Excel; только группы OKD и VM. */
    async exportReport() {
      if (typeof buildRmReportHtml !== 'function') {
        appToast('Не загружен модуль отчёта (rm-report.js). Обновите страницу.', { variant: 'warn' });
        return;
      }
      if (!this.filterProduct) {
        appToast('Сначала выберите продукт', { variant: 'warn' });
        return;
      }
      if (this.exportLoading || this.loading) return;

      this.exportKind = 'report';
      this.exportProgress = 'Загрузка таблицы…';
      this.exportModalOpen = true;
      this.exportLoading = true;
      const ac = new AbortController();
      this._exportAbort = ac;

      try {
        const body = this.buildTableRequestBody();
        const vm = this;
        const payload = await this._fetchReportPayload(body, ac.signal, (done, total) => {
          vm.exportProgress = `Загрузка ресурсов: ${done} из ${total}…`;
        });
        if (ac.signal.aborted) return;
        if (!payload) {
          appToast('Нет данных OKD/VM для отчёта по выбранным фильтрам.', { variant: 'info' });
          return;
        }

        vm.exportProgress = 'Подготовка HTML…';
        let chartJsInline = null;
        try {
          const r = await fetch('/vendor/chart.min.js', { signal: ac.signal });
          if (r.ok) chartJsInline = await r.text();
        } catch (_) {
          chartJsInline = null;
        }
        const html = buildRmReportHtml(
          payload,
          chartJsInline,
          'https://cdn.jsdelivr.net/npm/chart.js@4.4.1/dist/chart.umd.min.js',
        );
        const prodSlug = String(payload.productCode || payload.productName || this.filterProduct)
          .replace(/[^\w\u0400-\u04FF.-]+/g, '_')
          .slice(0, 48) || 'product';
        const fname = `infraadvisor-report_${prodSlug}_${new Date().toISOString().slice(0, 10)}.html`;
        this._deliverHtmlReport(html, fname);
      } catch (e) {
        if (this._isAbortError(e)) return;
        appToast('Ошибка: ' + (e && e.message ? e.message : String(e)), { variant: 'error' });
      } finally {
        this.exportLoading = false;
        this.exportModalOpen = false;
        this.exportProgress = '';
        this._exportAbort = null;
      }
    },

    fmtCpu(v) {
      if (v == null || v === '') return '—';
      const n = Number(v);
      if (Number.isNaN(n)) return '—';
      return n.toFixed(3);
    },

    fmtGiB(v) {
      if (v == null || v === '') return '—';
      const n = Number(v);
      if (Number.isNaN(n)) return '—';
      return n.toFixed(2);
    },

    /** Для VM и OKD namespace в таблице показываем целые ядра/GiB. */
    _rowIsVmOrNs(r) {
      const t = String(r?.resource_card_type || '').toLowerCase();
      return t === 'vm' || t === 'okd';
    },
    fmtRmCpu(r, field) {
      const v = r ? r[field] : null;
      if (v == null || v === '') return '—';
      const n = Number(v);
      if (!Number.isFinite(n)) return '—';
      if (this._rowIsVmOrNs(r)) return String(Math.round(n));
      return n.toFixed(3);
    },
    fmtRmGiB(r, field) {
      const v = r ? r[field] : null;
      if (v == null || v === '') return '—';
      const n = Number(v);
      if (!Number.isFinite(n)) return '—';
      if (this._rowIsVmOrNs(r)) return String(Math.round(n));
      return n.toFixed(2);
    },

    deltaClass(d) {
      const n = Number(d);
      if (Number.isNaN(n) || Math.abs(n) < 1e-6) return '';
      return n > 0 ? 'rm-delta--up' : 'rm-delta--down';
    },

    /** Переход на карточку ресурса (как клик по строке на странице «Ресурсы»). */
    openResourceCard(r) {
      const t = r.resource_card_type;
      const id = r.resource_card_id;
      if (t == null || String(t).trim() === '' || id == null) return;
      const typ = String(t).trim().toLowerCase();
      // У контейнера тот же id в разных контурах — без env карточка может открыть «не тот» контур.
      if (typ === 'container') {
        // Тот же service_id в разных контурах; без env бэкенд отдаёт «первый попавшийся» JOIN.
        const fe = String(this.filterEnv || '').trim();
        const fp = String(this.filterProduct || '').trim();
        const eid = r.environment_id ?? r.environmentId;
        const pid = r.product_id ?? r.productId;
        // В sizing_row из снапшота environment_id иногда устаревший/ошибочный; таблица всегда по фильтрам —
        // если продукт и контур выбраны на странице, берём их, а не поле строки.
        const envStr =
          fe ||
          (eid != null && String(eid).trim() !== '' ? String(eid).trim() : '');
        const prodStr =
          fp ||
          (pid != null && String(pid).trim() !== '' ? String(pid).trim() : '');
        const q = {};
        if (envStr) q.env = envStr;
        if (prodStr) q.product = prodStr;
        Alpine.store('nav').goResource(typ, id, null, null, Object.keys(q).length ? q : undefined);
        return;
      }
      Alpine.store('nav').goResource(typ, id);
    },
  };
}

/* =========================================================
   Services
   ========================================================= */
function pageServices() {
  return {
    tab: 'containers', // apps | okd | vm | containers
    services: [], products: [], envs: [],
    okdRows: [], vmRows: [], pecs: [],
    filtered: [],
    filterProduct: '', filterEnv: '',

    _restoreFromUrl() {
      const nav = Alpine.store('nav');
      const q = nav?.query || {};
      const tab = String(q.tab || '').trim();
      if (tab) this.tab = tab;
      // Исторически в разных местах URL использовали разные имена ключей.
      // Чтобы при переходах (в т.ч. из карточки ресурса) фильтры в селектах совпадали с фактической фильтрацией,
      // принимаем оба варианта: product/env и product_id/environment_id.
      const qp = (q.product != null && String(q.product).trim() !== '')
        ? q.product
        : (q.product_id != null ? q.product_id : '');
      this.filterProduct = String(qp || this.filterProduct || '');
      // Для apps контур не выбирается
      if (this.tab === 'apps') {
        this.filterEnv = '';
      } else {
        const qe = (q.env != null && String(q.env).trim() !== '')
          ? q.env
          : (q.environment_id != null ? q.environment_id : '');
        this.filterEnv = String(qe || this.filterEnv || '');
      }
    },

    _syncUrlReplace() {
      const nav = Alpine.store('nav');
      const q = {
        tab: this.tab || '',
        product: this.filterProduct || '',
        env: (this.tab === 'apps') ? '' : (this.filterEnv || ''),
      };
      nav.replace('services', { query: q });
    },

    async load() {
      this._restoreFromUrl();
      const [svcs, prods, envs, okd, vm, pec] = await Promise.all([
        get('/service/'), get('/product/'), get('/environment/'),
        get('/okd/'), get('/virtual-machine/'), get('/product-env-config/'),
      ]);
      this.services = svcs;
      this.products = prods;
      this.envs     = envs;
      this.okdRows  = okd;
      this.vmRows   = vm;
      this.pecs     = pec;
      this.applyFilter();
    },

    setTab(t) {
      this.tab = t;
      if (t === 'apps') {
        this.filterEnv = '';
      }
      this._syncUrlReplace();
      this.applyFilter();
    },

    onProductChange(val) {
      this.filterProduct = '' + (val ?? '');
      if (this.tab !== 'apps') this.filterEnv = '';
      this._syncUrlReplace();
      this.applyFilter();
    },

    onEnvChange(val) {
      if (this.tab === 'apps') return;
      this.filterEnv = '' + (val ?? '');
      this._syncUrlReplace();
      this.applyFilter();
    },

    applyFilter() {
      const fp = this.filterProduct ? String(this.filterProduct) : '';
      const fe = this.filterEnv ? String(this.filterEnv) : '';
      if (this.tab === 'okd') {
        this.filtered = (this.okdRows || []).filter(o =>
          (!fp || String(o.product_id ?? '') === fp) &&
          (!fe || String(o.environment_id ?? '') === fe)
        );
        return;
      }
      if (this.tab === 'vm') {
        this.filtered = (this.vmRows || []).filter(v =>
          (!fp || String(v.product_id ?? '') === fp) &&
          (!fe || String(v.environment_id ?? '') === fe)
        );
        return;
      }
      if (this.tab === 'apps') {
        this.filtered = (this.pecs || []).filter(c =>
          (!fp || String(c.product_id ?? '') === fp)
        );
        return;
      }
      // containers
      // "Все контуры": filterEnv пустой → показываем все строки (у каждой строки есть environment_id/контур).
      this.filtered = (this.services || []).filter(s =>
        s.infra_type !== 'keycloak' &&
        (!fp || String(s.product_id ?? '') === fp) &&
        (!fe || String(s.environment_id ?? '') === fe)
      );
    },

    productName(id) { return this.products.find(p => p.id === id)?.name || '—'; },
    envName(id)     { return this.envs.find(e => e.id === id)?.name || '—'; },
    productCode(id) { return this.products.find(p => p.id === id)?.code || ('p' + id); },
    envCode(id)     { return this.envs.find(e => e.id === id)?.code || ('e' + id); },
  };
}

/* =========================================================
   Resource Detail (replaces service-detail)
   ========================================================= */
function pageResourceDetail() {
  const today = utcCalendarIsoDateDaysOffset(0);
  const ago30 = utcCalendarIsoDateDaysOffset(-30);
  const type0 = Alpine.store('nav').resourceType;
  const navF = Alpine.store('nav').fromDate;
  const navT = Alpine.store('nav').toDate;
  const isVmOkd = type0 === 'vm' || type0 === 'okd';

  return {
    service: null, // keep name for template reuse
    products: [], envs: [],
    chartGroups: [],
    /** Плоский список рядов метрик (для справки «Метрики за период»). */
    chartSeries: [],
    recommendations: [],
    /** Порядок сработавших правил из снэпшота БД (левая колонка); пусто — смотрим recommendations. */
    triggeredRules: [],
    /** Победители по осям из снэпшота БД (пояснение справа). */
    winnerRules: [],
    /** Агрегаты метрик, сохранённые в снэпшоте (справка). */
    metricContext: {},
    /** Строка As-Is / To-Be / Delta из страницы «Управление ресурсами» (чтобы цифры совпадали 1-в-1). */
    sizingRow: null,
    /** Статус снапшота (READY/QUEUED) для VM/OKD и контейнера с единым снэпшотом. */
    snapshotStatus: null,
    /** Период последнего загруженного снапшота (для сравнения с выбранными датами). */
    snapshotAnchorFrom: null,
    snapshotAnchorTo: null,
    /** Полный список агрегатов метрик за период (серым, для справки). */
    allMetricStats: [],
    hasIssues: false,
    loadScore: 0,
    loading: true,
    reloading: false,
    _cat: [],
    _instances: [],
    _collectTargetId: null,

    // VM/OKD: даты пустые → запрос «последнего» снапшота; контейнер — 30 дней по умолчанию
    fromDate: isVmOkd ? (navF || '') : (navF || ago30),
    toDate: isVmOkd ? (navT || '') : (navT || today),

    STATUS_ICON: {
      add_cpu:         { icon: '▲', color: '#e53935', label: 'Увеличить CPU'     },
      reduce_cpu:      { icon: '▼', color: '#43a047', label: 'Снизить CPU'       },
      add_ram:         { icon: '▲', color: '#fb8c00', label: 'Увеличить RAM'     },
      reduce_ram:      { icon: '▼', color: '#66bb6a', label: 'Снизить RAM'       },
      expand_disk:     { icon: '▲', color: '#8e24aa', label: 'Расширить диск'    },
      plan_disk_shrink:{ icon: '◁', color: '#7b1fa2', label: 'Диск: следующий цикл' },
      gate:            { icon: '⛔', color: '#c62828', label: 'Gate (проверка)'   },
      ok:              { icon: '✓', color: '#26a69a', label: 'Норма'             },
      overload:        { icon: '!', color: '#b71c1c', label: 'Перегрузка'        },
      security_review: { icon: '⚠', color: '#f57f17', label: 'Проверить безоп.' },
    },

    /** Период на карточке отличается от периода снапшота — показан пересчёт без записи в БД. */
    get livePreviewMode() {
      const t = Alpine.store('nav').resourceType;
      if (t === 'vm' || t === 'okd') {
        if (!this.snapshotAnchorFrom || !this.snapshotAnchorTo) return false;
        return this.fromDate !== this.snapshotAnchorFrom || this.toDate !== this.snapshotAnchorTo;
      }
      if (t === 'container' && this._useResourceDetailSnapshot()) {
        if (!this.snapshotAnchorFrom || !this.snapshotAnchorTo) return false;
        return this.fromDate !== this.snapshotAnchorFrom || this.toDate !== this.snapshotAnchorTo;
      }
      return false;
    },

    /** Карточка контейнера с тем же API снэпшота, что VM/OKD (okd_container / docker / keycloak). */
    _useResourceDetailSnapshot() {
      if (Alpine.store('nav').resourceType !== 'container' || !this.service) return false;
      const i = String(this.service.infra_type || '').toLowerCase();
      return i === 'okd_container' || i === 'docker' || i === 'keycloak';
    },

    async load() {
      this.loading = true;
      const type = Alpine.store('nav').resourceType;
      const rid = Alpine.store('nav').resourceId;
      if (!type || !rid) { this.loading = false; return; }
      try {
        const [cat, prods, envs] = await Promise.all([
          get('/metric-catalog/'),
          get('/product/'),
          get('/environment/'),
        ]);
        this._cat     = cat;
        this.products = prods;
        this.envs     = envs;
        // Сброс панели рекомендаций: иначе при смене ресурса на мгновение видны чужие sizing/recs.
        this.sizingRow = null;
        this.recommendations = [];
        this.triggeredRules = [];
        this.winnerRules = [];
        this.metricContext = {};
        this.hasIssues = false;
        this.loadScore = 0;

        if (type === 'container') {
          // Важно: один и тот же container.id существует в нескольких контурах (environment_id),
          // и replic_count зависит от контура. Поэтому, если env передан в URL — берём именно его.
          const q = Alpine.store('nav')?.query || {};
          const env = (q && q.env != null && String(q.env).trim() !== '') ? String(q.env).trim() : '';
          const url = env ? (`/service/${rid}?environment_id=${encodeURIComponent(env)}`) : (`/service/${rid}`);
          this.service = await get(url);
          // Для контейнера collect_target зависит от контура (okd_id).
          // Берём тот, который соответствует environment_id сервиса, чтобы метрики «за период»
          // и рекомендации считались по одному и тому же контексту.
          try {
            const pid = this.service?.product_id;
            const eid = this.service?.environment_id;
            if (pid != null && eid != null) {
              const ct = await get(`/collect-target/resolve?infra_type=okd_container&container_id=${encodeURIComponent(this.service.id)}&product_id=${encodeURIComponent(pid)}&environment_id=${encodeURIComponent(eid)}`);
              this._collectTargetId = ct?.collect_target_id ?? null;
            } else {
              this._collectTargetId = null;
            }
          } catch (_) {
            this._collectTargetId = null;
          }
        } else if (type === 'vm') {
          const vmId = Number(rid);
          const vms = await get('/virtual-machine/');
          const vm = (vms || []).find(v => Number(v.id) === vmId) || null;
          this.service = {
            id: vmId,
            code: vm?.host_name || vm?.ip || ('vm-' + vmId),
            name: vm?.host_name || vm?.ip || '',
            infra_type: 'vm',
            product_id: vm?.product_id,
            environment_id: vm?.environment_id,
          };
          const ct = await get(`/collect-target/resolve?infra_type=vm&virtual_machine_id=${vmId}`);
          this._collectTargetId = ct?.collect_target_id ?? null;
        } else if (type === 'okd') {
          const okdId = Number(rid);
          const okds = await get('/okd/');
          const okd = (okds || []).find(o => Number(o.id) === okdId) || null;
          this.service = {
            id: okdId,
            code: okd?.namespace || ('okd-' + okdId),
            name: okd?.namespace || '',
            infra_type: 'okd',
            product_id: okd?.product_id,
            environment_id: okd?.environment_id,
          };
          const ct = await get(`/collect-target/resolve?infra_type=okd&okd_id=${okdId}`);
          this._collectTargetId = ct?.collect_target_id ?? null;
        } else if (type === 'app') {
          const pecId = Number(rid);
          const pecs = await get('/product-env-config/');
          const pec = (pecs || []).find(p => Number(p.id) === pecId) || null;
          const p = this.products.find(x => x.id === pec?.product_id);
          const e = this.envs.find(x => x.id === pec?.environment_id);
          const code = (p?.code && e?.code) ? (p.code + '-' + e.code) : ('app-' + pecId);
          this.service = {
            id: pecId,
            code,
            name: code,
            infra_type: 'app',
            product_id: pec?.product_id,
            environment_id: pec?.environment_id,
          };
          this._collectTargetId = null;
        } else {
          this.service = null;
        }

        // VM/OKD и контейнер с единым снэпшотом: сначала снапшот (период + рекомендации), затем метрики.
        if (type === 'vm' || type === 'okd') {
          await this._loadSnapshot();
          await this._loadMetrics();
        } else if (type === 'container' && this._useResourceDetailSnapshot()) {
          await this._loadSnapshot();
          await this._loadMetrics();
          const st = String(this.snapshotStatus || '');
          const hasSnapData =
            st === 'READY' &&
            ((this.recommendations && this.recommendations.length) || this.sizingRow);
          if (!hasSnapData && st !== 'QUEUED') {
            await this._loadRecommendations();
          }
          if (type === 'container' && !this.sizingRow) {
            await this._loadSizingRow();
          }
        } else {
          await this._loadMetrics();
          await this._loadRecommendations();
          if (type === 'container' && !this.sizingRow) {
            await this._loadSizingRow();
          }
        }
      } catch (e) {
        console.error(e);
      } finally {
        // Сначала снимаем loading — Alpine рендерит canvas-элементы,
        // затем в nextTick строим графики
        this.loading = false;
        this.$nextTick(() => this._buildCharts());
      }
    },

    async reload() {
      if (!this.service) return;
      this.reloading = true;
      this._instances.forEach(c => c.destroy());
      this._instances = [];
      this.chartGroups = [];
      this.chartSeries = [];
      try {
        this.sizingRow = null;
        const type = Alpine.store('nav').resourceType;
        if (type === 'vm' || type === 'okd') {
          const anchorMatch =
            this.snapshotAnchorFrom &&
            this.snapshotAnchorTo &&
            this.fromDate === this.snapshotAnchorFrom &&
            this.toDate === this.snapshotAnchorTo;
          if (anchorMatch) {
            await this._loadSnapshot();
            await this._loadMetrics();
          } else {
            await this._loadLiveResourcePreview();
            await this._loadMetrics();
          }
        } else if (type === 'container' && this._useResourceDetailSnapshot()) {
          const anchorMatch =
            this.snapshotAnchorFrom &&
            this.snapshotAnchorTo &&
            this.fromDate === this.snapshotAnchorFrom &&
            this.toDate === this.snapshotAnchorTo;
          const infra = String(this.service?.infra_type || '').toLowerCase();
          if (anchorMatch) {
            await this._loadSnapshot();
            await this._loadMetrics();
            const st = String(this.snapshotStatus || '');
            const hasSnapData =
              st === 'READY' &&
              ((this.recommendations && this.recommendations.length) || this.sizingRow);
            if (!hasSnapData && st !== 'QUEUED') {
              await this._loadRecommendations();
            }
          } else if (infra === 'okd_container') {
            await this._loadLiveContainerPreview();
            await this._loadMetrics();
          } else {
            await this._loadMetrics();
            await this._loadRecommendations();
          }
          if (type === 'container' && !this.sizingRow) {
            await this._loadSizingRow();
          }
        } else {
          await this._loadMetrics();
          await this._loadRecommendations();
          if (type === 'container' && !this.sizingRow) {
            await this._loadSizingRow();
          }
        }
      } catch (e) {
        console.error(e);
        appToast('Ошибка: ' + (e && e.message ? e.message : String(e)), { variant: 'error' });
      } finally {
        this.reloading = false;
        this.$nextTick(() => this._buildCharts());
      }
    },

    /**
     * As-Is / To-Be / Δ для правой колонки.
     *
     * <p>Контейнер OKD: основной источник — поле {@code sizing_row} в ответе {@code POST /analyze}
     * (тот же контекст и список правил, что слева). Этот метод — запасной путь для старых бэкендов
     * и для типов, где анализ не отдаёт строку.
     *
     * <p>VM / namespace: строка приходит из снапшота / предпросмотра, сюда обычно не попадаем.
     */
    async _loadSizingRow() {
      const type = Alpine.store('nav').resourceType;
      const rid = Alpine.store('nav').resourceId;
      if (!type || rid == null || !this.service) {
        this.sizingRow = null;
        return;
      }
      // Для продуктов/контуров без привязки к sizing-таблице — просто не показываем правый блок.
      if (!this.service.product_id || !this.service.environment_id) {
        this.sizingRow = null;
        return;
      }

      const infraType = String(this.service.infra_type || '').toLowerCase();
      const infraTypes =
        type === 'container' ? ['okd_container']
        : infraType === 'vm' ? ['vm']
        : infraType === 'okd' ? ['okd']
        : null;
      if (!infraTypes) {
        this.sizingRow = null;
        return;
      }

      try {
        const isVmOkdSizing = infraType === 'vm' || infraType === 'okd';
        const body = {
          product_id: this.service.product_id,
          environment_id: this.service.environment_id,
          infra_types: infraTypes,
          only_with_recommendations: false,
        };
        if (isVmOkdSizing) {
          body.from_ts = null;
          body.to_ts = null;
          body.use_latest_analysis_snapshots = true;
        } else {
          body.from_ts = this.fromDate + 'T00:00:00';
          body.to_ts = this.toDate + 'T23:59:59';
        }
        const rows = (await post('/resource-management/table', body)) || [];
        const wantType = (type === 'container') ? 'container' : String(type);
        const wantId = Number(rid);
        this.sizingRow =
          rows.find(r => String(r.resource_card_type || '') === wantType && Number(r.resource_card_id) === wantId)
          || null;
      } catch (e) {
        console.error('resource-management/table error', e);
        this.sizingRow = null;
      }
    },

    /**
     * Единый источник данных для карточки VM/OKD: рекомендации + sizing одной пачкой.
     *
     * Если снапшота ещё нет — API вернёт status=QUEUED, и UI покажет «данные готовятся».
     */
    async _loadSnapshot() {
      const type = Alpine.store('nav').resourceType;
      const rid = Alpine.store('nav').resourceId;
      this.snapshotStatus = null;
      this.triggeredRules = [];
      this.winnerRules = [];
      this.metricContext = {};
      if (!type || rid == null) return;
      if (type !== 'vm' && type !== 'okd' && !(type === 'container' && this._useResourceDetailSnapshot())) return;
      // Дашборд читает последний снэпшот (без точного окна). Раньше карточка всегда слала «30 дней» с
      // локальным календарём → другие from_ts/to_ts в UTC, чем у воркера → не находился analysis_run,
      // гонка «READY без строки в resource_analysis_snapshot» или расхождение с дашбордом.
      const navQ = Alpine.store('nav')?.query || {};
      const explicitPeriodInUrl =
        navQ.from &&
        navQ.to &&
        String(navQ.from).trim() !== '' &&
        String(navQ.to).trim() !== '';
      const containerPreferLatestSnapshot =
        type === 'container' && this._useResourceDetailSnapshot() && !explicitPeriodInUrl;
      try {
        const q = { infra_type: type === 'container' ? String(this.service?.infra_type || '').toLowerCase() : type };
        if (type === 'vm') q.virtual_machine_id = Number(rid);
        if (type === 'okd') q.okd_id = Number(rid);
        if (type === 'container') {
          q.service_id = Number(rid);
          q.product_id = this.service.product_id;
          q.environment_id = this.service.environment_id;
          if (this._collectTargetId) q.collect_target_id = this._collectTargetId;
        }
        if (this.fromDate && this.toDate && !containerPreferLatestSnapshot) {
          q.from_ts = this.fromDate + 'T00:00:00';
          q.to_ts = this.toDate + 'T23:59:59';
        }
        const qs = Object.entries(q).map(([k, v]) => `${encodeURIComponent(k)}=${encodeURIComponent(String(v))}`).join('&');
        const r = await get('/resource-detail/snapshot?' + qs);
        this.snapshotStatus = r?.status || null;
        const tr = r?.triggered_rules != null ? r.triggered_rules : r?.triggeredRules;
        const wr = r?.winner_rules != null ? r.winner_rules : r?.winnerRules;
        const mc = r?.metric_context != null ? r.metric_context : r?.metricContext;
        if (Array.isArray(tr)) this.triggeredRules = tr;
        if (Array.isArray(wr)) this.winnerRules = wr;
        if (mc && typeof mc === 'object') this.metricContext = mc;
        if (r?.analysis_from_ts && r?.analysis_to_ts) {
          this.snapshotAnchorFrom = String(r.analysis_from_ts).slice(0, 10);
          this.snapshotAnchorTo = String(r.analysis_to_ts).slice(0, 10);
          if (containerPreferLatestSnapshot) {
            this.fromDate = this.snapshotAnchorFrom;
            this.toDate = this.snapshotAnchorTo;
          } else {
            const nav = Alpine.store('nav');
            if (!nav.fromDate || !nav.toDate) {
              this.fromDate = this.snapshotAnchorFrom;
              this.toDate = this.snapshotAnchorTo;
            }
          }
        }
        if (String(r?.status || '') === 'READY') {
          const recsFlat = Array.isArray(tr) && tr.length
            ? tr.map(x => x.recommendation != null ? x.recommendation : x)
            : (r?.recommendations || []);
          this.recommendations = recsFlat;
          this.hasIssues       = !!(r?.has_issues != null ? r.has_issues : r?.hasIssues);
          this.loadScore       = +Number(r?.load_score != null ? r.load_score : r?.loadScore || 0);
          this.sizingRow       = r?.sizing_row != null ? r.sizing_row : (r?.sizingRow || null);
        } else {
          this.recommendations = [];
          this.hasIssues       = false;
          this.loadScore       = 0;
          this.sizingRow       = null;
          if (r?.analysis_from_ts && r?.analysis_to_ts && (!this.fromDate || !this.toDate)) {
            this.fromDate = String(r.analysis_from_ts).slice(0, 10);
            this.toDate = String(r.analysis_to_ts).slice(0, 10);
          }
          // Не спамим тостами при автообновлении — только при ручном reload (reloading=true).
          if (this.reloading) {
            appToast('Снапшот анализа ещё считается. Обновите страницу чуть позже.', { variant: 'info' });
          }
        }
      } catch (e) {
        console.error('snapshot error', e);
        this.snapshotStatus = null;
        this.sizingRow = null;
      }
    },

    /** Предпросмотр контейнера OKD за другой период — без записи в таблицу снэпшотов. */
    async _loadLiveContainerPreview() {
      const rid = Alpine.store('nav').resourceId;
      if (!this.service?.product_id || !this.service?.environment_id || rid == null) return;
      if (!this.fromDate || !this.toDate) {
        appToast('Укажите период «с» и «по».', { variant: 'warn' });
        return;
      }
      try {
        const body = {
          from_ts: this.fromDate + 'T00:00:00',
          to_ts: this.toDate + 'T23:59:59',
          infra_type: 'okd_container',
          service_id: Number(rid),
          product_id: this.service.product_id,
          environment_id: this.service.environment_id,
        };
        if (this._collectTargetId) body.collect_target_id = this._collectTargetId;
        const r = await post('/analyze-resource-preview', body);
        this.snapshotStatus = 'READY';
        this.triggeredRules = [];
        this.winnerRules = [];
        this.metricContext = {};
        this.recommendations = r?.recommendations || [];
        this.hasIssues = !!(r?.has_issues != null ? r.has_issues : r?.hasIssues);
        this.loadScore = +Number(r?.load_score != null ? r.load_score : r?.loadScore || 0);
        this.sizingRow = r?.sizing_row != null ? r.sizing_row : (r?.sizingRow || null);
      } catch (e) {
        console.error('analyze-resource-preview (container) error', e);
        appToast('Ошибка пересчёта: ' + (e && e.message ? e.message : String(e)), { variant: 'error' });
      }
    },

    /** Пересчёт правил и sizing за выбранный период без сохранения снапшота (тот же движок, что и воркер). */
    async _loadLiveResourcePreview() {
      const type = Alpine.store('nav').resourceType;
      const rid = Alpine.store('nav').resourceId;
      if (!type || rid == null || (type !== 'vm' && type !== 'okd')) return;
      if (!this.fromDate || !this.toDate) {
        appToast('Укажите период «с» и «по».', { variant: 'warn' });
        return;
      }
      try {
        const body = {
          from_ts: this.fromDate + 'T00:00:00',
          to_ts: this.toDate + 'T23:59:59',
          infra_type: type,
        };
        if (type === 'okd') body.okd_id = Number(rid);
        if (type === 'vm') body.virtual_machine_id = Number(rid);
        const r = await post('/analyze-resource-preview', body);
        this.snapshotStatus = 'READY';
        this.recommendations = r?.recommendations || [];
        this.hasIssues = !!r?.has_issues;
        this.loadScore = +Number(r?.load_score || 0);
        this.sizingRow = r?.sizing_row || null;
      } catch (e) {
        console.error('analyze-resource-preview error', e);
        appToast('Ошибка пересчёта: ' + (e && e.message ? e.message : String(e)), { variant: 'error' });
      }
    },

    firstRecByStatus(statuses) {
      const set = new Set((statuses || []).map(s => String(s || '')));
      const hit = (this.recommendations || []).find(r => set.has(String(r.result_status || ''))) || null;
      return hit;
    },

    _recDimByMethodology(code) {
      const c = String(code || '').trim();
      // Должно совпадать с бэкендом: ResourceSizingCalculator.dimension(...)
      if (!c) return null;
      if ([
        'R-SVC-CPU-UP-01', 'R-SVC-CPU-UP-02', 'R-SVC-CPU-DOWN-01',
        'R-VM-CPU-UP-01', 'R-VM-CPU-UP-02', 'R-VM-CPU-DOWN-01',
        'R-NS-CPU-UP-01', 'R-NS-CPU-DOWN-01',
      ].includes(c)) return 'cpu';
      if ([
        'R-SVC-RAM-UP-01', 'R-SVC-RAM-UP-02', 'R-SVC-RAM-DOWN-01',
        'R-VM-RAM-UP-01', 'R-VM-RAM-UP-02', 'R-VM-RAM-DOWN-01',
        'R-NS-RAM-UP-01', 'R-NS-RAM-DOWN-01',
      ].includes(c)) return 'ram';
      if ([
        'R-SVC-EPH-UP-01', 'R-SVC-EPH-DOWN-01',
        'R-VM-DISK-UP-01', 'R-VM-DISK-UP-02', 'R-VM-DISK-DOWN-01',
        'R-NS-STOR-UP-01', 'R-NS-STOR-DOWN-01',
      ].includes(c)) return 'disk';
      return null;
    },

    /**
     * Даунсайз с непустым blocked_by не участвует в sizing (ResourceSizingCalculator.blockedDownSizing):
     * VM, контейнер OKD (R-SVC-*-DOWN) и квоты namespace (R-NS-*-DOWN).
     */
    _isBlockedDownSizingRec(rec) {
      const code = String(rec?.methodology_code || '').trim();
      const downCodes = new Set([
        'R-VM-CPU-DOWN-01', 'R-VM-RAM-DOWN-01', 'R-VM-DISK-DOWN-01',
        'R-SVC-CPU-DOWN-01', 'R-SVC-RAM-DOWN-01', 'R-SVC-EPH-DOWN-01',
        'R-NS-CPU-DOWN-01', 'R-NS-RAM-DOWN-01', 'R-NS-STOR-DOWN-01',
      ]);
      if (!downCodes.has(code)) return false;
      const blocked = rec?.blocked_by ?? rec?.blockedBy;
      return Array.isArray(blocked) && blocked.length > 0;
    },

    winnerRecByDim(dim) {
      const want = String(dim || '').trim().toLowerCase();
      if (!want) return null;
      const wlist = this.winnerRules || [];
      if (wlist.length) {
        const hit = wlist.find(w => String(w.axis || '').trim().toLowerCase() === want);
        if (hit) {
          const rec = hit.recommendation != null ? hit.recommendation : hit;
          if (rec) return rec;
        }
      }
      const recs = (this.recommendations || [])
        .filter(r => this._recDimByMethodology(r.methodology_code) === want)
        // Заблокированный даунсайз не влияет на To-Be/Δ; не подмешиваем его в пояснение справа.
        .filter(r => !this._isBlockedDownSizingRec(r));
      if (!recs.length) return null;
      // Как на бэке: победитель — минимальный rule_id (самое "главное" правило для измерения).
      // Это гарантирует, что справа поясняем именно то, что легло в sizingRow.
      let best = recs[0];
      for (const r of recs) {
        const a = Number(best.rule_id ?? best.ruleId ?? 0);
        const b = Number(r.rule_id ?? r.ruleId ?? 0);
        if (b > 0 && (a <= 0 || b < a)) best = r;
      }
      return best;
    },

    fmtMaybe(n, digits) {
      if (n == null || n === '') return '—';
      const x = Number(n);
      if (!Number.isFinite(x)) return '—';
      return x.toFixed(digits);
    },

    mibToGb(mib) {
      const n = Number(mib);
      if (!Number.isFinite(n)) return null;
      return n / 1024.0;
    },
    fmtMib(mib) {
      const n = Number(mib);
      if (!Number.isFinite(n)) return '—';
      return String(Math.round(n));
    },
    fmtApproxGbFromMib(mib, digits = 2) {
      const gb = this.mibToGb(mib);
      if (gb == null) return '—';
      return `≈ ${gb.toFixed(digits)} GiB`;
    },

    /** VM и OKD namespace: в карточке (кроме графиков) показываем целые ядра/GiB. */
    fmtCardSizing(n, kind) {
      const infra = String(this.service?.infra_type || '').toLowerCase();
      if (n == null || n === '') return '—';
      const x = Number(n);
      if (!Number.isFinite(x)) return '—';
      if (infra === 'vm' || infra === 'okd') {
        // Дельты и текущие значения для VM/namespace показываем целыми по правилу ceil.
        return String(Math.ceil(x));
      }
      return kind === 'cpu' ? x.toFixed(3) : x.toFixed(2);
    },

    deltaTextClass(d) {
      const n = Number(d);
      if (!Number.isFinite(n) || Math.abs(n) < 1e-9) return '';
      return n > 0 ? 'rm-delta--up' : 'rm-delta--down';
    },

    hasNonZeroDelta(d) {
      const n = Number(d);
      return Number.isFinite(n) && Math.abs(n) >= 1e-9;
    },

    /**
     * Слева в списке есть правило по этой оси (CPU/RAM/disk). Нужно, чтобы справа не пропадала строка Δ,
     * если бэкенд обнулил дельту политикой выравнивания, а сработавшее правило всё ещё показывается.
     */
    hasRecForSizingDim(dim) {
      const want = String(dim || '').trim().toLowerCase();
      if (!want) return false;
      return (this.recommendations || []).some(
        r => this._recDimByMethodology(r.methodology_code) === want,
      );
    },

    /** Строка «Предложение (Δ)»: показываем, если дельта не ноль или по оси есть сработавшее правило. */
    showSizingDeltaForDim(delta, dim) {
      if (this.hasNonZeroDelta(delta)) return true;
      return this.hasRecForSizingDim(String(dim || '').toLowerCase());
    },

    /**
     * Блок «Как считали»: тот же критерий, плюс нужен «победитель» (из API или fallback по rule_id, как winnerRecByDim).
     */
    showSizingExplainForDim(dim) {
      const want = String(dim || '').trim().toLowerCase();
      if (!want || !this.sizingRow) return false;
      const delta =
        want === 'cpu'
          ? this.sizingRow.cpu_delta
          : want === 'ram'
            ? this.sizingRow.ram_delta
            : this.sizingRow.hdd_delta;
      if (!this.winnerRecByDim(want)) return false;
      return this.hasNonZeroDelta(delta) || this.hasRecForSizingDim(want);
    },

    diskLabel() {
      const infra = String(this.service?.infra_type || '').toLowerCase();
      // VM: сейчас расчёт диска привязан к mountpoint="/".
      // Чтобы не вводить в заблуждение, явно показываем это в UI.
      if (infra === 'vm') return 'HDD (/)';
      // OKD namespace + контейнеры: корректнее называть «Storage».
      if (infra === 'okd' || infra === 'okd_container') return 'Storage';
      return 'HDD';
    },

    _escapeRegExp(s) {
      return String(s || '').replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    },

    ctxVal(rec, key) {
      const xs = Array.isArray(rec?.formula_context) ? rec.formula_context : [];
      const hit = xs.find(e => e && e.key === key);
      return hit ? hit.value : null;
    },

    ceilRatio(numer, denom) {
      const n = Number(numer);
      const d = Number(denom);
      if (!Number.isFinite(n) || !Number.isFinite(d) || d <= 0) return null;
      return Math.ceil(n / d - 1e-9);
    },

    ceilMul(a, b) {
      const x = Number(a);
      const y = Number(b);
      if (!Number.isFinite(x) || !Number.isFinite(y)) return null;
      return Math.ceil(x * y - 1e-9);
    },
    ratio(numer, denom) {
      const a = Number(numer);
      const b = Number(denom);
      if (!Number.isFinite(a) || !Number.isFinite(b) || b === 0) return null;
      return a / b;
    },
    mul(a, b) {
      const x = Number(a);
      const y = Number(b);
      if (!Number.isFinite(x) || !Number.isFinite(y)) return null;
      return x * y;
    },

    /**
     * Правый блок: объяснение To‑Be (как в «Управление ресурсами»), а не условие срабатывания.
     * Возвращает { symbolic, resultLine, paramsLine }.
     */
    explainToBe(rec, toBe, delta, digits, unitSuffix) {
      if (!rec) return null;

      const code = String(rec.methodology_code || '').trim();
      const infra = String(this.service?.infra_type || '').toLowerCase();

      const toBeTxt = this.fmtMaybe(toBe, digits) + (unitSuffix || '');
      const dTxt = this.fmtMaybe(delta, digits) + (unitSuffix || '');

      // Пороги/коэффициенты должны быть с кодами (а не “голыми” 0.75/0.85).
      const T_CPU_TARGET = 'T_cpu_target_ratio';
      const T_MEM_TARGET = 'T_mem_target_ratio';
      const T_DISK_TARGET = 'T_disk_target_ratio';
      const K_CPU_SAFE = 'K_cpu_safe_step';
      const K_RAM_SAFE = 'K_ram_safe_step';
      const K_VM_RAM_SWAP_UP = 'K_vm_ram_swap_up_min_ratio';

      // ── VM CPU ───────────────────────────────────────────────────────
      if (infra === 'vm' && (code === 'R-VM-CPU-UP-01' || code === 'R-VM-CPU-UP-02' || code === 'R-VM-CPU-DOWN-01')) {
        const peak = this.ctxVal(rec, 'VM_CPU_CORES__MAX__W30');
        const t = 0.70; // fallback как в ResourceSizingCalculator
        // Для пояснения используем точное As-Is (если есть), иначе округлённое.
        // Иначе "safe-step" в DOWN может считаться не тем числом, что использовал бэкенд.
        const vcpu = this.sizingRow?.cpu_as_is_exact ?? this.sizingRow?.cpu_as_is;
        const raw = this.ceilRatio(peak, t);
        const safeK = 0.75;
        const safe = (code === 'R-VM-CPU-DOWN-01') ? this.ceilMul(vcpu, safeK) : null;
        const floorV = (code === 'R-VM-CPU-UP-01' || code === 'R-VM-CPU-UP-02') && vcpu != null && Number.isFinite(Number(vcpu))
          ? Math.ceil(Number(vcpu) - 1e-9)
          : null;
        const sym =
          code === 'R-VM-CPU-DOWN-01'
            ? `To-Be = max( ceil(CPU_peak_30d / ${T_CPU_TARGET}), ceil(vCPU_current * ${K_CPU_SAFE}) )`
            : `To-Be = max( ceil(CPU_peak_30d / ${T_CPU_TARGET}), vCPU_current )`;

        let sub = '';
        if (code === 'R-VM-CPU-DOWN-01') {
          sub = `max( ceil(${this.formatFormulaCtxValue('VM_CPU_CORES__MAX__W30', peak)} / ${T_CPU_TARGET}), ceil(${this.fmtMaybe(vcpu, 4)} * ${K_CPU_SAFE}) )`;
        } else {
          sub = `max( ceil(${this.formatFormulaCtxValue('VM_CPU_CORES__MAX__W30', peak)} / ${T_CPU_TARGET}), ${this.fmtMaybe(vcpu, 4)} )`;
        }

        let middle = '';
        if (code === 'R-VM-CPU-DOWN-01' && raw != null && safe != null) {
          middle = ` = ${Math.max(raw, safe)}`;
        } else if ((code === 'R-VM-CPU-UP-01' || code === 'R-VM-CPU-UP-02') && raw != null && floorV != null) {
          middle = ` = ${Math.max(raw, floorV)}`;
        }

        const params = [
          `CPU_peak_30d=${this.formatFormulaCtxValue('VM_CPU_CORES__MAX__W30', peak)}`,
          `vCPU_current=${this.fmtMaybe(vcpu, 4)}`,
          `${T_CPU_TARGET}=${t.toFixed(2)}`,
          `${K_CPU_SAFE}=${safeK.toFixed(2)}`,
        ].join(', ');

        return { symbolic: sym, resultLine: `${sub}${middle} = To-Be ${toBeTxt}, Δ ${dTxt}`, paramsLine: params };
      }

      // ── VM RAM ───────────────────────────────────────────────────────
      if (infra === 'vm' && (code === 'R-VM-RAM-UP-01' || code === 'R-VM-RAM-UP-02' || code === 'R-VM-RAM-DOWN-01')) {
        const peak = this.ctxVal(rec, 'VM_MEM_USED__MAX__W30');
        const t = 0.75;
        // в sizingRow RAM уже в GiB, а peak в контексте в MiB → для подстановки оставляем MiB как в расчёте
        // current: по возможности берём из sizingRow (это то, что использовал бэкенд для As-Is),
        // иначе fallback на контекст (старые данные).
        const srAsIsGb = this.sizingRow?.ram_as_is_exact ?? this.sizingRow?.ram_as_is;
        const ramCurrentMiB =
          (srAsIsGb != null && Number.isFinite(Number(srAsIsGb)))
            ? Number(srAsIsGb) * 1024.0
            : (this.ctxVal(rec, 'VM_MEM_TOTAL') ?? this.ctxVal(rec, 'VM_MEM_TOTAL__MAX__W30'));
        const raw = this.ceilRatio(peak, t);
        const safeK = 0.85;
        const safe = (code === 'R-VM-RAM-DOWN-01') ? this.ceilMul(ramCurrentMiB, safeK) : null;
        let kSwap = Number(this.ctxVal(rec, 'K_vm_ram_swap_up_min_ratio'));
        if (!Number.isFinite(kSwap) || kSwap <= 0) kSwap = 1.05;
        const floorSwap = (code === 'R-VM-RAM-UP-02') ? this.ceilMul(ramCurrentMiB, kSwap) : null;

        const sym =
          code === 'R-VM-RAM-UP-01'
            ? `To-Be = max( ceil(MemUsed_peak_30d / ${T_MEM_TARGET}), RAM_current )`
            : code === 'R-VM-RAM-UP-02'
              ? `To-Be = max( ceil(MemUsed_peak_30d / ${T_MEM_TARGET}), ceil(RAM_current * ${K_VM_RAM_SWAP_UP}) )`
              : `To-Be = max( ceil(MemUsed_peak_30d / ${T_MEM_TARGET}), ceil(RAM_current * ${K_RAM_SAFE}) )`;

        let sub = '';
        if (code === 'R-VM-RAM-UP-01') {
          sub = `max( ceil(${this.formatFormulaCtxValue('VM_MEM_USED__MAX__W30', peak)} / ${T_MEM_TARGET}), ${this.formatFormulaCtxValue('VM_MEM_TOTAL', ramCurrentMiB)} )`;
        } else if (code === 'R-VM-RAM-UP-02') {
          sub = `max( ceil(${this.formatFormulaCtxValue('VM_MEM_USED__MAX__W30', peak)} / ${T_MEM_TARGET}), ceil(${this.formatFormulaCtxValue('VM_MEM_TOTAL', ramCurrentMiB)} * ${K_VM_RAM_SWAP_UP}) )`;
        } else {
          sub = `max( ceil(${this.formatFormulaCtxValue('VM_MEM_USED__MAX__W30', peak)} / ${T_MEM_TARGET}), ceil(${this.formatFormulaCtxValue('VM_MEM_TOTAL', ramCurrentMiB)} * ${K_RAM_SAFE}) )`;
        }

        let middle = '';
        if (code === 'R-VM-RAM-UP-01' && raw != null && ramCurrentMiB != null) {
          middle = ` = ${Math.max(raw, Number(ramCurrentMiB))}`;
        } else if (code === 'R-VM-RAM-UP-02' && raw != null && floorSwap != null) {
          middle = ` = ${Math.max(raw, floorSwap)}`;
        } else if (code === 'R-VM-RAM-DOWN-01' && raw != null && safe != null) {
          middle = ` = ${Math.max(raw, safe)}`;
        }

        const params = [
          `MemUsed_peak_30d=${this.formatFormulaCtxValue('VM_MEM_USED__MAX__W30', peak)}`,
          `RAM_current=${this.formatFormulaCtxValue('VM_MEM_TOTAL', ramCurrentMiB)}`,
          `${T_MEM_TARGET}=${t.toFixed(2)}`,
          `${K_RAM_SAFE}=${safeK.toFixed(2)}`,
          `${K_VM_RAM_SWAP_UP}=${kSwap.toFixed(2)}`,
        ].join(', ');

        // Пояснение для RAM: все промежуточные значения в MiB + рядом перевод в GiB для удобства.
        let toBeMiB = null;
        if (code === 'R-VM-RAM-UP-01' && raw != null && ramCurrentMiB != null) {
          toBeMiB = Math.max(raw, Number(ramCurrentMiB));
        } else if (code === 'R-VM-RAM-UP-02' && raw != null && floorSwap != null) {
          toBeMiB = Math.max(raw, floorSwap);
        } else if (code === 'R-VM-RAM-DOWN-01') {
          toBeMiB = raw != null && safe != null ? Math.max(raw, safe) : (raw != null ? raw : safe);
        }
        const deltaMiB = (toBeMiB != null && ramCurrentMiB != null) ? (toBeMiB - Number(ramCurrentMiB)) : null;
        const mibLine =
          toBeMiB != null
            ? `To-Be ${this.fmtMib(toBeMiB)} MiB (${this.fmtApproxGbFromMib(toBeMiB)}), Δ ${this.fmtMib(deltaMiB)} MiB (${this.fmtApproxGbFromMib(deltaMiB)})`
            : `To-Be — MiB, Δ — MiB`;
        return { symbolic: sym, resultLine: `${sub}${middle} = ${mibLine}`, paramsLine: params };
      }

      // ── VM DISK ──────────────────────────────────────────────────────
      if (infra === 'vm' && (code === 'R-VM-DISK-UP-01' || code === 'R-VM-DISK-UP-02' || code === 'R-VM-DISK-DOWN-01')) {
        const t = 0.70;
        const peakW30 = this.ctxVal(rec, 'VM_FS_USED__MAX__W30');
        const peakW90 = this.ctxVal(rec, 'VM_FS_USED__MAX__W90');
        const fc = this.ctxVal(rec, 'VM_FS_USED_LIN90_FORECAST');
        const srDiskGb = this.sizingRow?.hdd_as_is_exact ?? this.sizingRow?.hdd_as_is;
        const diskMiB =
          srDiskGb != null && Number.isFinite(Number(srDiskGb))
            ? Number(srDiskGb) * 1024.0
            : (this.ctxVal(rec, 'VM_FS_SIZE') ?? this.ctxVal(rec, 'VM_FS_SIZE__MAX__W30'));

        let numer;
        let sym;
        let sub;
        let paramPeakLabel;
        if (code === 'R-VM-DISK-DOWN-01') {
          numer = peakW90;
          sym = `To-Be = ceil(FS_used_peak_90d / ${T_DISK_TARGET})`;
          sub = `ceil(${this.formatFormulaCtxValue('VM_FS_USED__MAX__W90', numer)} / ${T_DISK_TARGET})`;
          paramPeakLabel = `FS_used_peak_90d=${this.formatFormulaCtxValue('VM_FS_USED__MAX__W90', numer)}`;
        } else if (code === 'R-VM-DISK-UP-02') {
          const f = fc != null ? Number(fc) : NaN;
          const p = peakW30 != null ? Number(peakW30) : NaN;
          numer = Number.isFinite(f) && Number.isFinite(p) ? Math.max(f, p) : (Number.isFinite(f) ? f : p);
          sym = `To-Be = max( ceil(max(forecast_90d, FS_used_peak_30d) / ${T_DISK_TARGET}), FS_size_current )`;
          sub = `max( ceil(max(${this.formatFormulaCtxValue('VM_FS_USED_LIN90_FORECAST', fc)}, ${this.formatFormulaCtxValue('VM_FS_USED__MAX__W30', peakW30)}) / ${T_DISK_TARGET}), ${this.formatFormulaCtxValue('VM_FS_SIZE', diskMiB)} )`;
          paramPeakLabel = `FS_blend_max=${this.fmtMaybe(numer, 4)}`;
        } else {
          numer = peakW30;
          sym = `To-Be = max( ceil(FS_used_peak_30d / ${T_DISK_TARGET}), FS_size_current )`;
          sub = `max( ceil(${this.formatFormulaCtxValue('VM_FS_USED__MAX__W30', peakW30)} / ${T_DISK_TARGET}), ${this.formatFormulaCtxValue('VM_FS_SIZE', diskMiB)} )`;
          paramPeakLabel = `FS_used_peak_30d=${this.formatFormulaCtxValue('VM_FS_USED__MAX__W30', numer)}`;
        }

        const raw = this.ceilRatio(numer, t);
        let middle = '';
        if (code === 'R-VM-DISK-DOWN-01' && raw != null) {
          middle = ` = ${raw}`;
        } else if ((code === 'R-VM-DISK-UP-01' || code === 'R-VM-DISK-UP-02') && raw != null && diskMiB != null) {
          middle = ` = ${Math.max(raw, Math.ceil(Number(diskMiB) - 1e-9))}`;
        }

        const params = [paramPeakLabel, `${T_DISK_TARGET}=${t.toFixed(2)}`].join(', ');

        return { symbolic: sym, resultLine: `${sub}${middle} = To-Be ${toBeTxt}, Δ ${dTxt}`, paramsLine: params };
      }

      // ── OKD namespace CPU/RAM/Storage ────────────────────────────────
      if (infra === 'okd' && (code === 'R-NS-CPU-UP-01' || code === 'R-NS-CPU-DOWN-01')) {
        const used = this.ctxVal(rec, 'NS_QUOTA_CPU_USED__MAX__W30');
        const t = 0.70;
        const hard = this.sizingRow?.cpu_as_is;
        const raw = this.ceilRatio(used, t);
        const safeK = 0.75;
        const safe = (code === 'R-NS-CPU-DOWN-01') ? this.ceilMul(hard, safeK) : null;

        const floorH = hard != null && Number.isFinite(Number(hard)) ? Math.ceil(Number(hard) - 1e-9) : null;
        const sym =
          code === 'R-NS-CPU-UP-01'
            ? `To-Be = max( ceil(CPU_used_peak_30d / ${T_CPU_TARGET}), CPU_hard_current )`
            : `To-Be = max( ceil(CPU_used_peak_30d / ${T_CPU_TARGET}), ceil(CPU_hard_current * ${K_CPU_SAFE}) )`;

        const sub =
          code === 'R-NS-CPU-UP-01'
            ? `max( ceil(${this.formatFormulaCtxValue('NS_QUOTA_CPU_USED__MAX__W30', used)} / ${T_CPU_TARGET}), ${this.fmtMaybe(hard, 4)} )`
            : `max( ceil(${this.formatFormulaCtxValue('NS_QUOTA_CPU_USED__MAX__W30', used)} / ${T_CPU_TARGET}), ceil(${this.fmtMaybe(hard, 4)} * ${K_CPU_SAFE}) )`;

        let middleNsCpu = '';
        if (code === 'R-NS-CPU-UP-01' && raw != null && floorH != null) {
          middleNsCpu = ` = ${Math.max(raw, floorH)}`;
        } else if (code === 'R-NS-CPU-DOWN-01' && raw != null && safe != null) {
          middleNsCpu = ` = ${Math.max(raw, safe)}`;
        }
        const middle = middleNsCpu;

        const params = [
          `CPU_used_peak_30d=${this.formatFormulaCtxValue('NS_QUOTA_CPU_USED__MAX__W30', used)}`,
          `CPU_hard_current=${this.fmtMaybe(hard, 4)}`,
          `${T_CPU_TARGET}=${t.toFixed(2)}`,
          `${K_CPU_SAFE}=${safeK.toFixed(2)}`,
        ].join(', ');

        return { symbolic: sym, resultLine: `${sub}${middle} = To-Be ${toBeTxt}, Δ ${dTxt}`, paramsLine: params };
      }

      if (infra === 'okd' && (code === 'R-NS-RAM-UP-01' || code === 'R-NS-RAM-DOWN-01')) {
        const used = this.ctxVal(rec, 'NS_QUOTA_MEM_USED__MAX__W30');
        const t = 0.75;
        // current quota hard memory (MiB) в formula_context может быть, но для safe-step берём As-Is из sizingRow (GiB) не подходит
        // поэтому safe-step для OKD RAM в UI покажем от hard_current_mib из context (если есть), иначе пропустим safe-step.
        const srAsIsGb = this.sizingRow?.ram_as_is_exact ?? this.sizingRow?.ram_as_is;
        const hardMiB =
          (srAsIsGb != null && Number.isFinite(Number(srAsIsGb)))
            ? Number(srAsIsGb) * 1024.0
            : this.ctxVal(rec, 'NS_QUOTA_MEM_HARD') ?? this.ctxVal(rec, 'NS_QUOTA_MEM_HARD__MAX__W30');
        const raw = this.ceilRatio(used, t);
        const safeK = 0.85;
        const safe = (code === 'R-NS-RAM-DOWN-01') ? this.ceilMul(hardMiB, safeK) : null;

        const floorHardRam = hardMiB != null && Number.isFinite(Number(hardMiB)) ? Math.ceil(Number(hardMiB) - 1e-9) : null;
        const sym =
          code === 'R-NS-RAM-UP-01'
            ? `To-Be = max( ceil(MEM_used_peak_30d / ${T_MEM_TARGET}), MEM_hard_current )`
            : `To-Be = max( ceil(MEM_used_peak_30d / ${T_MEM_TARGET}), ceil(MEM_hard_current * ${K_RAM_SAFE}) )`;

        const sub =
          code === 'R-NS-RAM-UP-01'
            ? `max( ceil(${this.formatFormulaCtxValue('NS_QUOTA_MEM_USED__MAX__W30', used)} / ${T_MEM_TARGET}), ${this.formatFormulaCtxValue('NS_QUOTA_MEM_HARD', hardMiB)} )`
            : `max( ceil(${this.formatFormulaCtxValue('NS_QUOTA_MEM_USED__MAX__W30', used)} / ${T_MEM_TARGET}), ceil(${this.formatFormulaCtxValue('NS_QUOTA_MEM_HARD', hardMiB)} * ${K_RAM_SAFE}) )`;

        let middleNsRam = '';
        if (code === 'R-NS-RAM-UP-01' && raw != null && floorHardRam != null) {
          middleNsRam = ` = ${Math.max(raw, floorHardRam)}`;
        } else if (code === 'R-NS-RAM-DOWN-01' && raw != null && safe != null) {
          middleNsRam = ` = ${Math.max(raw, safe)}`;
        }
        const middle = middleNsRam;

        const params = [
          `MEM_used_peak_30d=${this.formatFormulaCtxValue('NS_QUOTA_MEM_USED__MAX__W30', used)}`,
          `MEM_hard_current=${this.formatFormulaCtxValue('NS_QUOTA_MEM_HARD', hardMiB)}`,
          `${T_MEM_TARGET}=${t.toFixed(2)}`,
          `${K_RAM_SAFE}=${safeK.toFixed(2)}`,
        ].join(', ');

        const toBeMiB =
          code === 'R-NS-RAM-UP-01'
            ? (raw != null && floorHardRam != null ? Math.max(raw, floorHardRam) : raw)
            : (raw != null && safe != null ? Math.max(raw, safe) : (raw != null ? raw : safe));
        const deltaMiB = (toBeMiB != null && hardMiB != null) ? (toBeMiB - Number(hardMiB)) : null;
        const mibLine =
          toBeMiB != null
            ? `To-Be ${this.fmtMib(toBeMiB)} MiB (${this.fmtApproxGbFromMib(toBeMiB)}), Δ ${this.fmtMib(deltaMiB)} MiB (${this.fmtApproxGbFromMib(deltaMiB)})`
            : `To-Be — MiB, Δ — MiB`;
        return { symbolic: sym, resultLine: `${sub}${middle} = ${mibLine}`, paramsLine: params };
      }

      if (infra === 'okd' && (code === 'R-NS-STOR-UP-01' || code === 'R-NS-STOR-DOWN-01')) {
        const t = 0.70;
        const used30 = this.ctxVal(rec, 'NS_QUOTA_STOR_USED__MAX__W30');
        const used60 = this.ctxVal(rec, 'NS_QUOTA_STOR_USED__MAX__W60');
        const numer = code === 'R-NS-STOR-DOWN-01' ? used60 : used30;
        const raw = this.ceilRatio(numer, t);
        const srStorGb = this.sizingRow?.hdd_as_is_exact ?? this.sizingRow?.hdd_as_is;
        const hardStorMiB =
          srStorGb != null && Number.isFinite(Number(srStorGb))
            ? Number(srStorGb) * 1024.0
            : (this.ctxVal(rec, 'NS_QUOTA_STOR_HARD') ?? this.ctxVal(rec, 'NS_QUOTA_STOR_HARD__MAX__W30'));
        const floorStor = hardStorMiB != null && Number.isFinite(Number(hardStorMiB)) ? Math.ceil(Number(hardStorMiB) - 1e-9) : null;

        const sym =
          code === 'R-NS-STOR-UP-01'
            ? `To-Be = max( ceil(Storage_used_peak_30d / ${T_DISK_TARGET}), Storage_hard_current )`
            : `To-Be = ceil(Storage_used_peak_60d / ${T_DISK_TARGET})`;

        const key = code === 'R-NS-STOR-DOWN-01' ? 'NS_QUOTA_STOR_USED__MAX__W60' : 'NS_QUOTA_STOR_USED__MAX__W30';
        const sub =
          code === 'R-NS-STOR-UP-01'
            ? `max( ceil(${this.formatFormulaCtxValue(key, numer)} / ${T_DISK_TARGET}), ${this.formatFormulaCtxValue('NS_QUOTA_STOR_HARD', hardStorMiB)} )`
            : `ceil(${this.formatFormulaCtxValue(key, numer)} / ${T_DISK_TARGET})`;
        let middleStor = '';
        if (code === 'R-NS-STOR-UP-01' && raw != null && floorStor != null) {
          middleStor = ` = ${Math.max(raw, floorStor)}`;
        } else if (code === 'R-NS-STOR-DOWN-01' && raw != null) {
          middleStor = ` = ${raw}`;
        }
        const middle = middleStor;
        const params = [
          `Storage_used_peak=${this.formatFormulaCtxValue(key, numer)}`,
          `${T_DISK_TARGET}=${t.toFixed(2)}`,
        ].join(', ');

        return { symbolic: sym, resultLine: `${sub}${middle} = To-Be ${toBeTxt}, Δ ${dTxt}`, paramsLine: params };
      }

      // ── OKD container (service container) CPU/RAM/Storage ─────────────
      if (infra === 'okd_container' && (code === 'R-SVC-CPU-UP-01' || code === 'R-SVC-CPU-UP-02' || code === 'R-SVC-CPU-DOWN-01')) {
        const peak = this.ctxVal(rec, 'CPU_USAGE__MAX__W30');
        const t = 0.70;
        const cpuLimit = this.sizingRow?.cpu_as_is;
        const safeK = 0.75;
        const raw = this.ratio(peak, t);
        const safe = (code === 'R-SVC-CPU-DOWN-01') ? this.mul(cpuLimit, safeK) : null;

        const sym =
          code === 'R-SVC-CPU-DOWN-01'
            ? `To-Be = max( CPU_usage_peak_30d / ${T_CPU_TARGET}, CPU_limit_current * ${K_CPU_SAFE} )`
            : `To-Be = max( CPU_usage_peak_30d / ${T_CPU_TARGET}, CPU_limit_current )`;

        const sub =
          code === 'R-SVC-CPU-DOWN-01'
            ? `max(${this.formatFormulaCtxValue('CPU_USAGE__MAX__W30', peak)} / ${T_CPU_TARGET}, ${this.fmtMaybe(cpuLimit, 4)} * ${K_CPU_SAFE})`
            : `max(${this.formatFormulaCtxValue('CPU_USAGE__MAX__W30', peak)} / ${T_CPU_TARGET}, ${this.fmtMaybe(cpuLimit, 4)})`;

        const middle =
          raw != null && ((code === 'R-SVC-CPU-UP-01' || code === 'R-SVC-CPU-UP-02') || safe != null)
            ? ((code === 'R-SVC-CPU-UP-01' || code === 'R-SVC-CPU-UP-02') ? ` = ${raw.toFixed(4)}` : ` = max(${raw.toFixed(4)}, ${(safe ?? 0).toFixed(4)})`)
            : '';

        const params = [
          `CPU_usage_peak_30d=${this.formatFormulaCtxValue('CPU_USAGE__MAX__W30', peak)}`,
          `CPU_limit_current=${this.fmtMaybe(cpuLimit, 4)}`,
          `${T_CPU_TARGET}=${t.toFixed(2)}`,
          `${K_CPU_SAFE}=${safeK.toFixed(2)}`,
        ].join(', ');

        return { symbolic: sym, resultLine: `${sub}${middle} = To-Be ${toBeTxt}, Δ ${dTxt}`, paramsLine: params };
      }

      if (infra === 'okd_container' && (code === 'R-SVC-RAM-UP-01' || code === 'R-SVC-RAM-UP-02' || code === 'R-SVC-RAM-DOWN-01')) {
        const peak = this.ctxVal(rec, 'RAM_USAGE__MAX__W30');
        const t = 0.75;
        const ramLimit = this.ctxVal(rec, 'RAM_LIMITS');
        const safeK = 0.85;
        const raw = this.ratio(peak, t);
        const safe = (code === 'R-SVC-RAM-DOWN-01') ? this.mul(ramLimit, safeK) : null;
        const bumpK = 1.25;
        const bump = (code === 'R-SVC-RAM-UP-02') ? this.mul(ramLimit, bumpK) : null;

        const sym =
          code === 'R-SVC-RAM-UP-01'
            ? `To-Be = max( RAM_usage_peak_30d / ${T_MEM_TARGET}, RAM_limit_current )`
            : code === 'R-SVC-RAM-UP-02'
              ? `To-Be = max( RAM_usage_peak_30d / ${T_MEM_TARGET}, RAM_limit_current * K_ram_restart_step )`
            : `To-Be = max( RAM_usage_peak_30d / ${T_MEM_TARGET}, RAM_limit_current * ${K_RAM_SAFE} )`;

        const sub =
          code === 'R-SVC-RAM-UP-01'
            ? `max(${this.formatFormulaCtxValue('RAM_USAGE__MAX__W30', peak)} / ${T_MEM_TARGET}, ${this.formatFormulaCtxValue('RAM_LIMITS', ramLimit)})`
            : code === 'R-SVC-RAM-UP-02'
              ? `max(${this.formatFormulaCtxValue('RAM_USAGE__MAX__W30', peak)} / ${T_MEM_TARGET}, ${this.formatFormulaCtxValue('RAM_LIMITS', ramLimit)} * K_ram_restart_step)`
            : `max(${this.formatFormulaCtxValue('RAM_USAGE__MAX__W30', peak)} / ${T_MEM_TARGET}, ${this.formatFormulaCtxValue('RAM_LIMITS', ramLimit)} * ${K_RAM_SAFE})`;

        const middle =
          raw != null && (code === 'R-SVC-RAM-UP-01' || safe != null || bump != null)
            ? (
                code === 'R-SVC-RAM-UP-01'
                  ? ` = ${this.fmtMaybe(raw, 4)}`
                  : code === 'R-SVC-RAM-UP-02'
                    ? ` = max(${this.fmtMaybe(raw, 4)}, ${this.fmtMaybe(bump, 4)})`
                    : ` = max(${this.fmtMaybe(raw, 4)}, ${this.fmtMaybe(safe, 4)})`
              )
            : '';

        const params = [
          `RAM_usage_peak_30d=${this.formatFormulaCtxValue('RAM_USAGE__MAX__W30', peak)}`,
          `RAM_limit_current=${this.formatFormulaCtxValue('RAM_LIMITS', ramLimit)}`,
          `${T_MEM_TARGET}=${t.toFixed(2)}`,
          ...(code === 'R-SVC-RAM-UP-02'
              ? [`K_ram_restart_step=${bumpK.toFixed(2)}`]
              : [`${K_RAM_SAFE}=${safeK.toFixed(2)}`]),
        ].join(', ');

        const toBeMiB =
          code === 'R-SVC-RAM-UP-01'
            ? (raw != null && ramLimit != null ? Math.max(raw, Number(ramLimit)) : raw)
            : code === 'R-SVC-RAM-UP-02'
              ? (raw != null && bump != null ? Math.max(raw, bump) : (raw != null ? raw : bump))
            : (raw != null && safe != null ? Math.max(raw, safe) : (raw != null ? raw : safe));
        const deltaMiB = (toBeMiB != null && ramLimit != null) ? (toBeMiB - Number(ramLimit)) : null;
        const mibLine =
          toBeMiB != null
            ? `To-Be ${this.fmtMib(toBeMiB)} MiB (${this.fmtApproxGbFromMib(toBeMiB)}), Δ ${this.fmtMib(deltaMiB)} MiB (${this.fmtApproxGbFromMib(deltaMiB)})`
            : `To-Be — MiB, Δ — MiB`;
        return { symbolic: sym, resultLine: `${sub}${middle} = ${mibLine}`, paramsLine: params };
      }

      if (infra === 'okd_container' && (code === 'R-SVC-EPH-UP-01' || code === 'R-SVC-EPH-DOWN-01')) {
        const peak = this.ctxVal(rec, 'FS_USAGE__MAX__W30');
        const t = 0.70;
        const fsLimit = this.ctxVal(rec, 'FS_LIMIT');
        const safeK = 0.75;
        const raw = this.ratio(peak, t);
        const safe = (code === 'R-SVC-EPH-DOWN-01') ? this.mul(fsLimit, safeK) : null;

        const sym =
          code === 'R-SVC-EPH-UP-01'
            ? `To-Be = max( Storage_usage_peak_30d / ${T_DISK_TARGET}, Storage_limit_current )`
            : `To-Be = max( Storage_usage_peak_30d / ${T_DISK_TARGET}, Storage_limit_current * ${K_CPU_SAFE} )`;

        const sub =
          code === 'R-SVC-EPH-UP-01'
            ? `max(${this.formatFormulaCtxValue('FS_USAGE__MAX__W30', peak)} / ${T_DISK_TARGET}, ${this.formatFormulaCtxValue('FS_LIMIT', fsLimit)})`
            : `max(${this.formatFormulaCtxValue('FS_USAGE__MAX__W30', peak)} / ${T_DISK_TARGET}, ${this.formatFormulaCtxValue('FS_LIMIT', fsLimit)} * ${K_CPU_SAFE})`;

        const middle =
          raw != null && (code === 'R-SVC-EPH-UP-01' || safe != null)
            ? (code === 'R-SVC-EPH-UP-01' ? ` = ${this.fmtMaybe(raw, 4)}` : ` = max(${this.fmtMaybe(raw, 4)}, ${this.fmtMaybe(safe, 4)})`)
            : '';

        const params = [
          `Storage_usage_peak_30d=${this.formatFormulaCtxValue('FS_USAGE__MAX__W30', peak)}`,
          `Storage_limit_current=${this.formatFormulaCtxValue('FS_LIMIT', fsLimit)}`,
          `${T_DISK_TARGET}=${t.toFixed(2)}`,
          `${K_CPU_SAFE}=${safeK.toFixed(2)}`,
        ].join(', ');

        return { symbolic: sym, resultLine: `${sub}${middle} = To-Be ${toBeTxt}, Δ ${dTxt}`, paramsLine: params };
      }

      // fallback: если не знаем формулу To‑Be — показываем только итог (без “условий”)
      return { symbolic: 'To-Be (см. Управление ресурсами)', resultLine: `To-Be ${toBeTxt}, Δ ${dTxt}`, paramsLine: '' };
    },

    async _loadMetrics() {
      const type = Alpine.store('nav').resourceType;
      if ((type === 'vm' || type === 'okd') && (!this.fromDate || !this.toDate)) {
        this.chartGroups = [];
        this.chartSeries = [];
        return;
      }
      const from  = encodeURIComponent(this.fromDate + 'T00:00:00');
      const to    = encodeURIComponent(this.toDate   + 'T23:59:59');
      let metrics = [];
      if (type === 'container') {
        // Для контейнеров предпочтительнее collect_target_id, иначе можно смешать разные контуры.
        if (this._collectTargetId) {
          metrics = await get(`/metric/?collect_target_id=${this._collectTargetId}&from_ts=${from}&to_ts=${to}`);
        } else {
          const svcId = this.service.id;
          metrics = await get(`/metric/?service_id=${svcId}&from_ts=${from}&to_ts=${to}`);
        }
      } else if (type === 'okd' || type === 'vm') {
        if (!this._collectTargetId) { this.chartGroups = []; this.chartSeries = []; return; }
        metrics = await get(`/metric/?collect_target_id=${this._collectTargetId}&from_ts=${from}&to_ts=${to}`);
      } else {
        this.chartGroups = [];
        this.chartSeries = [];
        return;
      }

      const byMetric = {};
      for (const m of metrics) {
        if (!byMetric[m.metric_id]) byMetric[m.metric_id] = {};
        const day = (m.metric_date || m.ts).slice(0, 10);
        if (!byMetric[m.metric_id][day]) byMetric[m.metric_id][day] = [];
        byMetric[m.metric_id][day].push({ ts: (m.metric_date || m.ts), value: m.value });
      }

      const seriesList = Object.entries(byMetric).map(([metricId, dailyPoints]) => {
        const catEntry = this._cat.find(c => c.id == metricId);
        const aggregation = catEntry?.aggregation || 'max';
        const daily = {};
        for (const [day, pts] of Object.entries(dailyPoints)) {
          const v = aggregateMetricPointsForDay(pts, aggregation);
          if (v !== null && v !== undefined) daily[day] = v;
        }
        const code = catEntry?.code || '';
        const axisKind = metricSeriesAxisKind(code);
        const chartLabelEff =
          (catEntry && String(catEntry.chart_label || '').trim()) ||
          (catEntry?.name && String(catEntry.name).trim()) ||
          ('Метрика ' + metricId);
        return {
          metricId,
          code,
          title: catEntry?.name || ('Метрика ' + metricId),
          chartLabel: chartLabelEff,
          description: (catEntry?.description && String(catEntry.description).trim())
            ? String(catEntry.description).trim()
            : '',
          unit: displayUnit(catEntry?.unit || '', isMemoryMetricCode(code)),
          aggregation,
          metricCoeff: parseMetricCoeff(catEntry?.metric_coeff),
          daily,
          axisKind,
        };
      });

      this.chartSeries = seriesList;
      const labelToSeries = new Map();
      for (const s of seriesList) {
        const key = s.chartLabel;
        if (!labelToSeries.has(key)) labelToSeries.set(key, []);
        labelToSeries.get(key).push(s);
      }
      const sortedLabels = [...labelToSeries.keys()].sort((a, b) =>
        String(a).localeCompare(String(b), 'ru', { sensitivity: 'base' }),
      );
      this.chartGroups = sortedLabels.map((chartLabel, gi) => {
        const series = labelToSeries.get(chartLabel) || [];
        return {
          id: chartGroupDomId(chartLabel, gi),
          chartLabel,
          series,
          infoTipBody: buildChartGroupInfoBody(series),
        };
      });

      this._recomputeAllMetricStats();
    },

    _recomputeAllMetricStats() {
      const stats = [];
      for (const ch of this.chartSeries || []) {
        const vals = Object.entries(ch.daily || {})
          .sort((a, b) => String(a[0]).localeCompare(String(b[0])))
          .map(([, v]) => (typeof v === 'number' ? v : Number(v)))
          .filter((v) => Number.isFinite(v));
        if (!vals.length) continue;
        const min = Math.min(...vals);
        const max = Math.max(...vals);
        const avg = vals.reduce((s, x) => s + x, 0) / vals.length;
        const last = vals[vals.length - 1];

        const fmt = (raw) => {
          if (ch.axisKind === 'cpu') return this.fmtCardSizing(raw, 'cpu');
          if (ch.axisKind === 'ram' || ch.axisKind === 'storage') {
            const g = rawToGiB(raw, ch.metricCoeff);
            if (!Number.isFinite(g)) return '—';
            return this.fmtCardSizing(g, ch.axisKind === 'storage' ? 'hdd' : 'ram');
          }
          const isMem = isMemoryMetric(ch);
          const v = isMem ? toDisplayMemory(raw, ch.metricCoeff) : raw;
          return Number(v).toFixed(4);
        };
        let unit = '';
        if (ch.axisKind === 'cpu') unit = ' ядра';
        else if (ch.axisKind === 'ram' || ch.axisKind === 'storage') unit = ' GiB';
        else if (ch.unit) unit = ` ${ch.unit}`;

        const agg = String(ch.aggregation || 'max').toLowerCase();
        let effective = max;
        let aggLabel = 'max';
        if (agg === 'min') { effective = min; aggLabel = 'min'; }
        else if (agg === 'avg') { effective = avg; aggLabel = 'avg'; }
        else if (agg === 'last') { effective = last; aggLabel = 'last'; }

        stats.push({
          key: ch.code || ch.title || ('metric#' + ch.metricId),
          text: `${aggLabel}: ${fmt(effective)}${unit}`,
        });
      }
      stats.sort((a, b) => String(a.key).localeCompare(String(b.key), 'ru', { sensitivity: 'base' }));
      this.allMetricStats = stats;
    },

    async _loadRecommendations() {
      const type = Alpine.store('nav').resourceType;
      const rid = Alpine.store('nav').resourceId;
      if (!this.service?.id) return;
      try {
        let r = null;
        if (type === 'container') {
          // Важно: один и тот же service_id может жить в нескольких контурах (через okd_pod).
          // Если отправить только service_id — бэкенд может выбрать «не тот» контур, и тогда
          // рекомендации слева и sizing (справа, из resource-management/table) будут расходиться.
          // Поэтому:
          // - если есть collect_target_id — используем его (самый точный контекст);
          // - иначе хотя бы фиксируем environment_id из карточки.
          const body = {
            from_ts: this.fromDate + 'T00:00:00',
            to_ts:   this.toDate   + 'T23:59:59',
            service_id: this.service.id,
          };
          if (this._collectTargetId) {
            body.collect_target_id = this._collectTargetId;
          } else if (this.service.environment_id != null) {
            body.environment_id = this.service.environment_id;
            if (this.service.product_id != null) body.product_id = this.service.product_id;
          }
          const results = await post('/analyze', body);
          r = results[0] || null;
          const sr = r && (r.sizing_row != null ? r.sizing_row : r.sizingRow);
          if (sr) {
            this.sizingRow = sr;
          }
        } else if (type === 'okd') {
          r = await post('/analyze-resource', {
            infra_type: 'okd',
            okd_id: Number(rid),
            from_ts: this.fromDate + 'T00:00:00',
            to_ts:   this.toDate   + 'T23:59:59',
          });
        } else if (type === 'vm') {
          r = await post('/analyze-resource', {
            infra_type: 'vm',
            virtual_machine_id: Number(rid),
            from_ts: this.fromDate + 'T00:00:00',
            to_ts:   this.toDate   + 'T23:59:59',
          });
        } else {
          r = null;
        }
        if (r) {
          this.recommendations = r.recommendations;
          this.hasIssues       = r.has_issues != null ? r.has_issues : r.hasIssues;
          this.loadScore       = r.load_score != null ? r.load_score : r.loadScore;
        } else {
          this.recommendations = [];
          this.hasIssues       = false;
          this.loadScore       = 0;
        }
      } catch (e) { console.error('analyze error', e); }
    },

    /** Число на графике: те же единицы, что в правой колонке sizing (ядра / GiB). */
    _chartDisplayNumber(s, raw) {
      if (raw == null || raw === undefined) return null;
      const k = s.axisKind;
      if (k === 'cpu') {
        const n = Number(raw);
        return Number.isFinite(n) ? +Number(n).toFixed(6) : null;
      }
      if (k === 'ram' || k === 'storage') {
        const g = rawToGiB(raw, s.metricCoeff);
        return Number.isFinite(g) ? +Number(g).toFixed(6) : null;
      }
      if (isMemoryMetric(s)) {
        const v = toDisplayMemory(raw, s.metricCoeff);
        return Number.isFinite(Number(v)) ? +Number(v).toFixed(6) : null;
      }
      const n = Number(raw);
      return Number.isFinite(n) ? +Number(n).toFixed(6) : null;
    },

    _formatChartTooltipValue(s, displayY) {
      const y = Number(displayY);
      if (!Number.isFinite(y)) return '—';
      if (s.axisKind === 'cpu') return `${this.fmtCardSizing(y, 'cpu')} ядра`;
      if (s.axisKind === 'ram') return `${this.fmtCardSizing(y, 'ram')} GiB`;
      if (s.axisKind === 'storage') return `${this.fmtCardSizing(y, 'hdd')} GiB`;
      if (s.unit) return `${Number(y).toFixed(4)} ${s.unit}`;
      return String(y);
    },

    _formatChartYTick(v, ticks) {
      const decimals = chartYTickDecimals(ticks);
      return formatChartYTickNumber(v, decimals);
    },

    /** Подпись оси Y, если все ряды одного типа. */
    _chartYAxisTitle(series) {
      if (!series || !series.length) return '';
      const k0 = series[0].axisKind;
      if (!series.every(s => s.axisKind === k0)) return '';
      if (k0 === 'cpu') return 'Ядра';
      if (k0 === 'ram') return 'GiB (RAM)';
      if (k0 === 'storage') return `GiB (${this.diskLabel()})`;
      if (k0 === 'other') {
        const units = [...new Set(series.map((s) => String(s.unit || '').trim()).filter(Boolean))];
        if (units.length === 1) return units[0];
      }
      return '';
    },

    _buildCharts() {
      const from = new Date(this.fromDate);
      const to   = new Date(this.toDate);
      const days = [];
      for (let d = new Date(from); d <= to; d.setDate(d.getDate() + 1)) {
        days.push(d.toISOString().slice(0, 10));
      }

      this._instances.forEach(c => c.destroy());
      this._instances = [];

      const vm = this;
      const CHART_COLORS = ['#1976d2', '#e53935', '#43a047', '#fb8c00', '#8e24aa', '#0097a7'];

      for (const g of this.chartGroups || []) {
        const canvas = document.getElementById('sc-' + g.id);
        if (!canvas) continue;
        const series = g.series || [];
        const yTitle = this._chartYAxisTitle(series);
        // Chart.js: callback(value, index, ticks) — value это число тика; ticks — все тики оси.
        const tickCallback = (value, _index, ticks) => vm._formatChartYTick(value, ticks);

        const datasets = series.map((ch, dsi) => {
          const color = CHART_COLORS[dsi % CHART_COLORS.length];
          const data = days.map(d => {
            const raw = ch.daily[d];
            if (raw == null || raw === undefined) return null;
            return vm._chartDisplayNumber(ch, raw);
          });
          return {
            label: ch.title,
            data,
            borderColor: color,
            backgroundColor: 'transparent',
            borderWidth: 2,
            tension: 0.28,
            fill: false,
            spanGaps: true,
            pointRadius: 0,
            pointHoverRadius: 5,
            pointHoverBackgroundColor: color,
            pointHoverBorderColor: '#fff',
            pointHoverBorderWidth: 2,
          };
        });

        let yDataMax = 0;
        for (const ds of datasets) {
          for (const v of ds.data) {
            if (v != null && Number.isFinite(Number(v))) {
              const n = Number(v);
              if (n > yDataMax) yDataMax = n;
            }
          }
        }
        const yScaleMax = yDataMax > 0 ? yDataMax * 1.2 : undefined;

        const legendOn = series.length > 1;
        this._instances.push(new Chart(canvas, {
          type: 'line',
          data: { labels: days, datasets },
          options: {
            responsive: true, maintainAspectRatio: true,
            interaction: { mode: 'index', intersect: false },
            plugins: {
              legend: {
                display: legendOn,
                position: 'bottom',
                align: 'center',
                labels: {
                  color: '#475569',
                  font: { size: 11, weight: '500', family: 'system-ui, Segoe UI, sans-serif' },
                  padding: 16,
                  usePointStyle: true,
                  pointStyle: 'line',
                  boxWidth: 40,
                  boxHeight: 2,
                },
              },
              tooltip: {
                callbacks: {
                  label(ctx) {
                    const dsi = ctx.datasetIndex;
                    const s = series[dsi];
                    const y = ctx.parsed.y;
                    return `${ctx.dataset.label}: ${vm._formatChartTooltipValue(s, y)}`;
                  },
                },
              },
            },
            scales: {
              x: {
                offset: true,
                border: { display: false },
                grid: { color: 'rgba(148, 163, 184, 0.28)' },
                ticks: { color: '#64748b', maxRotation: 0, autoSkip: true, maxTicksLimit: 14 },
              },
              y: {
                beginAtZero: true,
                min: 0,
                max: yScaleMax,
                border: { display: false },
                grid: { color: 'rgba(148, 163, 184, 0.22)' },
                title: yTitle ? { display: true, text: yTitle, color: '#64748b', font: { size: 11, weight: '600' } } : { display: false },
                ticks: { color: '#64748b', callback: tickCallback },
              },
            },
          },
        }));
      }
    },

    statusInfo(s) { return this.STATUS_ICON[s] || { icon: '?', color: '#9e9e9e', label: s }; },
    productName(id) { return this.products.find(p => p.id === id)?.name || '—'; },
    envName(id)     { return this.envs.find(e => e.id === id)?.name || '—'; },
    loadColor(score) {
      if (score > 1.5) return '#b71c1c';
      if (score > 0.8) return '#e53935';
      if (score > 0.5) return '#fb8c00';
      return '#43a047';
    },
    /** Значения из /analyze* уже с учётом metric_coeff на бэкенде — только форматирование. */
    formatFormulaCtxValue(k, v) {
      if (typeof v !== 'number') return v;
      return Number(v).toFixed(4);
    },
  };
}

/* =========================================================
   Keycloak
   ========================================================= */
function pageKeycloak() {
  const today = utcCalendarIsoDateDaysOffset(0);
  const ago30 = utcCalendarIsoDateDaysOffset(-30);
  return {
    fromDate:      ago30,
    toDate:        today,
    metric:        'login',
    filterUser:    '',
    filterProduct: '',
    filterEnvId:   '',
    filterUrl:     '',
    breakdown:     false,   // флаг "по каждому пользователю"

    envs:    [],
    loading: false,
    loadingSum: false,

    // Пивот-таблица (строки после load() всегда с полем daily_values — см. normalizePivotRows)
    dates: [],
    rows:  [],
    users: [],

    // Вторая таблица — пользователи за период
    summaryRows: [],

    _matchRow(r) {
      if (this.filterProduct && r.product_name !== this.filterProduct) return false;
      if (this.filterUrl     && r.url          !== this.filterUrl)     return false;
      return true;
    },
    get filteredRows()    { return this.rows.filter(r => this._matchRow(r)); },
    get filteredSummary() { return this.summaryRows.filter(r => this._matchRow(r)); },
    get uniqueProducts() {
      const names = new Set([
        ...this.rows.map(r => r.product_name),
        ...this.summaryRows.map(r => r.product_name),
      ]);
      return [...names].sort();
    },
    get uniqueUrls() {
      const urls = new Set([
        ...this.rows.map(r => r.url),
        ...this.summaryRows.map(r => r.url),
      ]);
      return [...urls].sort();
    },
    // Ключ строки для x-for (уникален и в обычном, и в breakdown-режиме)
    rowKey(row) {
      return row.product_id + '|' + (row.url || '') + '|' + (row.user_name || '');
    },

    shortDate(iso) {
      const [, m, d] = iso.split('-');
      return d + '.' + m;
    },

    cellColor(val) {
      if (!val) return '';
      // В режиме конкретного пользователя или разбивки: 1 = "активен" → зелёный
      if (this.filterUser || this.breakdown) return 'kc-cell--high';
      if (val >= 10) return 'kc-cell--high';
      if (val >= 5)  return 'kc-cell--mid';
      return 'kc-cell--low';
    },

    /**
     * Ответ GET /keycloak/user-activity: в каждой строке пивота — `daily_values` (список { date, value }).
     * Дублируем в одно поле на клиенте, если пришло только camelCase `dailyValues`.
     */
    normalizePivotRows(rows) {
      return (rows || []).map((row) => {
        const dv = row.daily_values ?? row.dailyValues;
        return { ...row, daily_values: Array.isArray(dv) ? dv : [] };
      });
    },

    /** Значение ячейки по колонке-дню `d` (ISO-дата из pivot.dates). */
    rowDayValue(row, d) {
      const arr = row.daily_values;
      if (!Array.isArray(arr)) return 0;
      const hit = arr.find((x) => x && x.date === d);
      return hit && Number.isFinite(Number(hit.value)) ? Number(hit.value) : 0;
    },

    exportExcel() {
      const XLSX = window.XLSX;
      if (!XLSX) { appToast('Библиотека xlsx не загружена', { variant: 'warn' }); return; }

      const wb = XLSX.utils.book_new();

      // ── Лист 1: пивот по дням ──────────────────────────────────────────
      const pivotHeader = ['Продукт', 'URL'];
      if (this.breakdown) pivotHeader.push('Логин');
      this.dates.forEach(d => pivotHeader.push(this.shortDate(d)));

      const pivotData = [pivotHeader];
      for (const row of this.filteredRows) {
        const r = [row.product_name, row.url];
        if (this.breakdown) r.push(row.user_name || '');
        this.dates.forEach((d) => r.push(this.rowDayValue(row, d)));
        pivotData.push(r);
      }

      const ws1 = XLSX.utils.aoa_to_sheet(pivotData);
      // Ширина столбцов
      ws1['!cols'] = [
        { wch: 22 }, { wch: 30 },
        ...(this.breakdown ? [{ wch: 14 }] : []),
        ...this.dates.map(() => ({ wch: 7 })),
      ];
      XLSX.utils.book_append_sheet(wb, ws1, 'Активность по дням');

      // ── Лист 2: пользователи за период ────────────────────────────────
      const sumData = [['Продукт', 'URL', 'Пользователи']];
      for (const row of this.filteredSummary) {
        sumData.push([row.product_name, row.url, (row.users || []).join(', ')]);
      }
      const ws2 = XLSX.utils.aoa_to_sheet(sumData);
      ws2['!cols'] = [{ wch: 22 }, { wch: 30 }, { wch: 60 }];
      XLSX.utils.book_append_sheet(wb, ws2, 'Пользователи за период');

      // ── Имя файла ──────────────────────────────────────────────────────
      const envName = (this.envs.find(e => String(e.id) === this.filterEnvId) || {}).name || '';
      const metricLabel = { login: 'login', logout: 'logout', error: 'error' }[this.metric] || this.metric;
      const fileName = `keycloak_${envName}_${metricLabel}_${this.fromDate}_${this.toDate}.xlsx`
        .replace(/\s+/g, '_');

      XLSX.writeFile(wb, fileName);
    },

    async init() {
      // Загрузить контуры, выбрать prod по умолчанию
      this.envs = await get('/environment/');
      const prod = this.envs.find(e => e.code === 'prod');
      if (prod) this.filterEnvId = String(prod.id);
      await this.load();
    },

    async load() {
      if (!this.filterEnvId) return;
      this.loading = true; this.loadingSum = true;
      try {
        const base = `from_date=${this.fromDate}&to_date=${this.toDate}&metric=${this.metric}&env_id=${this.filterEnvId}`;
        let pivotUrl = `/keycloak/user-activity?${base}&breakdown=${this.breakdown}`;
        if (this.filterUser) pivotUrl += `&user=${encodeURIComponent(this.filterUser)}`;

        const [pivot, summary] = await Promise.all([
          get(pivotUrl),
          get(`/keycloak/users-summary?${base}`),
        ]);
        this.dates       = pivot.dates;
        this.rows        = this.normalizePivotRows(pivot.rows);
        this.users       = pivot.users;
        this.summaryRows = summary.rows;
      } catch(e) { console.error(e); }
      this.loading = false; this.loadingSum = false;
    },
  };
}

/* =========================================================
   Templates
   ========================================================= */
function pageTemplates() {
  return {
    tab: 'apps', // apps | okd | vm | containers
    products: [], envs: [], allServices: [], catalog: [],
    okdRows: [], vmRows: [],
    filterProduct: '', filterEnv: '', filterSvc: '',
    filterTarget: '',
    rows: [], saving: false,
    productEnvConfigs: [],

    svcRowKey(s) {
      return svcContextKey(s);
    },
    findSvcByRowKey(key) {
      if (!key) return null;
      const k = String(key);
      if (k.startsWith('pod:')) {
        const podId = Number(k.slice(4));
        return this.allServices.find(s => Number(s.okd_pod_id) === podId) || null;
      }
      const parts = k.split(':');
      if (parts.length < 3) return this.allServices.find(x => String(x.id) === k) || null;
      const id = Number(parts[0]);
      const pid = parts[1] === '' ? null : Number(parts[1]);
      const eid = parts[2] === '' ? null : Number(parts[2]);
      return (
        this.allServices.find(s => {
          const sp = s.product_id == null ? null : Number(s.product_id);
          const se = s.environment_id == null ? null : Number(s.environment_id);
          return Number(s.id) === id && sp === pid && se === eid;
        }) || null
      );
    },

    get filteredServices() {
      const fp = this.filterProduct ? String(this.filterProduct) : '';
      const fe = this.filterEnv ? String(this.filterEnv) : '';
      return this.allServices.filter(s =>
        (!fp || String(s.product_id ?? '') === fp) &&
        (!fe || String(s.environment_id ?? '') === fe)
      );
    },

    async loadFilters() {
      const [p, e, s, c, pec, okd, vm] = await Promise.all([
        get('/product/'), get('/environment/'), get('/service/'),
        get('/metric-catalog/'), get('/product-env-config/'),
        get('/okd/'), get('/virtual-machine/'),
      ]);
      this.products          = p;
      this.envs              = e;
      this.allServices       = s;
      this.catalog           = c;
      this.productEnvConfigs = pec;
      this.okdRows           = okd;
      this.vmRows            = vm;

      // Восстановление контекста из URL (после загрузки справочников).
      const nav = Alpine.store('nav');
      const q = nav?.query || {};
      const tab = String(q.tab || '').trim();
      if (tab) this.tab = tab;
      this.filterProduct = String(q.product || this.filterProduct || '');
      this.filterEnv = String(q.env || this.filterEnv || '');
      this.filterTarget = String(q.target || this.filterTarget || '');

      // Если в URL уже есть достаточно данных — сразу загрузим строки.
      if (this.tab === 'apps') {
        const pecId = this._pecIdForFilters();
        if (pecId) this.loadRows(String(pecId));
      } else if (this.filterProduct && this.filterEnv && this.filterTarget) {
        this.loadRows(String(this.filterTarget));
      }
    },

    _syncUrlReplace() {
      const nav = Alpine.store('nav');
      const q = {
        tab: this.tab || '',
        product: this.filterProduct || '',
        env: this.filterEnv || '',
        target: (this.tab === 'apps') ? '' : (this.filterTarget || ''),
      };
      nav.replace('templates', { query: q });
    },

    onProductChanged(val) {
      this.filterProduct = '' + (val ?? '');
      this.filterEnv = '';
      this.filterTarget = '';
      this.rows = [];
      this._syncUrlReplace();
    },

    onEnvChanged(val) {
      this.filterEnv = '' + (val ?? '');
      this.filterTarget = '';
      this.rows = [];
      if (this.tab === 'apps') {
        const pecId = this._pecIdForFilters();
        if (pecId) this.loadRows(String(pecId));
      }
      this._syncUrlReplace();
    },

    setTab(t) {
      this.tab = t;
      this.filterTarget = '';
      this.rows = [];
      if (this.tab === 'apps') {
        const pecId = this._pecIdForFilters();
        if (pecId) this.loadRows(String(pecId));
      }
      this._syncUrlReplace();
    },

    _pecIdForFilters() {
      const fp = this.filterProduct ? Number(this.filterProduct) : null;
      const fe = this.filterEnv ? Number(this.filterEnv) : null;
      if (!fp || !fe) return null;
      const pec = (this.productEnvConfigs || []).find(
        (c) => Number(c.product_id) === fp && Number(c.environment_id) === fe
      );
      return pec?.id ?? null;
    },

    targetLabel() {
      if (this.tab === 'okd') return 'OKD namespace';
      if (this.tab === 'vm') return 'VM';
      if (this.tab === 'apps') return 'Приложение';
      return 'Контейнер';
    },

    filteredTargets() {
      const fp = this.filterProduct ? String(this.filterProduct) : '';
      const fe = this.filterEnv ? String(this.filterEnv) : '';
      if (this.tab === 'okd') {
        return (this.okdRows || [])
          .filter(o =>
            (!fp || String(o.product_id ?? '') === fp) &&
            (!fe || String(o.environment_id ?? '') === fe)
          )
          .map(o => ({ key: String(o.id), label: (o.namespace || '—') }));
      }
      if (this.tab === 'vm') {
        return (this.vmRows || [])
          .filter(v =>
            (!fp || String(v.product_id ?? '') === fp) &&
            (!fe || String(v.environment_id ?? '') === fe)
          )
          .map(v => {
            const label = (v.host_name || v.ip || 'VM') + ' (#' + v.id + ')';
            return { key: String(v.id), label };
          });
      }
      if (this.tab === 'apps') {
        // PEC однозначно определяется продуктом+контуром, отдельный выбор не нужен
        return [];
      }
      // containers
      return this.filteredServices.map(s => ({
        key: this.svcRowKey(s),
        label: s.code + (s.name ? ' — ' + s.name : '') + ' (' + this.envName(s.environment_id) + ')',
      }));
    },

    // Подстановка $-переменных шаблона для конкретного сервиса
    _resolveVars(template, svc) {
      if (!template || !svc) return template;
      const code = svc.code;
      const name = svc.name || code;
      const infra = svc.infra_type;
      const envCfg = this.productEnvConfigs.find(
        c => c.product_id === svc.product_id && c.environment_id === svc.environment_id
      );
      const nsOkd = envCfg?.okd?.namespace || envCfg?.okd_namespace || '';
      const vars = {
        '{container}': code,
        '{hostname}': name,
        '{node-exporter-port}': '9100',
        '{node_exporter_port}': '9100',
        '{namespace}':
          (infra === 'okd' || infra === 'okd_container') ? nsOkd : infra === 'vm' ? envCfg?.vm_namespace || '' : '',
      };
      function resolve(val) {
        if (typeof val === 'string') {
          let s = val;
          for (const [k, v] of Object.entries(vars)) s = s.replaceAll(k, v);
          return s;
        }
        if (Array.isArray(val))              return val.map(resolve);
        if (val && typeof val === 'object')  return Object.fromEntries(Object.entries(val).map(([k, v]) => [k, resolve(v)]));
        return val;
      }
      return resolve(template);
    },

    async loadRows(svcKey) {
      this.filterTarget = svcKey || '';
      this._syncUrlReplace();
      if (!this.filterTarget) { this.rows = []; return; }

      if (this.tab === 'okd') {
        const okdId = Number(this.filterTarget);
        const okd = (this.okdRows || []).find(o => Number(o.id) === okdId) || null;
        const metrics = await get(`/okd/${okdId}/metrics?catalog_infra_type=okd`);
        const ns = okd?.namespace || '';
        const resolve = (tpl) => {
          if (!tpl) return tpl;
          const raw = JSON.stringify(tpl, null, 2);
          return JSON.parse(raw.replaceAll('{namespace}', ns || ''));
        };
        this.rows = this.catalog
          .filter(m => m.infra_type === 'okd')
          .map(metric => {
            const cfgRow = (metrics || []).find(x => x.metric_id === metric.id) || null;
            const isOverride = cfgRow && cfgRow.request_data != null;
            const rawTpl = isOverride ? cfgRow.request_data : metric.default_request_template;
            const displayTpl = isOverride ? rawTpl : resolve(rawTpl);
            return { metric, config: cfgRow, isOverride, effectiveTemplate: rawTpl, displayTemplate: displayTpl,
              editMode: false, editJson: '', jsonError: '' };
          });
        return;
      }

      if (this.tab === 'vm') {
        const vmId = Number(this.filterTarget);
        const vm = (this.vmRows || []).find(v => Number(v.id) === vmId) || null;
        // Для VM: если заполнен ip — используем ip (а не host_name) в подстановках.
        const host = (vm?.ip || vm?.host_name || '').trim();
        const resolve = (tpl) => {
          if (!tpl) return tpl;
          const raw = JSON.stringify(tpl, null, 2);
          const instance = host ? (host + ':9100') : '';
          const withHost = raw
            .replaceAll('{hostname}', host)
            .replaceAll('{instance}', instance)
            .replaceAll('{node-exporter-port}', '9100')
            .replaceAll('{node_exporter_port}', '9100');
          return JSON.parse(withHost);
        };
        const metrics = await get(`/virtual-machine/${vmId}/metrics?catalog_infra_type=vm`);
        this.rows = this.catalog
          .filter(m => m.infra_type === 'vm')
          .map(metric => {
            const cfgRow = (metrics || []).find(x => x.metric_id === metric.id) || null;
            const isOverride = cfgRow && cfgRow.request_data != null;
            const rawTpl = isOverride ? cfgRow.request_data : metric.default_request_template;
            const displayTpl = isOverride ? rawTpl : resolve(rawTpl);
            return { metric, config: cfgRow, isOverride, effectiveTemplate: rawTpl, displayTemplate: displayTpl,
              editMode: false, editJson: '', jsonError: '' };
          });
        return;
      }

      if (this.tab === 'apps') {
        const pecId = Number(this.filterTarget);
        const pec = (this.productEnvConfigs || []).find(x => Number(x.id) === pecId) || null;
        const realm = pec?.keycloak_realm || '';
        const list = await get(`/product-env-config/${pecId}/metrics`);
        this.rows = (list || [])
          .map(x => {
            const metric = this.catalog.find(m => m.id === x.metric_id) || { id: x.metric_id, name: x.metric_name, code: x.metric_code };
            const isOverride = x.request_data != null;
            const rawTpl = isOverride ? x.request_data : x.default_request_template;
            const displayTpl = rawTpl ? JSON.parse(JSON.stringify(rawTpl).replaceAll('{realm}', realm || '—')) : rawTpl;
            return { metric, config: x, isOverride, effectiveTemplate: rawTpl, displayTemplate: displayTpl,
              editMode: false, editJson: '', jsonError: '' };
          });
        return;
      }

      // containers (existing)
      const svc = this.findSvcByRowKey(this.filterTarget);
      if (!svc) { this.rows = []; return; }
      const configs = await get('/collect-config/?service_id=' + encodeURIComponent(svc.id));
      this.rows = this.catalog
        .filter(m => !m.infra_type || !svc?.infra_type || m.infra_type === svc.infra_type)
        .map(metric => {
          const cfg        = configs.find(c => c.metric_id === metric.id) || null;
          const isOverride = cfg !== null && cfg.request_data !== null;
          const rawTpl     = isOverride ? cfg.request_data : metric.default_request_template;
          const displayTpl = isOverride ? rawTpl : this._resolveVars(rawTpl, svc);
          return { metric, config: cfg, isOverride, effectiveTemplate: rawTpl, displayTemplate: displayTpl,
            editMode: false, editJson: '', jsonError: '' };
        });
    },

    startEdit(row) {
      const tpl = row.isOverride ? row.config.request_data : row.metric.default_request_template;
      row.editJson  = tpl ? JSON.stringify(tpl, null, 2) : '{}';
      row.jsonError = '';
      row.editMode  = true;
    },

    validateJson(row) {
      try { JSON.parse(row.editJson); row.jsonError = ''; }
      catch { row.jsonError = 'Некорректный JSON'; }
    },

    async saveTpl(row) {
      let parsed;
      try { parsed = JSON.parse(row.editJson); }
      catch { row.jsonError = 'Некорректный JSON'; return; }

      this.saving = true;
      try {
        if (this.tab === 'okd') {
          const okdId = Number(this.filterTarget);
          await post(`/okd/${okdId}/metrics/${row.metric.id}/template`, {
            enabled: row.config?.enabled ?? true,
            request_data: parsed,
          });
          await this.loadRows(String(okdId));
        } else if (this.tab === 'vm') {
          const vmId = Number(this.filterTarget);
          await post(`/virtual-machine/${vmId}/metrics/${row.metric.id}/template`, {
            enabled: row.config?.enabled ?? true,
            request_data: parsed,
          });
          await this.loadRows(String(vmId));
        } else if (this.tab === 'apps') {
          const pecId = Number(this.filterTarget);
          await post(`/product-env-config/${pecId}/metrics/${row.metric.id}/template`, {
            enabled: row.config?.enabled ?? false,
            request_data: parsed,
          });
          await this.loadRows(String(pecId));
        } else {
          const svc = this.findSvcByRowKey(this.filterTarget);
          if (!svc) { appToast('Выберите сервис в списке', { variant: 'warn' }); this.saving = false; return; }
          const handlerFallback = { okd: 'prometheus', vm: 'prometheus', docker: 'prometheus', keycloak: 'keycloak' };
          const handler = row.metric.handler_type || handlerFallback[svc?.infra_type] || 'prometheus';
          const cfg = await post('/collect-config/upsert', {
            service_id: svc.id, metric_id: row.metric.id,
            handler_type: handler, request_data: parsed, enabled: true,
          });
          row.config = cfg; row.isOverride = true;
          row.effectiveTemplate = parsed; row.displayTemplate = parsed; row.editMode = false;
        }
      } catch (e) { appToast('Ошибка сохранения: ' + e.message, { variant: 'error' }); }
      this.saving = false;
    },

    async resetTpl(row) {
      if (!(await appConfirmAsk({ message: 'Сбросить шаблон к значению по умолчанию?', confirmLabel: 'Сбросить' })))
        return;
      try {
        if (this.tab === 'okd') {
          const okdId = Number(this.filterTarget);
          await patch(`/okd/${okdId}/metrics/${row.metric.id}/reset-template`, {});
          await this.loadRows(String(okdId));
        } else if (this.tab === 'vm') {
          const vmId = Number(this.filterTarget);
          await patch(`/virtual-machine/${vmId}/metrics/${row.metric.id}/reset-template`, {});
          await this.loadRows(String(vmId));
        } else if (this.tab === 'apps') {
          const pecId = Number(this.filterTarget);
          await patch(`/product-env-config/${pecId}/metrics/${row.metric.id}/reset-template`, {});
          await this.loadRows(String(pecId));
        } else {
          const cfg = await patch('/collect-config/' + row.config.id + '/reset-template', {});
          const svc = this.findSvcByRowKey(this.filterTarget);
          row.config = cfg; row.isOverride = false;
          row.effectiveTemplate = row.metric.default_request_template;
          row.displayTemplate   = this._resolveVars(row.metric.default_request_template, svc);
          row.editMode = false;
        }
      } catch (e) { appToast('Ошибка: ' + e.message, { variant: 'error' }); }
    },

    async deleteCfg(row) {
      if (
        !(await appConfirmAsk({
          message: 'Удалить конфиг? Сбор метрики будет отключён.',
          confirmLabel: 'Удалить',
          variant: 'danger',
        }))
      )
        return;
      try {
        await del('/collect-config/' + row.config.id);
        const svc = this.findSvcByRowKey(this.filterSvc);
        row.config = null; row.isOverride = false;
        row.effectiveTemplate = row.metric.default_request_template;
        row.displayTemplate   = this._resolveVars(row.metric.default_request_template, svc);
        row.editMode = false;
      } catch (e) { appToast('Ошибка: ' + e.message, { variant: 'error' }); }
    },

    // Справка по переменным для текущего сервиса
    get varsHint() {
      const svc = this.findSvcByRowKey(this.filterSvc);
      if (!svc) return [];
      const infra  = svc.infra_type;
      const envCfg = this.productEnvConfigs.find(
        c => c.product_id === svc.product_id && c.environment_id === svc.environment_id
      );
      const nsOkd = envCfg?.okd?.namespace || envCfg?.okd_namespace;
      const hostname = svc.name || svc.code || '—';
      return [
        {
          name: '{namespace}',
          value:
            (infra === 'okd' || infra === 'okd_container') ? nsOkd || '—'
            : infra === 'vm' ? envCfg?.vm_namespace || '—'
            : '—',
        },
        { name: '{container}', value: svc.code || '' },
        { name: '{hostname}', value: hostname },
        { name: '{node-exporter-port}', value: '9100' },
      ];
    },

    fmtJson(obj) { return obj ? JSON.stringify(obj, null, 2) : '—'; },
    envName(id)  { return this.envs.find(e => e.id === id)?.name || '—'; },

    async exportTemplatesCsv() {
      try {
        let csv = await getText('/collect-config/templates/export');
        if (csv == null) csv = '';
        if (String(csv).trim() === '') {
          // Даже если строк нет — отдаём хотя бы заголовок, чтобы файл был “самодокументируемым”.
          csv = 'product_code;environment_code;object_type;object_name;metric_code;request_data_json\n';
        }
        const blob = new Blob([csv], { type: 'text/csv;charset=utf-8' });
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = `infraadvisor-collect-templates_${new Date().toISOString().slice(0, 10)}.csv`;
        document.body.appendChild(a);
        a.click();
        a.remove();
        URL.revokeObjectURL(url);
      } catch (e) {
        appToast('Ошибка экспорта CSV: ' + e.message, { variant: 'error' });
      }
    },

    async importTemplatesCsv(file) {
      if (!file) return;
      try {
        const text = await file.text();
        const res = await post('/collect-config/templates/import', { csv: text });
        const errs = (res && res.errors) ? res.errors : [];
        const created = res && res.created != null ? res.created : 0;
        const updated = res && res.updated != null ? res.updated : 0;
        const summary = `Импорт завершён. Создано: ${created}, обновлено: ${updated}.`;
        if (errs.length) {
          appNotifyAlert(
            'Импорт шаблонов CSV',
            `${summary}\n\nОшибки:\n${errs.slice(0, 20).join('\n')}`,
          );
        } else {
          appToast(summary, { variant: 'success' });
        }
      } catch (e) {
        appToast('Ошибка импорта CSV: ' + e.message, { variant: 'error' });
      }
    },
  };
}

/* =========================================================
   Config (CRUD: products / envs / services / catalog / rules)
   ========================================================= */
function pageConfig() {
  return {
    tab: 'products',
    tabs: [
      { id: 'products',  label: 'Продукты'              },
      { id: 'services',  label: 'Контейнеры OKD'        },
      { id: 'okd',       label: 'OKD'                   },
      { id: 'vms',       label: 'Виртуальные машины'    },
      { id: 'catalog',   label: 'Каталог метрик'       },
      { id: 'rules',     label: 'Правила рекомендаций' },
      { id: 'thresholds',label: 'Пороги'                },
      { id: 'dicts',     label: 'Справочники'           },
      { id: 'tags',      label: 'Тэги'                  },
    ],
    products: [], envs: [], services: [], okdRows: [], vmRows: [], catalog: [], rules: [], thresholds: [],
    productEnvConfigs: [],
    editingId: null, form: {}, err: '', saving: false,
    /** Вкладка «Сервисы»: подсветка полей с ошибкой валидации / 409 */
    svcFieldErr: {},
    /** Вкладка «Сервисы»: уточнение редактирования при дублях id (контекст PEC) */
    editingServiceKey: null,
    expandedSvcKey: null,
    editingSvcTagKey: null,
    serviceEditTags: [],
    expandedProductId: null,
    productEnvDraft: {},
    savingEnvs: false,
    svcMetrics: {},
    togglingMetric: null,
    // keycloak-метрики продуктов: { [pecId]: [...] }
    pecMetrics: {},
    togglingPecMetric: null,
    expandedPecMetricId: null,   // "pecId_metricId" раскрытого редактора шаблона
    editingPecMetricId:  null,   // "pecId_metricId" метрики в режиме редактирования
    pecMetricTplDraft: {},       // { [pecId_metricId]: jsonString }
    pecMetricTplErr: {},
    savingPecTpl: false,

    // Фильтры вкладки «Контейнеры OKD»
    svcFilterProduct: '',
    svcFilterName: '',

    okdFilterProduct: '',
    okdFilterEnv: '',
    editingOkdId: null,
    okdEditNamespace: '',
    okdEditTags: [],
    /** OKD: форма создания записи OKD */
    showNewOkdForm: false,
    newOkdForm: { product_id: '', environment_id: '', namespace: '' },
    newOkdFormTags: [],
    okdCreateErrFields: {},
    expandedOkdId: null,
    okdMetrics: {},
    togglingOkdMetric: null,

    vmFilterProduct: '',
    vmFilterEnv: '',
    showNewVmForm: false,
    newVmForm: { product_id: '', environment_id: '', host_name: '', ip: '' },
    newVmFormTags: [],
    vmCreateErrFields: {},
    editingVmId: null,
    vmEditForm: { host_name: '', ip: '' },
    vmEditTags: [],
    expandedVmId: null,
    vmMetrics: {},
    togglingVmMetric: null,

    /** Импорт инфраструктуры из CSV (вкладка «Продукты»). */
    importingCsv: false,
    csvImportHint: '',

    // Фильтры вкладки «Каталог метрик»
    catFilterInfra: '',
    catFilterCode: '',

    // Редактирование шаблона каталога
    expandedCatalogId: null,
    catalogTplDraft:   {},
    catalogTplErr:     {},
    savingTpl:         false,

    // Фильтры вкладки «Правила рекомендаций»
    ruleFilterInfra: '',
    ruleFilterName: '',
    ruleFilterMetric: '',

    // Вкладка «Пороги»
    thrFilter: '',
    thrDraft: {},
    savingThrCode: '',

    // Вкладка «Тэги»
    tags: [],
    tagFilter: '',
    selectedTagId: null,
    tagsBusy: false,
    unlinkAllBusy: false,

    // ── Выбор тэгов (чипсы + подсказки) ──────────────────────────────────────
    tagPickInput: '',
    tagPickOpen: false,
    tagPickFor: 'form', // 'form' | 'okd_new' | 'okd_edit' | 'vm_new' | 'vm_edit' | 'service_edit'

    openTagPicker(kind) {
      // Важно: НЕ очищаем поле при каждом вводе, иначе печатать невозможно.
      // Очищаем только при переключении "контекста" (какой объект редактируем).
      const next = kind || 'form';
      if (this.tagPickFor !== next) {
        this.tagPickInput = '';
      }
      this.tagPickFor = next;
      this.tagPickOpen = true;
    },
    closeTagPicker() {
      this.tagPickOpen = false;
      this.tagPickInput = '';
    },
    normalizeTagCodeLoose(raw) {
      const s = String(raw || '').trim().toLowerCase();
      if (!s) return '';
      return s
        .replace(/\s+/g, '_')
        .replace(/[^\p{L}\p{N}_-]+/gu, '_')
        .replace(/_+/g, '_')
        .replace(/^_+|_+$/g, '');
    },
    _tagPickListRef(kind) {
      if (kind === 'okd_new') return this.newOkdFormTags;
      if (kind === 'okd_edit') return this.okdEditTags;
      if (kind === 'vm_new') return this.newVmFormTags;
      if (kind === 'vm_edit') return this.vmEditTags;
      if (kind === 'service_edit') return this.serviceEditTags;
      return this.form.tags;
    },
    get tagPickSelected() {
      const xs = this._tagPickListRef(this.tagPickFor);
      return Array.isArray(xs) ? xs : [];
    },
    get tagPickSuggestions() {
      const q = String(this.tagPickInput || '').trim().toLowerCase();
      if (q.length < 2) return [];
      const sel = new Set((this.tagPickSelected || []).map(x => String(x)));
      return (this.tags || [])
        .map(t => t?.code)
        .filter(Boolean)
        .filter(code => !sel.has(String(code)))
        .filter(code => String(code).toLowerCase().includes(q))
        .slice(0, 20);
    },
    addTagToPicker(code) {
      const c = this.normalizeTagCodeLoose(code);
      if (!c) return;
      // Разрешаем добавлять только тэги, которые уже есть в справочнике.
      // Иначе пользователи легко "сохраняют кусок слова" и потом объект не сохранить на бэке.
      const exists = (this.tags || []).some(t => String(t?.code || '').toLowerCase() === c);
      if (!exists) {
        appToast('Выберите тэг из подсказок (нельзя сохранять "кусок" текста).', { variant: 'warn' });
        return;
      }
      const cur = this.tagPickSelected;
      if (cur.includes(c)) return;
      const next = [...cur, c];
      if (this.tagPickFor === 'okd_new') this.newOkdFormTags = next;
      else if (this.tagPickFor === 'okd_edit') this.okdEditTags = next;
      else if (this.tagPickFor === 'vm_new') this.newVmFormTags = next;
      else if (this.tagPickFor === 'vm_edit') this.vmEditTags = next;
      else if (this.tagPickFor === 'service_edit') this.serviceEditTags = next;
      else this.form.tags = next;
      this.tagPickInput = '';
      this.tagPickOpen = true;
    },
    removeTagFromPicker(code) {
      const c = String(code || '');
      const cur = this.tagPickSelected;
      const next = cur.filter(x => String(x) !== c);
      if (this.tagPickFor === 'okd_new') this.newOkdFormTags = next;
      else if (this.tagPickFor === 'okd_edit') this.okdEditTags = next;
      else if (this.tagPickFor === 'vm_new') this.newVmFormTags = next;
      else if (this.tagPickFor === 'vm_edit') this.vmEditTags = next;
      else if (this.tagPickFor === 'service_edit') this.serviceEditTags = next;
      else this.form.tags = next;
    },

    _restoreFromUrl() {
      const nav = Alpine.store('nav');
      const q = nav?.query || {};
      const tab = String(q.tab || '').trim();
      if (tab) this.tab = tab;

      this.svcFilterProduct = String(q.svcProduct || this.svcFilterProduct || '');
      this.svcFilterName = String(q.svcName || this.svcFilterName || '');

      this.okdFilterProduct = String(q.okdProduct || this.okdFilterProduct || '');
      this.okdFilterEnv = String(q.okdEnv || this.okdFilterEnv || '');

      this.vmFilterProduct = String(q.vmProduct || this.vmFilterProduct || '');
      this.vmFilterEnv = String(q.vmEnv || this.vmFilterEnv || '');

      this.catFilterInfra = String(q.catInfra || this.catFilterInfra || '');
      this.catFilterCode = String(q.catCode || this.catFilterCode || '');

      this.ruleFilterInfra = String(q.ruleInfra || this.ruleFilterInfra || '');
      this.ruleFilterName = String(q.ruleName || this.ruleFilterName || '');
      this.ruleFilterMetric = String(q.ruleMetric || this.ruleFilterMetric || '');

      this.thrFilter = String(q.thr || this.thrFilter || '');

      this.tagFilter = String(q.tag || this.tagFilter || '');
      if (q.tagId != null && String(q.tagId).trim() !== '') {
        const n = Number(q.tagId);
        if (Number.isFinite(n)) this.selectedTagId = n;
      }
    },

    _syncUrlReplace() {
      const nav = Alpine.store('nav');
      const q = {
        tab: this.tab || '',
        svcProduct: this.svcFilterProduct || '',
        svcName: this.svcFilterName || '',
        okdProduct: this.okdFilterProduct || '',
        okdEnv: this.okdFilterEnv || '',
        vmProduct: this.vmFilterProduct || '',
        vmEnv: this.vmFilterEnv || '',
        catInfra: this.catFilterInfra || '',
        catCode: this.catFilterCode || '',
        ruleInfra: this.ruleFilterInfra || '',
        ruleName: this.ruleFilterName || '',
        ruleMetric: this.ruleFilterMetric || '',
        thr: this.thrFilter || '',
        tag: this.tagFilter || '',
        tagId: this.selectedTagId == null ? '' : String(this.selectedTagId),
      };
      nav.replace('config', { query: q });
    },

    onTabChanged(nextTab) {
      this.tab = String(nextTab || 'products');
      this.editingId = null;
      this.editingServiceKey = null;
      this.expandedOkdId = null;
      this.expandedVmId = null;
      this.form = {};
      this._syncUrlReplace();
    },

    onFiltersChanged() {
      // Лёгкая нормализация, чтобы URL оставался аккуратным.
      this.svcFilterProduct = String(this.svcFilterProduct || '');
      this.svcFilterName = String(this.svcFilterName || '');
      this.okdFilterProduct = String(this.okdFilterProduct || '');
      this.okdFilterEnv = String(this.okdFilterEnv || '');
      this.vmFilterProduct = String(this.vmFilterProduct || '');
      this.vmFilterEnv = String(this.vmFilterEnv || '');
      this.catFilterInfra = String(this.catFilterInfra || '');
      this.catFilterCode = String(this.catFilterCode || '');
      this.ruleFilterInfra = String(this.ruleFilterInfra || '');
      this.ruleFilterName = String(this.ruleFilterName || '');
      this.ruleFilterMetric = String(this.ruleFilterMetric || '');
      this.thrFilter = String(this.thrFilter || '');
      this.tagFilter = String(this.tagFilter || '');
      this._syncUrlReplace();
    },

    get filteredTags() {
      const q = String(this.tagFilter || '').trim().toLowerCase();
      if (!q) return (this.tags || []).slice().sort((a, b) => String(a.code||'').localeCompare(String(b.code||'')));
      return (this.tags || [])
        .filter(t =>
          (t.code && String(t.code).toLowerCase().includes(q))
        )
        .sort((a, b) => String(a.code||'').localeCompare(String(b.code||'')));
    },

    get selectedTag() {
      const id = this.selectedTagId;
      if (id == null) return null;
      return (this.tags || []).find(t => Number(t.id) === Number(id)) || null;
    },

    tagUsage(tagCode) {
      const code = String(tagCode || '').trim();
      if (!code) return { vms: [], okd: [], services: [], metrics: [], rules: [] };
      const has = (xs) => Array.isArray(xs) && xs.some(x => String(x) === code);
      return {
        vms: (this.vmRows || []).filter(v => has(v.tags)),
        okd: (this.okdRows || []).filter(o => has(o.tags)),
        services: (this.services || []).filter(s => has(s.tags)),
        metrics: (this.catalog || []).filter(m => has(m.tags)),
        rules: (this.rules || []).filter(r => has(r.tags)),
      };
    },

    /** Для аккордеона: какая группа должна быть открыта первой (первая непустая). */
    defaultOpenBlockForTag(tagCode) {
      const u = this.tagUsage(tagCode);
      if (u.services.length) return 'services';
      if (u.okd.length) return 'okd';
      if (u.vms.length) return 'vms';
      if (u.metrics.length) return 'metrics';
      if (u.rules.length) return 'rules';
      return null;
    },

    tagIsDeletable(tag) {
      if (!tag) return false;
      const u = this.tagUsage(tag.code);
      return !u.vms.length && !u.okd.length && !u.services.length && !u.metrics.length && !u.rules.length;
    },

    normalizeTagCode(raw) {
      const s = String(raw || '').trim().toLowerCase();
      if (!s) return '';
      // Нормализация «для чайников»:
      // - пробелы → подчёркивание
      // - разрешаем латиницу/кириллицу/цифры
      // - остальные символы → подчёркивание
      // Пример: "Rabbit MQ" → "rabbit_mq", "ОС Windows" → "ос_windows"
      return s
        .replace(/\s+/g, '_')
        // Unicode letters/digits + "_" + "-"
        .replace(/[^\p{L}\p{N}_-]+/gu, '_')
        .replace(/_+/g, '_')
        .replace(/^_+|_+$/g, '');
    },

    get filteredRules() {
      const name   = this.ruleFilterName.trim().toLowerCase();
      const metric = this.ruleFilterMetric.trim().toUpperCase();
      return this.rules.filter(r =>
        (!this.ruleFilterInfra || r.infra_type === this.ruleFilterInfra) &&
        (!name   || r.name.toLowerCase().includes(name)) &&
        (!metric || (r.formula || '').toUpperCase().includes(metric))
      );
    },

    get filteredCatalog() {
      const q = this.catFilterCode.trim().toLowerCase();
      return this.catalog.filter(m =>
        (!this.catFilterInfra || m.infra_type === this.catFilterInfra) &&
        (!q || m.code.toLowerCase().includes(q))
      );
    },

    get filteredConfigServices() {
      const q = this.svcFilterName.trim().toLowerCase();
      const fp = this.svcFilterProduct ? String(this.svcFilterProduct) : '';
      const onlyOkd = (this.services || []).filter(s =>
        s.infra_type === 'okd_container' &&
        (!fp || String(s.product_id ?? '') === fp) &&
        (!q
          || s.code.toLowerCase().includes(q)
          || (s.name && String(s.name).toLowerCase().includes(q)))
      );
      // Дедупликация по container.id: активность метрик действует на все контуры
      const byId = new Map();
      for (const s of onlyOkd) {
        if (s?.id == null) continue;
        if (!byId.has(s.id)) byId.set(s.id, s);
      }
      return Array.from(byId.values()).sort((a, b) => String(a.code || '').localeCompare(String(b.code || '')));
    },

    get filteredOkdRows() {
      const fp = this.okdFilterProduct ? String(this.okdFilterProduct) : '';
      const fe = this.okdFilterEnv ? String(this.okdFilterEnv) : '';
      return (this.okdRows || []).filter(o =>
        (!fp || String(o.product_id ?? '') === fp) &&
        (!fe || String(o.environment_id ?? '') === fe)
      );
    },

    get filteredVmRows() {
      const fp = this.vmFilterProduct ? String(this.vmFilterProduct) : '';
      const fe = this.vmFilterEnv ? String(this.vmFilterEnv) : '';
      return (this.vmRows || []).filter(v =>
        (!fp || String(v.product_id ?? '') === fp) &&
        (!fe || String(v.environment_id ?? '') === fe)
      );
    },

    okdsForServiceForm() {
      const pid = this.form.application_id != null && this.form.application_id !== ''
        ? Number(this.form.application_id)
        : null;
      if (pid == null || Number.isNaN(pid)) return [];
      return (this.okdRows || []).filter(o => Number(o.product_id) === pid);
    },

    /**
     * После <template x-for> внутри <select> опции появляются на следующий микротик —
     * без этого нативный select часто остаётся на «—», хотя x-model уже задан.
     */
    syncSelectFromForm(el, field) {
      const run = () => {
        if (!el || el.tagName !== 'SELECT') return;
        const v = this.form[field];
        if (v === '' || v == null) return;
        el.value = String(v);
        // синхронизация с x-model на <select> (только el.value недостаточно)
        el.dispatchEvent(new Event('change', { bubbles: true }));
      };
      if (typeof Alpine !== 'undefined' && Alpine.nextTick) {
        Alpine.nextTick(() => Alpine.nextTick(run));
      } else {
        queueMicrotask(() => queueMicrotask(run));
      }
    },

    /** Валидация формы сервиса перед сохранением */
    validateServiceForSave(isNew) {
      this.svcFieldErr = {};
      let ok = true;
      const code = this.form.code != null ? String(this.form.code).trim() : '';
      if (!code) {
        this.svcFieldErr.code = true;
        ok = false;
      }
      if (isNew) {
        if (this.form.application_id === '' || this.form.application_id == null) {
          this.svcFieldErr.application_id = true;
          ok = false;
        }
        if (this.form.okd_id === '' || this.form.okd_id == null) {
          this.svcFieldErr.okd_id = true;
          ok = false;
        }
      } else {
        if (this.form.okd_id === '' || this.form.okd_id == null) {
          this.svcFieldErr.okd_id = true;
          ok = false;
        }
        if (this.form.okd_pod_id === '' || this.form.okd_pod_id == null) {
          this.svcFieldErr.okd_id = true;
          ok = false;
        }
      }
      return ok;
    },

    svcContextKey(s) {
      return svcContextKey(s);
    },

    beginEditServiceTags(s) {
      this.editingSvcTagKey = svcContextKey(s);
      this.serviceEditTags = Array.isArray(s.tags) ? [...s.tags] : [];
      this.err = '';
    },
    cancelEditServiceTags() {
      this.editingSvcTagKey = null;
      this.serviceEditTags = [];
      this.closeTagPicker();
    },
    async saveServiceTags(s) {
      this.err = '';
      const key = svcContextKey(s);
      if (this.editingSvcTagKey !== key) return;
      try {
        await put(`/service/${s.id}/tags`, { tag_codes: this.serviceEditTags || [] });
        s.tags = [...(this.serviceEditTags || [])];
        this.cancelEditServiceTags();
        appToast('Тэги сохранены.', { variant: 'success' });
      } catch (e) {
        this.err = 'Не удалось сохранить тэги контейнера: ' + e.message;
      }
    },

    async saveNewOkd() {
      this.err = '';
      this.okdCreateErrFields = {};
      const pid = String(this.newOkdForm.product_id || '').trim();
      const eid = String(this.newOkdForm.environment_id || '').trim();
      const ns = (this.newOkdForm.namespace && String(this.newOkdForm.namespace).trim()) || '';
      if (!pid) this.okdCreateErrFields.product_id = true;
      if (!eid) this.okdCreateErrFields.environment_id = true;
      if (!ns) this.okdCreateErrFields.namespace = true;
      if (!pid || !eid || !ns) {
        this.err = 'Выберите продукт и контур, укажите namespace кластера.';
        return;
      }
      this.saving = true;
      try {
        const created = await post('/okd/', {
          product_id: Number(pid),
          environment_id: Number(eid),
          namespace: ns,
        });
        if (created && created.id && Array.isArray(this.newOkdFormTags) && this.newOkdFormTags.length) {
          await put(`/okd/${created.id}/tags`, { tag_codes: this.newOkdFormTags });
        }
        this.newOkdForm = { product_id: '', environment_id: '', namespace: '' };
        this.newOkdFormTags = [];
        this.showNewOkdForm = false;
        await this.load();
      } catch (e) {
        if (e.status === 409) {
          this.okdCreateErrFields.namespace = true;
        }
        this.err = 'Не удалось создать OKD: ' + e.message;
      }
      this.saving = false;
    },

    beginEditOkd(o) {
      if (this.expandedOkdId === o.id) this.expandedOkdId = null;
      this.editingOkdId = o.id;
      this.okdEditNamespace = o.namespace || '';
      this.okdEditTags = Array.isArray(o.tags) ? [...o.tags] : [];
      this.err = '';
    },
    cancelEditOkd() {
      this.editingOkdId = null;
      this.okdEditNamespace = '';
      this.okdEditTags = [];
    },
    async saveOkdEdit(id) {
      this.err = '';
      const ns = (this.okdEditNamespace && String(this.okdEditNamespace).trim()) || '';
      if (!ns) {
        this.err = 'Укажите namespace.';
        return;
      }
      this.saving = true;
      try {
        await patch('/okd/' + id, { namespace: ns });
        await put(`/okd/${id}/tags`, { tag_codes: this.okdEditTags });
        this.cancelEditOkd();
        await this.load();
      } catch (e) {
        this.err = 'Не удалось сохранить OKD: ' + e.message;
      }
      this.saving = false;
    },
    async deleteOkd(o) {
      if (
        !(await appConfirmAsk({
          message:
            'Удалить OKD «' +
            (o.namespace || '') +
            '»? Будут удалены привязки сервисов к этому кластеру (okd_pod) и конфиги сбора метрик кластера; сами сервисы останутся.',
          confirmLabel: 'Удалить',
          variant: 'danger',
        }))
      ) {
        return;
      }
      this.err = '';
      try {
        await del('/okd/' + o.id);
        if (this.expandedOkdId === o.id) this.expandedOkdId = null;
        if (this.okdMetrics[o.id]) delete this.okdMetrics[o.id];
        if (this.editingOkdId === o.id) this.cancelEditOkd();
        await this.load();
      } catch (e) {
        this.err = 'Не удалось удалить OKD: ' + e.message;
      }
    },

    async saveNewVm() {
      this.err = '';
      this.vmCreateErrFields = {};
      const pid = String(this.newVmForm.product_id || '').trim();
      const eid = String(this.newVmForm.environment_id || '').trim();
      const hn = (this.newVmForm.host_name && String(this.newVmForm.host_name).trim()) || '';
      const ip = (this.newVmForm.ip && String(this.newVmForm.ip).trim()) || '';
      if (!pid) this.vmCreateErrFields.product_id = true;
      if (!eid) this.vmCreateErrFields.environment_id = true;
      if (!hn && !ip) this.vmCreateErrFields.host_ip = true;
      if (!pid || !eid || (!hn && !ip)) {
        this.err = 'Выберите продукт и контур, укажите host name и/или IP.';
        return;
      }
      this.saving = true;
      try {
        const created = await post('/virtual-machine/', {
          product_id: Number(pid),
          environment_id: Number(eid),
          host_name: hn || null,
          ip: ip || null,
        });
        if (created && created.id && Array.isArray(this.newVmFormTags) && this.newVmFormTags.length) {
          await put(`/virtual-machine/${created.id}/tags`, { tag_codes: this.newVmFormTags });
        }
        this.newVmForm = { product_id: '', environment_id: '', host_name: '', ip: '' };
        this.newVmFormTags = [];
        this.showNewVmForm = false;
        await this.load();
      } catch (e) {
        this.err = 'Не удалось создать ВМ: ' + e.message;
      }
      this.saving = false;
    },
    beginEditVm(v) {
      if (this.expandedVmId === v.id) this.expandedVmId = null;
      this.editingVmId = v.id;
      this.vmEditForm = { host_name: v.host_name || '', ip: v.ip || '' };
      this.vmEditTags = Array.isArray(v.tags) ? [...v.tags] : [];
      this.err = '';
    },
    cancelEditVm() {
      this.editingVmId = null;
      this.vmEditForm = { host_name: '', ip: '' };
      this.vmEditTags = [];
    },
    async saveVmEdit(id) {
      this.err = '';
      const hn = (this.vmEditForm.host_name && String(this.vmEditForm.host_name).trim()) || '';
      const ip = (this.vmEditForm.ip && String(this.vmEditForm.ip).trim()) || '';
      if (!hn && !ip) {
        this.err = 'Укажите host name и/или IP.';
        return;
      }
      this.saving = true;
      try {
        await patch('/virtual-machine/' + id, { host_name: hn || null, ip: ip || null });
        await put(`/virtual-machine/${id}/tags`, { tag_codes: this.vmEditTags });
        this.cancelEditVm();
        await this.load();
      } catch (e) {
        this.err = 'Не удалось сохранить ВМ: ' + e.message;
      }
      this.saving = false;
    },
    async deleteVm(v) {
      const label = v.host_name || v.ip || 'запись';
      if (
        !(await appConfirmAsk({
          message:
            'Удалить виртуальную машину «' +
            label +
            '»? Будут удалены конфиги сбора метрик (vm_collect_config) для этой ВМ.',
          confirmLabel: 'Удалить',
          variant: 'danger',
        }))
      ) {
        return;
      }
      this.err = '';
      try {
        await del('/virtual-machine/' + v.id);
        if (this.expandedVmId === v.id) this.expandedVmId = null;
        if (this.vmMetrics[v.id]) delete this.vmMetrics[v.id];
        if (this.editingVmId === v.id) this.cancelEditVm();
        await this.load();
      } catch (e) {
        this.err = 'Не удалось удалить ВМ: ' + e.message;
      }
    },

    AGGREGATIONS: [
      { value: 'max',  label: 'max — максимум за период'     },
      { value: 'min',  label: 'min — минимум за период'      },
      { value: 'avg',  label: 'avg — среднее за период'      },
      { value: 'last', label: 'last — последнее значение'    },
    ],
    HANDLER_TYPES: [
      { value: 'prometheus', label: 'Prometheus / PromQL',   desc: 'OKD, VM, Docker (cAdvisor) — опрос через Prometheus Query API' },
      { value: 'keycloak',  label: 'Keycloak Events API',  desc: 'Авторизация / выход / ошибки входа через Keycloak REST Events' },
      { value: 'docker',    label: 'Docker API',           desc: 'Метрики контейнеров напрямую через Docker Engine API' },
    ],
    // Справочники из БД (загружаются при load(); используются в табе "Справочники")
    dictHandlerTypes: [],
    dictAggregationPolicies: [],
    dictInfraTypes: [],
    TEMPLATE_VARS: [
      { name: '{namespace}', infra: null,        desc: 'OKD namespace' },
      { name: '{container}', infra: null,        desc: 'Код сервиса (service.code)' },
      { name: '{hostname}',  infra: null,        desc: 'Имя (service.name) в шаблоне сбора' },
      { name: '{node-exporter-port}', infra: 'vm', desc: 'node-exporter-port — порт экспортера метрик на хосте' },
      { name: '{realm}',     infra: 'keycloak',  desc: 'Keycloak realm в конфиге product_environment (keycloak_realm)' },
    ],

    catalogTemplateVars(infraType) {
      if (infraType === 'keycloak') {
        return this.TEMPLATE_VARS.filter(v => v.infra === 'keycloak');
      }
      if (infraType === 'vm') {
        return this.TEMPLATE_VARS.filter(v => v.infra !== 'keycloak');
      }
      return this.TEMPLATE_VARS.filter(v => v.infra !== 'keycloak');
    },
    STATUSES: [
      { value: 'add_cpu',         label: '▲ Увеличить CPU'     },
      { value: 'reduce_cpu',      label: '▼ Снизить CPU'       },
      { value: 'add_ram',         label: '▲ Увеличить RAM'     },
      { value: 'reduce_ram',      label: '▼ Снизить RAM'       },
      { value: 'expand_disk',     label: '▲ Расширить диск'    },
      { value: 'overload',        label: '! Перегрузка'        },
      { value: 'security_review', label: '⚠ Проверить безоп.' },
      { value: 'ok',              label: '✓ Норма'             },
    ],

    /** Краткий текст по счётчикам ответа POST /infra/import (поля в snake_case). */
    formatCsvImportResult(data) {
      if (!data || typeof data !== 'object') {
        return 'Импорт выполнен.';
      }
      const n = (k) => (data[k] != null ? data[k] : '—');
      return (
        `Строк в файле: ${n('rows_total')}, уникальных: ${n('rows_unique')}, ` +
        `дубликатов в файле пропущено: ${n('skipped_duplicate_in_file')}. ` +
        `Создано — продуктов: ${n('created_products')}, связей продукт–контур: ${n('created_pec')}, ` +
        `OKD: ${n('created_okd')}, ВМ: ${n('created_vm')}. ` +
        `Уже было (пропуск): OKD ${n('skipped_okd_idempotent')}, ВМ ${n('skipped_vm_idempotent')}.`
      );
    },

    openCsvImportPicker() {
      this.csvImportHint = '';
      const el = this.$refs.csvImportInput;
      if (el) el.click();
    },

    async onCsvImportChange(ev) {
      const input = ev.target;
      const file = input.files && input.files[0];
      input.value = '';
      if (!file) return;
      this.importingCsv = true;
      this.err = '';
      this.csvImportHint = '';
      try {
        const fd = new FormData();
        fd.append('file', file, file.name);
        const data = await postFormData('/infra/import', fd);
        this.csvImportHint = this.formatCsvImportResult(data);
        await this.load();
      } catch (e) {
        console.error(e);
        this.err = 'Импорт CSV: ' + (e.message || String(e));
      } finally {
        this.importingCsv = false;
      }
    },

    /**
     * Экспорт OKD и ВМ в CSV — тот же формат, что и для POST /infra/import (разделитель «;», заголовок как у парсера).
     * Символы «;» и переносы строк в полях заменяются, иначе файл нельзя будет снова импортировать.
     */
    async downloadInfraCsvExport() {
      try {
        let csv = await getText('/infra/export');
        if (csv == null) csv = '';
        if (String(csv).trim() === '') {
          csv = '\uFEFF' + 'product_code;product_name;kontur;type;name;ip;tags\n';
        }
        const blob = new Blob([csv], { type: 'text/csv;charset=utf-8' });
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        const d = new Date();
        const pad = (n) => String(n).padStart(2, '0');
        const fname = `infra-export-${d.getFullYear()}${pad(d.getMonth() + 1)}${pad(d.getDate())}-${pad(d.getHours())}${pad(d.getMinutes())}.csv`;
        a.href = url;
        a.download = fname;
        a.rel = 'noopener';
        document.body.appendChild(a);
        a.click();
        a.remove();
        URL.revokeObjectURL(url);
      } catch (e) {
        console.error(e);
        this.err = 'Экспорт CSV: ' + (e.message || String(e));
      }
    },

    async load() {
      this._restoreFromUrl();
      this.err = '';
      this.svcFieldErr = {};
      this.editingOkdId = null;
      this.okdEditNamespace = '';
      this.showNewOkdForm = false;
      this.okdCreateErrFields = {};
      this.editingVmId = null;
      this.vmEditForm = { host_name: '', ip: '' };
      this.showNewVmForm = false;
      this.newVmForm = { product_id: '', environment_id: '', host_name: '', ip: '' };
      this.vmCreateErrFields = {};
      // После импорта CSV / правок в БД кэши метрик иначе показывают старые «выключено» без повторного GET.
      this.expandedOkdId = null;
      this.expandedVmId = null;
      this.expandedSvcKey = null;
      this.okdMetrics = {};
      this.vmMetrics = {};
      this.svcMetrics = {};
      try {
        // Важно: часть справочников (например /tags) не критична для работы базовых вкладок.
        // Если такой эндпоинт временно недоступен — не блокируем загрузку всей конфигурации.
        const [p, e, s, okd, vm, c, r, thr, pec, dHandlers, dAgg, dInfra] = await Promise.all([
          get('/product/'), get('/environment/'), get('/service/'),
          get('/okd/'), get('/virtual-machine/'),
          get('/metric-catalog/'), get('/recommendation-rules/'),
          get('/rule-thresholds/'),
          get('/product-env-config/'),
          get('/dict/handler-types'),
          get('/dict/aggregation-policies'),
          get('/dict/infra-types'),
        ]);
        this.products = p; this.envs = e; this.services = s;
        this.okdRows = okd; this.vmRows = vm;
        this.catalog = c; this.rules = r;
        this.thresholds = Array.isArray(thr) ? thr : [];
        this.productEnvConfigs = pec;
        this.dictHandlerTypes = dHandlers || [];
        this.dictAggregationPolicies = dAgg || [];
        this.dictInfraTypes = dInfra || [];
        try {
          const tags = await get('/tags');
          this.tags = Array.isArray(tags) ? tags : [];
        } catch (e) {
          console.warn('config: /tags недоступен, продолжаем без тэгов', e);
          this.tags = [];
        }
      } catch (e) {
        console.error(e);
        this.err = 'Не удалось загрузить конфигурацию: ' + (e.message || String(e));
      }
    },

    selectTag(t) {
      if (!t) {
        this.selectedTagId = null;
        this._syncUrlReplace();
        return;
      }
      this.selectedTagId = t.id;
      this._syncUrlReplace();
    },

    async addTagFromFilter() {
      const raw = String(this.tagFilter || '').trim();
      if (!raw) return;
      const code = this.normalizeTagCode(raw);
      if (!code) return;
      this.tagsBusy = true;
      try {
        const created = await post('/tags', { code });
        this.tags = [...(this.tags || []), created];
        this.tagFilter = '';
        this.selectedTagId = created.id;
        appToast('Тэг добавлен: ' + created.code, { variant: 'success' });
      } catch (e) {
        appToast('Не удалось добавить тэг: ' + e.message, { variant: 'error' });
      }
      this.tagsBusy = false;
    },

    async deleteTag(t) {
      if (!t) return;
      if (!this.tagIsDeletable(t)) {
        appToast('Нельзя удалить: тэг привязан к объектам/метрикам/правилам.', { variant: 'error' });
        return;
      }
      const ok = await appConfirmAsk({
        title: 'Удалить тэг?',
        message: `Тэг «${t.code}» будет удалён без возможности восстановления.\n\nПродолжить?`,
        confirmLabel: 'Удалить',
        cancelLabel: 'Отмена',
        variant: 'danger',
      });
      if (!ok) return;
      this.tagsBusy = true;
      try {
        await del('/tags/' + encodeURIComponent(t.id));
        this.tags = (this.tags || []).filter(x => Number(x.id) !== Number(t.id));
        if (Number(this.selectedTagId) === Number(t.id)) this.selectedTagId = null;
        appToast('Тэг удалён: ' + t.code, { variant: 'success' });
      } catch (e) {
        appToast('Не удалось удалить тэг: ' + e.message, { variant: 'error' });
      }
      this.tagsBusy = false;
    },

    async unlinkTagFromItem(kind, item, tagCode) {
      const code = String(tagCode || '').trim();
      if (!item || !code) return;
      const current = Array.isArray(item.tags) ? item.tags : [];
      if (!current.includes(code)) return;
      const next = current.filter(x => String(x) !== code);

      // У объектов инфры должен быть хотя бы один тэг.
      const infraObject = kind === 'vm' || kind === 'okd' || kind === 'service';
      if (infraObject && next.length === 0) {
        appToast('Нельзя отвязать последний тэг у объекта инфры.', { variant: 'error' });
        return;
      }

      const labels = {
        vm: 'VM',
        okd: 'OKD',
        service: 'Контейнер',
        metric: 'Метрика',
        rule: 'Правило',
      };
      const name =
        kind === 'metric' ? (item.code || item.name || '') :
        kind === 'rule' ? (item.name || '') :
        (item.code || item.name || item.namespace || '');

      const ok = await appConfirmAsk({
        title: 'Отвязать тэг?',
        message: `Отвязать тэг «${code}» от: ${labels[kind] || 'объекта'} «${name}»?\n\nЭто повлияет на подбор метрик и правил.`,
        confirmLabel: 'Отвязать',
        cancelLabel: 'Отмена',
        variant: 'danger',
      });
      if (!ok) return;

      this.tagsBusy = true;
      try {
        if (kind === 'vm') await put(`/virtual-machine/${item.id}/tags`, { tag_codes: next });
        else if (kind === 'okd') await put(`/okd/${item.id}/tags`, { tag_codes: next });
        else if (kind === 'service') await put(`/service/${item.id}/tags`, { tag_codes: next });
        else if (kind === 'metric') await put(`/metric-catalog/${item.id}/tags`, { tag_codes: next });
        else if (kind === 'rule') await put(`/recommendation-rules/${item.id}/tags`, { tag_codes: next });
        item.tags = next;
        appToast('Отвязано.', { variant: 'success' });
      } catch (e) {
        appToast('Не удалось отвязать: ' + e.message, { variant: 'error' });
      }
      this.tagsBusy = false;
    },

    async unlinkAllForSelectedTag() {
      const t = this.selectedTag;
      if (!t) return;
      const code = t.code;
      const u = this.tagUsage(code);
      const total = u.vms.length + u.okd.length + u.services.length + u.metrics.length + u.rules.length;
      if (!total) return;
      const ok = await appConfirmAsk({
        title: 'Отвязать все связи?',
        message:
          `Тэг «${code}» будет отвязан от всех связанных объектов/метрик/правил (${total} шт.).\n\n` +
          `Внимание: это может изменить подбор метрик и правил.\n\nПродолжить?`,
        confirmLabel: 'Отвязать всё',
        cancelLabel: 'Отмена',
        variant: 'danger',
      });
      if (!ok) return;

      this.unlinkAllBusy = true;
      try {
        // Последовательно: проще и надёжнее (и не устраиваем DDOS на бэкенд).
        const tasks = [];
        for (const x of u.vms) tasks.push({ kind: 'vm', item: x });
        for (const x of u.okd) tasks.push({ kind: 'okd', item: x });
        for (const x of u.services) tasks.push({ kind: 'service', item: x });
        for (const x of u.metrics) tasks.push({ kind: 'metric', item: x });
        for (const x of u.rules) tasks.push({ kind: 'rule', item: x });

        let okCount = 0;
        let skipped = 0;
        for (const task of tasks) {
          const item = task.item;
          const cur = Array.isArray(item.tags) ? item.tags : [];
          if (!cur.includes(code)) continue;
          const next = cur.filter(v => String(v) !== String(code));
          const infraObject = task.kind === 'vm' || task.kind === 'okd' || task.kind === 'service';
          if (infraObject && next.length === 0) {
            skipped++;
            continue;
          }
          try {
            if (task.kind === 'vm') await put(`/virtual-machine/${item.id}/tags`, { tag_codes: next });
            else if (task.kind === 'okd') await put(`/okd/${item.id}/tags`, { tag_codes: next });
            else if (task.kind === 'service') await put(`/service/${item.id}/tags`, { tag_codes: next });
            else if (task.kind === 'metric') await put(`/metric-catalog/${item.id}/tags`, { tag_codes: next });
            else if (task.kind === 'rule') await put(`/recommendation-rules/${item.id}/tags`, { tag_codes: next });
            item.tags = next;
            okCount++;
          } catch (_) {
            // Ошибки не валим целиком; в конце покажем итог.
            skipped++;
          }
        }
        if (skipped) {
          appToast(`Отвязано: ${okCount}. Пропущено/ошибки: ${skipped}.`, { variant: 'warn' });
        } else {
          appToast(`Отвязано: ${okCount}.`, { variant: 'success' });
        }
      } finally {
        this.unlinkAllBusy = false;
      }
    },

    startNew(defaults = {}) {
      this.editingId = 'new';
      this.editingServiceKey = null;
      this.form = { ...defaults };
      this.form.tags = Array.isArray(defaults.tags) ? [...defaults.tags] : [];
      this.err = '';
      this.svcFieldErr = {};
    },
    startEdit(item) {
      this.editingId = item.id;
      if (this.tab === 'services') {
        // Сначала form, потом editingServiceKey — иначе x-if на селектах монтируется со старыми значениями
        this.form = {
          code: item.code,
          name: item.name != null && item.name !== '' ? item.name : item.code,
          application_id:
            item.product_id != null && item.product_id !== ''
              ? String(item.product_id)
              : '',
          okd_id:
            item.okd_id != null && item.okd_id !== '' ? String(item.okd_id) : '',
          okd_pod_id:
            item.okd_pod_id != null && item.okd_pod_id !== ''
              ? String(item.okd_pod_id)
              : '',
          tags: Array.isArray(item.tags) ? [...item.tags] : [],
        };
        this.editingServiceKey = svcContextKey(item);
      } else {
        this.editingServiceKey = null;
        this.form = { ...item };
      }
      this.form.tags = Array.isArray(item.tags) ? [...item.tags] : (this.form.tags || []);
      this.err = '';
      this.svcFieldErr = {};
    },
    cancelEdit() {
      this.editingId = null;
      this.editingServiceKey = null;
      this.form = {};
      this.form.tags = [];
      this.svcFieldErr = {};
    },

    async save(type) {
      const endpoints = {
        product:     '/product/',
        environment: '/environment/',
        service:     '/service/',
        catalog:     '/metric-catalog/',
        rule:        '/recommendation-rules/',
      };
      const lists = {
        product: 'products', environment: 'envs',
        service: 'services', catalog: 'catalog', rule: 'rules',
      };
      const ep   = endpoints[type];
      const list = lists[type];
      this.saving = true;
      try {
        if (type === 'service') {
          const isNew = this.editingId === 'new';
          if (!this.validateServiceForSave(isNew)) {
            this.err = 'Исправьте ошибки в форме (поля подсвечены).';
            this.saving = false;
            return;
          }
          const name =
            (this.form.name && String(this.form.name).trim())
            || (this.form.code && String(this.form.code).trim())
            || 'svc';
          const payload = {
            code: (this.form.code && String(this.form.code).trim()) || 'svc',
            name,
            product_id: Number(this.form.application_id),
          };
          if (isNew) {
            const created = await post(ep, payload);
            const oid = this.form.okd_id != null && this.form.okd_id !== ''
              ? Number(this.form.okd_id)
              : null;
            if (oid != null && !Number.isNaN(oid)) {
              await post('/okd-pod/', { okd_id: oid, service_id: created.id });
            }
            if (Array.isArray(this.form.tags) && this.form.tags.length) {
              await put(`/service/${created.id}/tags`, { tag_codes: this.form.tags });
            }
          } else {
            await put(ep + this.editingId, payload);
            const podId = this.form.okd_pod_id != null && this.form.okd_pod_id !== ''
              ? Number(this.form.okd_pod_id)
              : null;
            const newOid = this.form.okd_id != null && this.form.okd_id !== ''
              ? Number(this.form.okd_id)
              : null;
            if (podId != null && !Number.isNaN(podId) && newOid != null && !Number.isNaN(newOid)) {
              await patch('/okd-pod/' + podId, { okd_id: newOid });
            }
            await put(`/service/${this.editingId}/tags`, { tag_codes: (this.form.tags || []) });
          }
          this.svcFieldErr = {};
          await this.load();
          this.cancelEdit();
          this.saving = false;
          return;
        }
        if (type === 'product') {
          const isNew = this.editingId === 'new';
          const payload = {
            code: (this.form.code && String(this.form.code).trim()) || '',
            name: (this.form.name && String(this.form.name).trim()) || '',
          };
          let item;
          if (isNew) {
            item = await post(ep, payload);
            this.products = [...this.products, item];
          } else {
            item = await put(ep + this.editingId, payload);
            this.products = this.products.map(x => x.id === item.id ? item : x);
          }
          this.cancelEdit();
          if (isNew) {
            this._initProductEnvDraft(item.id);
            this.expandedProductId = item.id;
          }
          this.saving = false;
          return;
        }
        let item;
        const isNew = this.editingId === 'new';
        if (isNew) {
          item = await post(ep, this.form);
          this[list] = [...this[list], item];
        } else {
          item = await put(ep + this.editingId, this.form);
          this[list] = this[list].map(x => x.id === item.id ? item : x);
        }

        // Тэги для метрик и правил сохраняются отдельными PUT /.../{id}/tags
        if (type === 'catalog') {
          await put(`/metric-catalog/${item.id}/tags`, { tag_codes: (this.form.tags || []) });
        } else if (type === 'rule') {
          await put(`/recommendation-rules/${item.id}/tags`, { tag_codes: (this.form.tags || []) });
        }
        this.cancelEdit();
      } catch (e) {
        if (e.status === 409 && this.tab === 'services') {
          this.svcFieldErr = { ...this.svcFieldErr, okd_id: true };
        }
        this.err = 'Ошибка сохранения: ' + e.message;
      }
      this.saving = false;
    },

    async del(type, id) {
      const labels = { product: 'продукт', environment: 'контур',
                       service: 'сервис', catalog: 'метрику', rule: 'правило' };
      if (!(await appConfirmAsk({ message: 'Удалить ' + labels[type] + '?', confirmLabel: 'Удалить', variant: 'danger' })))
        return;
      const endpoints = { product: '/product/', environment: '/environment/',
                          service: '/service/', catalog: '/metric-catalog/',
                          rule: '/recommendation-rules/' };
      const lists = { product: 'products', environment: 'envs',
                      service: 'services', catalog: 'catalog', rule: 'rules' };
      try {
        await del(endpoints[type] + id);
        if (type === 'service') {
          this.cancelEdit();
          await this.load();
          this.expandedSvcKey = null;
        } else {
          this[lists[type]] = this[lists[type]].filter(x => x.id !== id);
        }
      } catch (e) { this.err = 'Ошибка удаления: ' + e.message; }
    },

    // ── Шаблон метрики каталога ───────────────────────────────────────────────

    toggleCatalogExpand(metricId) {
      if (this.expandedCatalogId === metricId) {
        this.expandedCatalogId = null;
        return;
      }
      const m = this.catalog.find(x => x.id === metricId);
      this.catalogTplDraft[metricId] = m?.default_request_template
        ? JSON.stringify(m.default_request_template, null, 2)
        : '';
      this.catalogTplErr[metricId] = '';
      this.expandedCatalogId = metricId;
    },

    async saveCatalogTpl(metricId) {
      const tplStr = (this.catalogTplDraft[metricId] || '').trim();
      let tpl = null;
      if (tplStr) {
        try {
          tpl = JSON.parse(tplStr);
        } catch (e) {
          this.catalogTplErr[metricId] = 'Некорректный JSON: ' + e.message;
          return;
        }
      }
      this.catalogTplErr[metricId] = '';
      this.savingTpl = true;
      try {
        const m = this.catalog.find(x => x.id === metricId);
        const updated = await put('/metric-catalog/' + metricId, {
          ...m,
          default_request_template: tpl,
        });
        this.catalog = this.catalog.map(x => x.id === updated.id ? updated : x);
        this.catalogTplDraft[metricId] = updated.default_request_template
          ? JSON.stringify(updated.default_request_template, null, 2)
          : '';
      } catch (e) {
        this.catalogTplErr[metricId] = 'Ошибка сохранения: ' + e.message;
      }
      this.savingTpl = false;
    },

    // ── Контуры продукта ──────────────────────────────────────────────────────

    async toggleProductExpand(productId) {
      if (this.expandedProductId === productId) {
        this.expandedProductId = null;
        return;
      }
      this._initProductEnvDraft(productId);
      this.expandedProductId = productId;
      // Загрузить метрики для всех активных конфигов продукта
      const pecIds = this.productEnvConfigs
        .filter(c => c.product_id === productId)
        .map(c => c.id);
      await Promise.all(pecIds.map(id => this.loadPecMetrics(id)));
    },

    _initProductEnvDraft(productId) {
      const draft = {};
      for (const e of this.envs) {
        const cfg = this.productEnvConfigs.find(
          c => c.product_id === productId && c.environment_id === e.id
        );
        draft[e.id] = {
          active:         !!cfg,
          keycloak_realm: cfg?.keycloak_realm || '',
          config_id:      cfg?.id || null,
        };
      }
      this.productEnvDraft = { ...this.productEnvDraft, [productId]: draft };
    },

    async saveProductEnvs(productId) {
      const draft = this.productEnvDraft[productId];
      if (!draft) return;
      this.savingEnvs = true;
      this.err = '';
      try {
        for (const [envIdStr, d] of Object.entries(draft)) {
          const envId = parseInt(envIdStr);
          if (d.active) {
            const payload = {
              product_id:      productId,
              environment_id: envId,
              keycloak_realm:  d.keycloak_realm || null,
            };
            if (d.config_id) {
              const updated = await put('/product-env-config/' + d.config_id, payload);
              this.productEnvConfigs = this.productEnvConfigs.map(c => c.id === updated.id ? updated : c);
            } else {
              const created = await post('/product-env-config/', payload);
              this.productEnvConfigs = [...this.productEnvConfigs, created];
              draft[envIdStr].config_id = created.id;
            }
          } else if (!d.active && d.config_id) {
            await del('/product-env-config/' + d.config_id);
            this.productEnvConfigs = this.productEnvConfigs.filter(c => c.id !== d.config_id);
            draft[envIdStr].config_id = null;
          }
        }
        this._initProductEnvDraft(productId);
        // Загрузить метрики для новых конфигов
        const pecIds = this.productEnvConfigs
          .filter(c => c.product_id === productId)
          .map(c => c.id);
        await Promise.all(pecIds.map(id => {
          if (!this.pecMetrics[id]) return this.loadPecMetrics(id);
        }));
      } catch (e) { this.err = 'Ошибка сохранения контуров: ' + e.message; }
      this.savingEnvs = false;
    },

    productEnvDraftFor(productId) {
      return this.productEnvDraft[productId] || {};
    },

    productActiveEnvCount(productId) {
      return this.productEnvConfigs.filter(c => c.product_id === productId).length;
    },

    // ── Keycloak-метрики продукт-контура ─────────────────────────────────────

    async loadPecMetrics(pecId) {
      if (!pecId) return;
      const metrics = await get(`/product-env-config/${pecId}/metrics`);
      this.pecMetrics = { ...this.pecMetrics, [pecId]: metrics };
    },

    async togglePecMetric(pecId, metricId, currentEnabled) {
      const key = `${pecId}_${metricId}`;
      this.togglingPecMetric = key;
      try {
        const newEnabled = !currentEnabled;
        await patch(`/product-env-config/${pecId}/metrics/${metricId}/toggle?enabled=${newEnabled}`, {});
        const list = this.pecMetrics[pecId];
        if (list) {
          const idx = list.findIndex(m => m.metric_id === metricId);
          if (idx >= 0) list[idx] = { ...list[idx], enabled: newEnabled, config_id: list[idx].config_id || 1 };
        }
      } catch (e) { appToast('Ошибка: ' + e.message, { variant: 'error' }); }
      this.togglingPecMetric = null;
    },

    // Применить подстановку {realm} к шаблону для режима чтения
    resolvePecTpl(tplObj, realm) {
      if (!tplObj) return '';
      const raw = JSON.stringify(tplObj, null, 2);
      return raw.replace(/\{realm\}/g, realm || '—');
    },

    // Эффективный шаблон метрики (кастомный или дефолтный)
    effectivePecTpl(pecId, metricId) {
      const list = this.pecMetrics[pecId] || [];
      const m = list.find(x => x.metric_id === metricId);
      return m?.request_data ?? m?.default_request_template ?? null;
    },

    togglePecMetricExpand(pecId, metricId) {
      const key = `${pecId}_${metricId}`;
      if (this.expandedPecMetricId === key) {
        this.expandedPecMetricId = null;
        this.editingPecMetricId  = null;
        return;
      }
      const tpl = this.effectivePecTpl(pecId, metricId);
      this.pecMetricTplDraft[key] = tpl ? JSON.stringify(tpl, null, 2) : '';
      this.pecMetricTplErr[key]   = '';
      this.editingPecMetricId     = null;   // открываем в режиме чтения
      this.expandedPecMetricId    = key;
    },

    // Переключить в режим редактирования
    enterPecEdit(pecId, metricId) {
      const key = `${pecId}_${metricId}`;
      this.pecMetricTplErr[key] = '';
      this.editingPecMetricId   = key;
    },

    // Отменить редактирование — восстановить черновик из данных
    cancelPecEdit(pecId, metricId) {
      const key = `${pecId}_${metricId}`;
      const tpl = this.effectivePecTpl(pecId, metricId);
      this.pecMetricTplDraft[key] = tpl ? JSON.stringify(tpl, null, 2) : '';
      this.pecMetricTplErr[key]   = '';
      this.editingPecMetricId     = null;
    },

    async savePecMetricTpl(pecId, metricId) {
      const key = `${pecId}_${metricId}`;
      const tplStr = (this.pecMetricTplDraft[key] || '').trim();
      let tpl = null;
      if (tplStr) {
        try { tpl = JSON.parse(tplStr); }
        catch (e) { this.pecMetricTplErr[key] = 'Некорректный JSON: ' + e.message; return; }
      }
      this.pecMetricTplErr[key] = '';
      this.savingPecTpl = true;
      try {
        const list = this.pecMetrics[pecId] || [];
        const m = list.find(x => x.metric_id === metricId);
        await post(`/product-env-config/${pecId}/metrics/${metricId}/template`,
          { enabled: m?.enabled || false, request_data: tpl });
        const idx = list.findIndex(x => x.metric_id === metricId);
        if (idx >= 0) list[idx] = { ...list[idx], request_data: tpl, config_id: list[idx].config_id || 1 };
        this.pecMetricTplDraft[key] = tpl ? JSON.stringify(tpl, null, 2) : '';
        this.editingPecMetricId  = null;   // вернуться в режим чтения
      } catch (e) { this.pecMetricTplErr[key] = 'Ошибка: ' + e.message; }
      this.savingPecTpl = false;
    },

    async resetPecMetricTpl(pecId, metricId) {
      if (!(await appConfirmAsk({ message: 'Сбросить шаблон к значению по умолчанию?', confirmLabel: 'Сбросить' })))
        return;
      const key = `${pecId}_${metricId}`;
      try {
        await patch(`/product-env-config/${pecId}/metrics/${metricId}/reset-template`, {});
        const list = this.pecMetrics[pecId] || [];
        const idx = list.findIndex(x => x.metric_id === metricId);
        if (idx >= 0) {
          list[idx] = { ...list[idx], request_data: null };
          const key = `${pecId}_${metricId}`;
          const defTpl = list[idx].default_request_template ?? null;
          this.pecMetricTplDraft[key] = defTpl ? JSON.stringify(defTpl, null, 2) : '';
        }
        this.editingPecMetricId = null;
      } catch (e) { appToast('Ошибка: ' + e.message, { variant: 'error' }); }
    },

    pecMetricIsOverride(pecId, metricId) {
      const list = this.pecMetrics[pecId] || [];
      const m = list.find(x => x.metric_id === metricId);
      return !!(m?.config_id && m?.request_data !== null && m?.request_data !== undefined);
    },

    pecConfigId(productId, envId) {
      return this.productEnvConfigs.find(c => c.product_id === productId && c.environment_id === envId)?.id || null;
    },

    // ── Справочники ───────────────────────────────────────────────────────────

    productName(id)   { return this.products.find(p => p.id === id)?.name || '—'; },
    envName(id)       { return this.envs.find(e => e.id === id)?.name || '—'; },
    metricName(id)    { return this.catalog.find(m => m.id === id)?.name || '—'; },
    statusLabel(s)    { return this.STATUSES.find(x => x.value === s)?.label || s; },
    aggLabel(a)       { return this.AGGREGATIONS.find(x => x.value === a)?.label || (a || 'max'); },

    // Метрики каталога для выбранного infra_type (подсказка в редакторе правил)
    catalogForInfra(infra) {
      return this.catalog.filter(m => m.infra_type === infra);
    },

    async toggleExpand(row) {
      const svcKey = svcContextKey(row);
      const svcId = row.id;
      if (svcId == null) return;
      if (this.expandedSvcKey === svcKey) {
        this.expandedSvcKey = null;
        return;
      }
      this.expandedSvcKey = svcKey;
      if (!this.svcMetrics[svcId]) {
        // Как кнопка «Синхронизировать»: создаёт недостающие конфиги, иначе переключатели «выкл» до ручного POST
        this.svcMetrics[svcId] = await post(
          `/service/${svcId}/metrics/init?catalog_infra_type=okd_container`,
          {},
        );
      }
    },

    async initMetrics(svcId) {
      const metrics = await post(`/service/${svcId}/metrics/init?catalog_infra_type=okd_container`, {});
      this.svcMetrics[svcId] = metrics;
    },

    async toggleOkdExpand(okdId) {
      if (this.expandedOkdId === okdId) {
        this.expandedOkdId = null;
        return;
      }
      this.expandedOkdId = okdId;
      if (!this.okdMetrics[okdId]) {
        this.okdMetrics[okdId] = await post(`/okd/${okdId}/metrics/init?catalog_infra_type=okd`, {});
      }
    },

    async initOkdMetrics(okdId) {
      this.okdMetrics[okdId] = await post(`/okd/${okdId}/metrics/init?catalog_infra_type=okd`, {});
    },

    async toggleOkdMetric(okdId, metricId, currentEnabled) {
      const key = `${okdId}_${metricId}`;
      this.togglingOkdMetric = key;
      try {
        const newEnabled = !currentEnabled;
        await patch(`/okd/${okdId}/metrics/${metricId}/toggle?enabled=${newEnabled}`, {});
        const ms = this.okdMetrics[okdId];
        const idx = ms.findIndex(m => m.metric_id === metricId);
        if (idx >= 0) {
          ms[idx] = { ...ms[idx], enabled: newEnabled, config_id: ms[idx].config_id || 1 };
        }
      } catch (e) { appToast('Ошибка: ' + e.message, { variant: 'error' }); }
      this.togglingOkdMetric = null;
    },

    async toggleVmExpand(vmId) {
      if (this.expandedVmId === vmId) {
        this.expandedVmId = null;
        return;
      }
      this.expandedVmId = vmId;
      if (!this.vmMetrics[vmId]) {
        this.vmMetrics[vmId] = await post(
          `/virtual-machine/${vmId}/metrics/init?catalog_infra_type=vm`,
          {},
        );
      }
    },

    async initVmMetrics(vmId) {
      this.vmMetrics[vmId] = await post(`/virtual-machine/${vmId}/metrics/init?catalog_infra_type=vm`, {});
    },

    async toggleVmMetric(vmId, metricId, currentEnabled) {
      const key = `${vmId}_${metricId}`;
      this.togglingVmMetric = key;
      try {
        const newEnabled = !currentEnabled;
        await patch(`/virtual-machine/${vmId}/metrics/${metricId}/toggle?enabled=${newEnabled}`, {});
        const ms = this.vmMetrics[vmId];
        const idx = ms.findIndex(m => m.metric_id === metricId);
        if (idx >= 0) {
          ms[idx] = { ...ms[idx], enabled: newEnabled, config_id: ms[idx].config_id || 1 };
        }
      } catch (e) { appToast('Ошибка: ' + e.message, { variant: 'error' }); }
      this.togglingVmMetric = null;
    },

    async toggleMetric(svcId, metricId, currentEnabled) {
      const key = `${svcId}_${metricId}`;
      this.togglingMetric = key;
      try {
        const newEnabled = !currentEnabled;
        await patch(`/service/${svcId}/metrics/${metricId}/toggle?enabled=${newEnabled}`, {});
        const ms = this.svcMetrics[svcId];
        const idx = ms.findIndex(m => m.metric_id === metricId);
        if (idx >= 0) {
          ms[idx] = { ...ms[idx], enabled: newEnabled, config_id: ms[idx].config_id || 1 };
        }
      } catch(e) { appToast('Ошибка: ' + e.message, { variant: 'error' }); }
      this.togglingMetric = null;
    },

    get filteredThresholds() {
      const q = (this.thrFilter || '').trim().toLowerCase();
      return (this.thresholds || []).filter(t =>
        !q
          || String(t.code || '').toLowerCase().includes(q)
          || String(t.name || '').toLowerCase().includes(q)
          || String(t.description || '').toLowerCase().includes(q)
      );
    },

    thrValueDraft(code, currentValue) {
      const k = String(code || '');
      if (!k) return '';
      if (Object.prototype.hasOwnProperty.call(this.thrDraft, k)) return this.thrDraft[k];
      // в инпут отдаём строку — так проще вводить 0.10 без автопреобразований
      return currentValue != null ? String(currentValue) : '';
    },

    async saveThreshold(code) {
      const k = String(code || '').trim();
      if (!k) return;
      const raw = this.thrDraft[k] != null ? String(this.thrDraft[k]).trim() : '';
      const v = Number(raw.replace(',', '.'));
      if (!Number.isFinite(v)) {
        this.err = 'Некорректное число для порога ' + k;
        return;
      }
      this.savingThrCode = k;
      try {
        await put('/rule-thresholds/' + encodeURIComponent(k), { value: v });
        await this.load();
        this.savingThrCode = '';
      } catch (e) {
        console.error(e);
        this.err = 'Не удалось сохранить порог ' + k + ': ' + (e.message || String(e));
        this.savingThrCode = '';
      }
    },
  };
}

/* =========================================================
   Коллекторы — журнал запусков и ручной запуск
   ========================================================= */
function pageCollectors() {
  return {
    runs: [],
    sortKey: 'started_at',
    sortDir: 'desc',
    historyStatus: '',
    products: [],
    envs: [],
    // Полный список строк из /service/ (включая product_id/environment_id).
    // Важно: не дедуплицируем по id, иначе фильтр "продукт+контур" даст неверный список контейнеров.
    serviceViews: [],
    // Для подписей в истории (legacy service_id): индекс по id.
    allServicesById: new Map(),
    okds: [],
    vms: [],
    metricsForObject: [],
    limit: 50,
    loading: false,
    err: '',
    stats: null,
    statsLoading: false,
    selectedRun: null,
    selectedRunErrors: [],
    selectedRunErrorsLoading: false,
    drawerOpen: false,
    /** Форма «Запуск сбора» — центрированная модалка (как «Очистка»), не drawer. */
    launchModalOpen: false,
    /** Форма «Запуск анализа» — центрированная модалка, как «Сбор метрик». */
    analysisModalOpen: false,
    cleanupOpen: false,
    cleanupStartedBefore: daysAgo(0).slice(0, 10),
    cleanupStatusQueued: true,
    cleanupStatusSuccess: true,
    cleanupStatusFailed: true,
    cleanupStatusRunning: false,
    cleanupForceDeleteRunning: false,
    cleanupPreviewCount: null,
    cleanupConfirmText: '',
    cleanupLoading: false,
    runCollector: 'prometheus',
    runFromDate: daysAgo(7).slice(0, 10),
    runToDate:   daysAgo(1).slice(0, 10),
    runProductId: '',
    runEnvId: '',
    runInfraType: '',
    runObjectId: '',
    runMetricId: '',
    running: false,
    analysisFromDate: daysAgo(30).slice(0, 10),
    analysisToDate:   daysAgo(1).slice(0, 10),
    analysisProductId: '',
    analysisEnvId: '',
    analysisInfraType: '',
    analysisObjectId: '',
    analysisRunning: false,
    /** Сообщение после успешного планового сбора (строка над таблицей). */
    scheduledAllInfo: '',
    /**
     * Пока открыто подтверждение, модалку «Запуск» прячем — иначе две карточки и визуально «не как очистка».
     * При «Отмена» возвращаем форму запуска.
     */
    _suspendLaunchForScheduledConfirm: false,

    openLaunchModal() {
      this.closeDrawer();
      this.launchModalOpen = true;
    },
    closeLaunchModal() {
      this.launchModalOpen = false;
    },
    openAnalysisModal() {
      this.closeDrawer();
      this.analysisModalOpen = true;
    },
    closeAnalysisModal() {
      this.analysisModalOpen = false;
    },
    openDetailsDrawer() {
      this.drawerOpen = true;
    },
    closeDrawer() {
      this.drawerOpen = false;
    },

    get envEnabled() { return !!this.runProductId; },
    get infraEnabled() { return !!(this.runProductId && this.runEnvId); },
    get objectEnabled() { return !!(this.runProductId && this.runEnvId && this.runInfraType); },
    get metricEnabled() { return !!(this.runProductId && this.runEnvId && this.runInfraType && this.runObjectId); },
    get canStartRun() {
      return !!(
        this.runFromDate &&
        this.runToDate &&
        this.runProductId &&
        this.runEnvId &&
        this.runInfraType &&
        !this.running &&
        !this.loading
      );
    },

    /** Плановый сбор: только период С/По, без фильтров (как CronJob). */
    get canRunScheduledAll() {
      if (!this.runFromDate || !this.runToDate || this.running || this.loading) return false;
      if (this.runFromDate > this.runToDate) return false;
      const t0 = Date.parse(this.runFromDate + 'T00:00:00Z');
      const t1 = Date.parse(this.runToDate + 'T00:00:00Z');
      if (!Number.isFinite(t0) || !Number.isFinite(t1)) return false;
      const spanDays = Math.round((t1 - t0) / 86400000) + 1;
      return spanDays >= 1 && spanDays <= 366;
    },

    get analysisEnvEnabled() { return !!this.analysisProductId; },
    get analysisInfraEnabled() { return !!(this.analysisProductId && this.analysisEnvId); },
    get analysisObjectEnabled() { return !!(this.analysisProductId && this.analysisEnvId && this.analysisInfraType); },
    get canStartAnalysis() {
      return !!(
        this.analysisFromDate &&
        this.analysisToDate &&
        this.analysisProductId &&
        this.analysisEnvId &&
        this.analysisInfraType &&
        !this.analysisRunning &&
        !this.loading
      );
    },
    /** Запуск анализа по всем объектам: все VM, все OKD namespace и все контейнеры OKD (без фильтра продукт/контур). */
    get canStartAnalysisAll() {
      if (!this.analysisFromDate || !this.analysisToDate || this.analysisRunning || this.loading) return false;
      if (this.analysisFromDate > this.analysisToDate) return false;
      return true;
    },

    get analysisObjectsForRun() {
      const pid = this.analysisProductId ? String(this.analysisProductId) : '';
      const eid = this.analysisEnvId ? String(this.analysisEnvId) : '';
      if (!pid || !eid || !this.analysisInfraType) return [];
      if (this.analysisInfraType === 'vm') {
        return (this.vms || []).filter(v => String(v.product_id ?? '') === pid && String(v.environment_id ?? '') === eid);
      }
      if (this.analysisInfraType === 'okd_container') {
        return (this.serviceViews || []).filter(s =>
          s?.infra_type === 'okd_container' &&
          String(s.product_id ?? '') === pid &&
          String(s.environment_id ?? '') === eid
        );
      }
      return (this.okds || []).filter(o => String(o.product_id ?? '') === pid && String(o.environment_id ?? '') === eid);
    },
    analysisObjectLabel(o) {
      if (!o) return '—';
      if (this.analysisInfraType === 'vm') return (o.host_name || o.ip || ('vm#' + o.id));
      if (this.analysisInfraType === 'okd_container') return (o.code || o.name || ('container#' + o.id));
      return (o.namespace || ('okd#' + o.id));
    },

    onAnalysisProductChange() {
      this.analysisProductId = String(this.analysisProductId || '');
      this.analysisEnvId = '';
      this.analysisInfraType = '';
      this.analysisObjectId = '';
    },
    onAnalysisEnvChange() {
      this.analysisEnvId = String(this.analysisEnvId || '');
      this.analysisInfraType = '';
      this.analysisObjectId = '';
    },
    onAnalysisInfraChange() {
      this.analysisInfraType = String(this.analysisInfraType || '');
      this.analysisObjectId = '';
    },
    resetAnalysisFilters() {
      this.analysisFromDate = daysAgo(30).slice(0, 10);
      this.analysisToDate   = daysAgo(1).slice(0, 10);
      this.analysisProductId = '';
      this.analysisEnvId = '';
      this.analysisInfraType = '';
      this.analysisObjectId = '';
    },

    async startAnalysisAll() {
      if (!this.canStartAnalysisAll) return;
      this.analysisRunning = true;
      try {
        const r = await post('/collector/analysis/run', {
          from_ts: this.analysisFromDate + 'T00:00:00',
          to_ts:   this.analysisToDate   + 'T23:59:59',
          all_objects: true,
        });
        appToast(`Поставлено в очередь: ${r?.runs_queued ?? 0}`, { variant: 'success' });
        this.closeAnalysisModal();
      } catch (e) {
        appToast(e.message || String(e), { variant: 'error' });
      }
      this.analysisRunning = false;
    },

    async startAnalysis() {
      if (!this.canStartAnalysis) return;
      this.analysisRunning = true;
      try {
        const body = {
          from_ts: this.analysisFromDate + 'T00:00:00',
          to_ts:   this.analysisToDate   + 'T23:59:59',
          product_id: parseInt(this.analysisProductId, 10),
          environment_id: parseInt(this.analysisEnvId, 10),
          infra_type: this.analysisInfraType,
        };
        if (this.analysisObjectId) {
          body.object_id = parseInt(this.analysisObjectId, 10);
        }
        const r = await post('/collector/analysis/run', body);
        appToast(`Поставлено в очередь: ${r?.runs_queued ?? 0}`, { variant: 'success' });
        this.closeAnalysisModal();
      } catch (e) {
        appToast(e.message || String(e), { variant: 'error' });
      }
      this.analysisRunning = false;
    },

    get filteredRuns() {
      let list = Array.isArray(this.runs) ? this.runs : [];
      if (this.historyStatus) {
        list = list.filter(r => String(r?.status || '').toLowerCase() === String(this.historyStatus).toLowerCase());
      }
      return list;
    },

    get objectsForRun() {
      const pid = this.runProductId ? String(this.runProductId) : '';
      const eid = this.runEnvId ? String(this.runEnvId) : '';
      if (!pid || !eid || !this.runInfraType) return [];
      if (this.runInfraType === 'vm') {
        return (this.vms || []).filter(v => String(v.product_id ?? '') === pid && String(v.environment_id ?? '') === eid);
      }
      if (this.runInfraType === 'okd') {
        return (this.okds || []).filter(o => String(o.product_id ?? '') === pid && String(o.environment_id ?? '') === eid);
      }
      // okd_container
      return (this.serviceViews || []).filter(s =>
        s?.infra_type === 'okd_container' &&
        String(s.product_id ?? '') === pid &&
        String(s.environment_id ?? '') === eid
      );
    },

    objectLabel(o) {
      if (!o) return '—';
      if (this.runInfraType === 'vm') return (o.host_name || o.ip || ('vm#' + o.id));
      if (this.runInfraType === 'okd') return (o.namespace || ('okd#' + o.id));
      return (o.code || o.name || ('container#' + o.id));
    },

    resetAfterProduct() {
      this.runEnvId = '';
      this.resetAfterEnv();
    },
    resetAfterEnv() {
      this.runInfraType = '';
      this.resetAfterInfra();
    },
    resetAfterInfra() {
      this.runObjectId = '';
      this.resetAfterObject();
    },
    resetAfterObject() {
      this.runMetricId = '';
      this.metricsForObject = [];
    },

    setPresetPeriod(days) {
      // Период = N полных дней, заканчивая вчерашним днём
      const n = parseInt(days, 10);
      if (Number.isNaN(n) || n <= 0) return;
      this.runFromDate = daysAgo(n).slice(0, 10);
      this.runToDate   = daysAgo(1).slice(0, 10);
    },

    setYesterday() {
      const d = daysAgo(1).slice(0, 10);
      this.runFromDate = d;
      this.runToDate   = d;
    },

    resetRunFilters() {
      this.runCollector = 'prometheus';
      this.runFromDate = daysAgo(7).slice(0, 10);
      this.runToDate   = daysAgo(1).slice(0, 10);
      this.runProductId = '';
      this.resetAfterProduct();
      this.err = '';
    },

    async onProductChange() {
      this.resetAfterProduct();
    },
    async onEnvChange() {
      this.resetAfterEnv();
    },
    async onInfraChange() {
      this.resetAfterInfra();
    },
    async onObjectChange() {
      this.resetAfterObject();
      if (!this.runObjectId || !this.runInfraType) return;
      try {
        const id = String(this.runObjectId);
        if (this.runInfraType === 'vm') {
          this.metricsForObject = await post(
            `/virtual-machine/${encodeURIComponent(id)}/metrics/init?catalog_infra_type=vm`,
            {},
          );
        } else if (this.runInfraType === 'okd') {
          this.metricsForObject = await post(
            `/okd/${encodeURIComponent(id)}/metrics/init?catalog_infra_type=okd`,
            {},
          );
        } else {
          this.metricsForObject = await get(`/service/${encodeURIComponent(id)}/metrics`);
        }
      } catch (e) {
        this.err = e.message || String(e);
        this.metricsForObject = [];
      }
    },
    productLabel(row) {
      if (row.product_id == null || row.product_id === undefined) return '—';
      const p = this.products.find(x => x.id === row.product_id);
      return p ? `${p.name} (#${row.product_id})` : `#${row.product_id}`;
    },
    environmentLabel(row) {
      if (row.environment_id == null || row.environment_id === undefined) return '—';
      const e = this.envs.find(x => x.id === row.environment_id);
      return e ? `${e.name} (#${row.environment_id})` : `#${row.environment_id}`;
    },
    serviceLabel(row) {
      // legacy: old logs could have service_id (not used anymore)
      if (row.service_id == null || row.service_id === undefined) return '—';
      const s = this.allServicesById.get(row.service_id);
      return s ? `${s.code} (#${row.service_id})` : `#${row.service_id}`;
    },
    fmtTs(iso) {
      if (!iso) return '—';
      try {
        const d = new Date(iso);
        if (Number.isNaN(d.getTime())) return iso;
        return d.toLocaleString(undefined, { dateStyle: 'short', timeStyle: 'medium' });
      } catch (_) { return iso; }
    },
    fmtDate(d) {
      if (!d) return '—';
      return String(d).slice(0, 10);
    },
    statusClass(s) {
      const x = (s || '').toLowerCase();
      if (x === 'success') return 'badge-ok';
      if (x === 'failed') return 'badge-off';
      if (x === 'running') return 'badge-pending';
      if (x === 'queued') return 'badge-pending';
      return '';
    },

    fmtDurationSec(startIso, endIso) {
      try {
        if (!startIso || !endIso) return '—';
        const a = Date.parse(startIso);
        const b = Date.parse(endIso);
        if (!Number.isFinite(a) || !Number.isFinite(b) || b < a) return '—';
        const sec = Math.round((b - a) / 1000);
        if (sec < 60) return sec + 'с';
        const m = Math.floor(sec / 60);
        const s = sec % 60;
        if (m < 60) return `${m}м ${s}с`;
        const h = Math.floor(m / 60);
        const mm = m % 60;
        return `${h}ч ${mm}м`;
      } catch (_) {
        return '—';
      }
    },

    async loadStats() {
      this.statsLoading = true;
      try {
        this.stats = await get('/collector/runs/stats');
      } catch (e) {
        // KPI не должны ломать всю страницу
        this.stats = null;
      }
      this.statsLoading = false;
    },

    kpiCard(title, value, hint, statusKey) {
      return { title, value, hint, statusKey };
    },
    get kpiCards() {
      const s = this.stats || {};
      const avg = typeof s.avg_duration_sec === 'number' ? s.avg_duration_sec : 0;
      const avgText = avg > 0 ? this.fmtDurationSec('1970-01-01T00:00:00Z', new Date(avg * 1000).toISOString()) : '—';
      return [
        this.kpiCard('В очереди', s.queued ?? 0, 'queued', 'queued'),
        this.kpiCard('В работе', s.running ?? 0, 'running', 'running'),
        this.kpiCard('Успех (24ч)', s.success ?? 0, 'success (24h)', 'success'),
        this.kpiCard('Ошибки (24ч)', s.failed ?? 0, 'failed (24h)', 'failed'),
        this.kpiCard('Среднее время (24ч)', avgText, 'avg duration', ''),
      ];
    },
    applyKpiFilter(statusKey) {
      if (!statusKey) return;
      this.historyStatus = statusKey;
    },

    async selectRun(row) {
      this.selectedRun = row || null;
      this.selectedRunErrors = [];
      if (!row || !row.id) return;
      this.openDetailsDrawer();
      this.selectedRunErrorsLoading = true;
      try {
        this.selectedRunErrors = await get(`/collector/runs/${encodeURIComponent(row.id)}/errors`);
      } catch (e) {
        this.selectedRunErrors = [];
      }
      this.selectedRunErrorsLoading = false;
    },
    clearSelectedRun() {
      this.selectedRun = null;
      this.selectedRunErrors = [];
      this.selectedRunErrorsLoading = false;
    },
    runObjectIdFromRow(row) {
      if (!row) return null;
      const infra = String(row.infra_type || '');
      if (infra === 'vm') return row.virtual_machine_id ?? null;
      if (infra === 'okd') return row.okd_id ?? null;
      if (infra === 'okd_container') return row.container_id ?? null;
      return null;
    },
    buildRepeatPayload(row) {
      const objId = this.runObjectIdFromRow(row);
      const p = {
        collector: row.collector_type || 'prometheus',
        from_date: String(row.date_slice_from || '').slice(0, 10),
        to_date: String(row.date_slice_to || '').slice(0, 10),
        product_id: row.product_id,
        environment_id: row.environment_id,
        infra_type: row.infra_type,
      };
      if (objId != null) p.object_id = objId;
      if (row.metric_id != null) p.metric_id = row.metric_id;
      return p;
    },
    async repeatSelectedRun() {
      if (!this.selectedRun) return;
      try {
        if (String(this.selectedRun.task_type || '') === 'analysis') {
          const body = {
            from_ts: String(this.selectedRun.date_slice_from || '').slice(0, 10) + 'T00:00:00',
            to_ts:   String(this.selectedRun.date_slice_to || '').slice(0, 10) + 'T23:59:59',
            infra_type: this.selectedRun.infra_type,
          };
          if (this.selectedRun.product_id != null) body.product_id = this.selectedRun.product_id;
          if (this.selectedRun.environment_id != null) body.environment_id = this.selectedRun.environment_id;
          const objId = this.runObjectIdFromRow(this.selectedRun);
          if (objId != null) body.object_id = objId;
          const r = await post('/collector/analysis/run', body);
          appToast(`Пересчёт анализа поставлен в очередь: ${r?.runs_queued ?? 0}`, { variant: 'success' });
        } else {
          const payload = this.buildRepeatPayload(this.selectedRun);
          const r = await post('/collector/run', payload);
          if (r && r.status && String(r.status).toLowerCase() === 'failed') {
            appToast(r.error || 'Ошибка запуска', { variant: 'error' });
          } else {
            appToast('Запуск поставлен в очередь. Смотрите статус в «История».', { variant: 'success' });
          }
        }
        await this.load();
        await this.loadStats();
      } catch (e) {
        appToast(e.message || String(e), { variant: 'error' });
      }
    },
    async copySelectedRunJson() {
      if (!this.selectedRun) return;
      const row = this.selectedRun;
      const txt =
        (String(row.task_type || '') === 'analysis')
          ? JSON.stringify({
              from_ts: String(row.date_slice_from || '').slice(0, 10) + 'T00:00:00',
              to_ts:   String(row.date_slice_to || '').slice(0, 10) + 'T23:59:59',
              product_id: row.product_id,
              environment_id: row.environment_id,
              infra_type: row.infra_type,
              object_id: this.runObjectIdFromRow(row),
            }, null, 2)
          : JSON.stringify(this.buildRepeatPayload(row), null, 2);
      try {
        await navigator.clipboard.writeText(txt);
        appToast('Скопировано в буфер обмена', { variant: 'success' });
      } catch (_) {
        appNotifyAlert('Буфер обмена недоступен — скопируйте текст вручную', txt);
      }
    },

    sortLabel(key) {
      const k = String(key || '');
      if (k === 'started_at') return 'Старт';
      if (k === 'task_type') return 'Тип';
      if (k === 'status') return 'Статус';
      if (k === 'completed_at') return 'Завершён';
      if (k === 'service_metrics_count') return 'Серв.';
      if (k === 'app_metrics_count') return 'App';
      return k;
    },
    sortIcon(key) {
      const k = String(key || '');
      if (k !== String(this.sortKey || '')) return '';
      return String(this.sortDir || '').toLowerCase() === 'asc' ? '▲' : '▼';
    },
    async setSort(key) {
      const k = String(key || '');
      if (!k) return;
      if (this.sortKey === k) {
        this.sortDir = String(this.sortDir || '').toLowerCase() === 'asc' ? 'desc' : 'asc';
      } else {
        this.sortKey = k;
        this.sortDir = 'desc';
      }
      await this.load();
    },

    cleanupStatuses() {
      const list = [];
      if (this.cleanupStatusQueued) list.push('queued');
      if (this.cleanupStatusSuccess) list.push('success');
      if (this.cleanupStatusFailed) list.push('failed');
      if (this.cleanupStatusRunning) list.push('running');
      return list;
    },
    openCleanupModal() {
      this.cleanupOpen = true;
      this.cleanupConfirmText = '';
      this.cleanupPreviewCount = null;
      // сразу считаем, чтобы пользователь видел эффект
      this.previewCleanup();
    },
    closeCleanupModal() {
      this.cleanupOpen = false;
      this.cleanupConfirmText = '';
      this.cleanupPreviewCount = null;
      this.cleanupLoading = false;
    },
    async previewCleanup() {
      if (!this.cleanupStartedBefore) return;
      this.cleanupLoading = true;
      this.err = '';
      try {
        const r = await post('/collector/runs/cleanup', {
          started_before: this.cleanupStartedBefore,
          statuses: this.cleanupStatuses(),
          force_delete_running: !!this.cleanupForceDeleteRunning,
          dry_run: true,
        });
        this.cleanupPreviewCount = r?.to_delete ?? null;
      } catch (e) {
        this.err = e.message || String(e);
        this.cleanupPreviewCount = null;
      }
      this.cleanupLoading = false;
    },
    async runCleanup() {
      if (!this.cleanupStartedBefore) {
        appToast('Укажите дату: удалить записи, стартовавшие раньше этой даты', { variant: 'warn' });
        return;
      }
      if ((this.cleanupConfirmText || '').trim() !== 'DELETE') {
        appToast('Введите DELETE для подтверждения удаления', { variant: 'warn' });
        return;
      }
      this.cleanupLoading = true;
      this.err = '';
      try {
        const r = await post('/collector/runs/cleanup', {
          started_before: this.cleanupStartedBefore,
          statuses: this.cleanupStatuses(),
          force_delete_running: !!this.cleanupForceDeleteRunning,
          confirm_text: 'DELETE',
          dry_run: false,
        });
        const deleted = r?.deleted ?? 0;
        appToast(`Удалено записей: ${deleted}`, { variant: 'success' });
        this.closeCleanupModal();
        await this.load();
      } catch (e) {
        this.err = e.message || String(e);
      }
      this.cleanupLoading = false;
    },
    async initPage() {
      try {
        const [p, envList, sOkd, sKc, okdList, vmList] = await Promise.all([
          get('/product/'),
          get('/environment/'),
          get('/service/'),
          get('/service/?infra_type=keycloak'),
          get('/okd/'),
          get('/virtual-machine/'),
        ]);
        this.products = p;
        this.envs = envList;
        this.serviceViews = Array.isArray(sOkd) ? sOkd : [];
        const byId = new Map();
        [...(Array.isArray(sOkd) ? sOkd : []), ...(Array.isArray(sKc) ? sKc : [])].forEach((s) => {
          if (s && s.id != null) byId.set(s.id, s);
        });
        this.allServicesById = byId;
        this.okds = okdList || [];
        this.vms = vmList || [];
      } catch (e) {
        this.err = e.message || String(e);
      }
      await this.loadStats();
      await this.load();
    },
    async load() {
      this.loading = true;
      this.err = '';
      try {
        const sort = encodeURIComponent(this.sortKey || '');
        const dir = encodeURIComponent(this.sortDir || '');
        this.runs = await get(`/collector/runs?limit=${encodeURIComponent(this.limit)}&sort=${sort}&dir=${dir}`);
        if (this.selectedRun) {
          const same = (this.runs || []).find(r => r && r.id === this.selectedRun.id);
          if (same) this.selectedRun = same;
        }
      } catch (e) {
        this.err = e.message || String(e);
        this.runs = [];
      }
      this.loading = false;
    },
    async startRun() {
      if (!this.runFromDate || !this.runToDate) {
        appToast('Укажите период: с и по', { variant: 'warn' });
        return;
      }
      if (!this.runProductId || !this.runEnvId || !this.runInfraType) {
        appToast('Заполните фильтры: Продукт → Контур → Тип инфраструктуры', { variant: 'warn' });
        return;
      }
      if (!this.runObjectId && this.runMetricId) {
        appToast('Метрику можно выбрать только при выбранном объекте', { variant: 'warn' });
        return;
      }
      const body = {
        collector: this.runCollector,
        from_date: this.runFromDate,
        to_date: this.runToDate,
        product_id: parseInt(this.runProductId, 10),
        environment_id: parseInt(this.runEnvId, 10),
        infra_type: this.runInfraType,
      };
      if (this.runObjectId) {
        body.object_id = parseInt(this.runObjectId, 10);
      }
      if (this.runMetricId) {
        body.metric_id = parseInt(this.runMetricId, 10);
      }
      this.running = true;
      this.err = '';
      try {
        const r = await post('/collector/run', body);
        if (r && r.status && String(r.status).toLowerCase() === 'failed') {
          this.err = r.error || 'Ошибка запуска';
        }
        await this.load();
      } catch (e) {
        this.err = e.message || String(e);
      }
      this.running = false;
    },

    /** Плановый сбор всех Prometheus-задач: то же модальное подтверждение, что и везде (appConfirm), не window.confirm. */
    async startScheduledAll() {
      if (!this.canRunScheduledAll) {
        appToast('Укажите период «С» и «По» (от 1 до 366 дней, дата «С» не позже «По»).', { variant: 'warn' });
        return;
      }
      this.scheduledAllInfo = '';
      this._suspendLaunchForScheduledConfirm = !!this.launchModalOpen;
      if (this.launchModalOpen) {
        this.launchModalOpen = false;
      }
      const from = this.runFromDate;
      const to = this.runToDate;
      const ok = await appConfirmAsk({
        title: 'Собрать все задачи',
        message:
          `Запустить сбор всех включённых Prometheus-задач за период ${from} — ${to}?\n\n` +
          'Операция может занять много времени; не закрывайте вкладку до завершения запроса.',
        confirmLabel: 'Запустить',
        cancelLabel: 'Отмена',
      });
      if (!ok) {
        if (this._suspendLaunchForScheduledConfirm) {
          this.launchModalOpen = true;
        }
        this._suspendLaunchForScheduledConfirm = false;
        return;
      }
      this._suspendLaunchForScheduledConfirm = false;
      this.running = true;
      this.err = '';
      this.scheduledAllInfo = '';
      try {
        const r = await api('/collector/run-scheduled', {
          method: 'POST',
          body: JSON.stringify({
            from_date: from,
            to_date: to,
          }),
          timeoutMs: 120000,
        });
        if (r && r.status && String(r.status).toLowerCase() === 'failed') {
          this.err = r.error || 'Ошибка планового сбора';
        } else if (r && String(r.status).toLowerCase() === 'queued') {
          const n = r.runs_queued;
          this.err = '';
          if (typeof n === 'number' && n > 0) {
            this.scheduledAllInfo =
              `В очередь поставлено групп: ${n}. Статус смотрите в таблице «История».`;
          }
        }
        await this.load();
      } catch (e) {
        this.err = e.message || String(e);
      }
      this.running = false;
    },
  };
}

/* =========================================================
   Проверка запросов к источникам (Prometheus / Keycloak)
   ========================================================= */
function pageCollectorTest() {
  return {
    testCollector: 'prometheus',
    /** @type {Record<string, { hint: string, example_payload: string }>} */
    uiByCollector: {},
    payload: '',
    responseBody: '',
    responseMeta: '',
    loading: false,
    err: '',
    uiLoadErr: '',
    async init() {
      this.uiLoadErr = '';
      try {
        const r = await get('/collector/test-ui');
        const list = Array.isArray(r?.items) ? r.items : [];
        this.uiByCollector = Object.fromEntries(
          list
            .filter((x) => x && x.collector)
            .map((x) => [
              x.collector,
              { hint: x.item?.hint ?? '', example_payload: x.item?.example_payload ?? '' },
            ]),
        );
      } catch (e) {
        this.uiLoadErr = e.message || String(e);
        this.uiByCollector = {};
      }
      this.applyExampleForCollector();
    },
    hint() {
      const ui = this.uiByCollector && typeof this.uiByCollector === 'object' ? this.uiByCollector : {};
      return ui[this.testCollector]?.hint || '';
    },
    applyExampleForCollector() {
      const ui = this.uiByCollector && typeof this.uiByCollector === 'object' ? this.uiByCollector : {};
      const row = ui[this.testCollector];
      this.payload = row?.example_payload != null ? String(row.example_payload) : '';
    },
    onCollectorChange() {
      this.clearResponse();
      this.applyExampleForCollector();
    },
    async runProbe() {
      this.err = '';
      this.responseBody = '';
      this.responseMeta = '';
      this.loading = true;
      try {
        const data = await post('/collector/test-request', {
          collector: this.testCollector,
          payload: this.payload,
        });
        const parts = [];
        if (data.http_status != null) parts.push(`HTTP ${data.http_status}`);
        if (data.error) parts.push(data.error);
        this.responseMeta = parts.join(' · ') || '—';
        this.responseBody = data.body != null ? String(data.body) : '';
      } catch (e) {
        this.err = e.message || String(e);
      } finally {
        this.loading = false;
      }
    },
    clearResponse() {
      this.responseBody = '';
      this.responseMeta = '';
      this.err = '';
    },
  };
}

/* =========================================================
   Date helpers
   ========================================================= */
function daysAgo(n) {
  const d = new Date();
  d.setDate(d.getDate() - n);
  return d.toISOString();
}

/**
 * Дата по календарю UTC (только yyyy-MM-dd), сдвиг на N суток.
 * Совпадает с окном {@code AnalysisWindowDefaults} на бэкенде; не смешивает локальный календарь с UTC.
 */
function utcCalendarIsoDateDaysOffset(deltaDays) {
  const now = new Date();
  const ms = Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate() + deltaDays);
  return new Date(ms).toISOString().slice(0, 10);
}
