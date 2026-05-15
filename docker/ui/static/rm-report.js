/**
 * Генератор самодостаточного HTML-отчёта «Управление ресурсами».
 * Вызывается из pageResourceManagement.exportReport() в app.js.
 */
(function (global) {
  'use strict';

  const CHART_COLORS = ['#1976d2', '#e53935', '#43a047', '#fb8c00', '#8e24aa', '#0097a7'];

  function esc(s) {
    return String(s ?? '')
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;');
  }

  function num(v) {
    const n = Number(v);
    return Number.isFinite(n) ? n : null;
  }

  /** Целые ядра/GiB для OKD и VM в таблице отчёта. */
  function fmtRm(v) {
    const n = num(v);
    if (n == null) return '—';
    return String(Math.round(n));
  }

  function fmtDelta(v) {
    const n = num(v);
    if (n == null) return '—';
    return String(Math.round(n));
  }

  function deltaBgClass(v) {
    const n = num(v);
    if (n == null || Math.abs(n) < 1e-6) return '';
    return n > 0 ? 'rmr-delta--up' : 'rmr-delta--down';
  }

  function sumRows(rows, field) {
    let s = 0;
    for (const r of rows || []) {
      const n = num(r[field]);
      if (n != null) s += n;
    }
    return s;
  }

  function summaryAggCell(value, isDelta) {
    const cls = isDelta ? deltaBgClass(value) : '';
    const text = isDelta ? fmtDelta(value) : fmtRm(value);
    return `<td class="rmr-num${cls ? ` ${cls}` : ''}">${esc(text)}</td>`;
  }

  /** Сводка группы OKD/VM: таблица CPU / RAM / Storage×(As-is, To-be, Δ). */
  function groupSummaryTableHtml(rows) {
    const dims = [
      { label: 'CPU', as: 'cpu_as_is', tb: 'cpu_to_be', d: 'cpu_delta' },
      { label: 'RAM (GiB)', as: 'ram_as_is', tb: 'ram_to_be', d: 'ram_delta' },
      { label: 'Storage/HDD (GiB)', as: 'hdd_as_is', tb: 'hdd_to_be', d: 'hdd_delta' },
    ];
    const bodyRows = dims.map((dim) => (
      `<tr>`
      + `<th class="rmr-summary-row-h">${esc(dim.label)}</th>`
      + summaryAggCell(sumRows(rows, dim.as), false)
      + summaryAggCell(sumRows(rows, dim.tb), false)
      + summaryAggCell(sumRows(rows, dim.d), true)
      + `</tr>`
    )).join('');
    return (
      `<table class="rmr-summary-table" aria-label="Сводка по группе">`
      + `<thead><tr><th class="rmr-summary-corner"></th><th class="rmr-num">As-is</th><th class="rmr-num">To-be</th><th class="rmr-num">Δ</th></tr></thead>`
      + `<tbody>${bodyRows}</tbody></table>`
    );
  }

  function groupSummaryHtml(rows, title) {
    return (
      `<details class="rmr-group" open>`
      + `<summary class="rmr-group__summary">`
      + `<span class="rmr-group__title">${esc(title)}</span>`
      + `<div class="rmr-group__agg">${groupSummaryTableHtml(rows)}</div>`
      + `</summary>`
    );
  }

  const TABLE_COLS = [
    { key: 'product_code', label: 'Код продукта', num: false },
    { key: 'product_name', label: 'Наименование продукта', num: false },
    { key: 'environment_name', label: 'Контур', num: false },
    { key: 'resource_type', label: 'Тип ресурса', num: false },
    { key: 'resource_name', label: 'Наименование ресурса', num: false },
    { key: 'cpu_as_is', label: 'CPU As-Is', num: true },
    { key: 'cpu_to_be', label: 'CPU To-Be', num: true },
    { key: 'cpu_delta', label: 'CPU Δ', num: true, delta: true },
    { key: 'ram_as_is', label: 'RAM As-Is (GiB)', num: true },
    { key: 'ram_to_be', label: 'RAM To-Be (GiB)', num: true },
    { key: 'ram_delta', label: 'RAM Δ (GiB)', num: true, delta: true },
    { key: 'hdd_as_is', label: 'HDD As-Is (GiB)', num: true },
    { key: 'hdd_to_be', label: 'HDD To-Be (GiB)', num: true },
    { key: 'hdd_delta', label: 'HDD Δ (GiB)', num: true, delta: true },
  ];

  function cellValue(row, col) {
    const v = row[col.key];
    if (!col.num) return esc(v ?? '—');
    if (col.delta) return esc(fmtDelta(v));
    return esc(fmtRm(v));
  }

  function buildGroupTableHtml(groupKey, entries) {
    const thead = TABLE_COLS.map((c) => `<th data-col="${esc(c.key)}">${esc(c.label)}</th>`).join('');
    const tbody = (entries || []).map((e) => {
      const r = e.row;
      const cells = TABLE_COLS.map((c) => {
        const cls = c.delta ? deltaBgClass(r[c.key]) : '';
        return `<td class="rmr-num${cls ? ' ' + cls : ''}" data-col="${esc(c.key)}">${cellValue(r, c)}</td>`;
      }).join('');
      return (
        `<tr class="rmr-data-row" data-row-id="${esc(e.rowId)}" data-search="${esc(e.searchText)}">`
        + `<td class="rmr-expand-cell"><button type="button" class="rmr-expand-btn" data-expand="${esc(e.rowId)}" aria-expanded="false" title="Раскрыть">▸</button></td>`
        + cells
        + `</tr>`
        + `<tr class="rmr-detail-row" data-detail="${esc(e.rowId)}" hidden>`
        + `<td colspan="${TABLE_COLS.length + 1}"><div class="rmr-detail" id="rmr-detail-${esc(e.rowId)}"></div></td>`
        + `</tr>`
      );
    }).join('');

    return (
      `<div class="rmr-table-tools" data-group="${esc(groupKey)}">`
      + `<label class="rmr-filter-label">Фильтр: <input type="search" class="rmr-filter-input" data-filter="${esc(groupKey)}" placeholder="Поиск по строке…"></label>`
      + `</div>`
      + `<div class="rmr-table-wrap"><table class="rmr-table" data-table="${esc(groupKey)}">`
      + `<thead><tr><th class="rmr-expand-th"></th>${thead}</tr></thead>`
      + `<tbody>${tbody}</tbody></table></div>`
    );
  }

  const REPORT_CSS = `
:root { color-scheme: light; font-family: system-ui, "Segoe UI", sans-serif; font-size: 14px; color: #1e293b; }
body { margin: 0; padding: 24px 28px 48px; background: #f8fafc; }
h1 { font-size: 1.5rem; margin: 0 0 8px; }
.rmr-meta { color: #64748b; font-size: 13px; margin-bottom: 24px; line-height: 1.5; }
.rmr-group { background: #fff; border: 1px solid #e2e8f0; border-radius: 10px; margin-bottom: 20px; box-shadow: 0 1px 3px rgba(15,23,42,.06); }
.rmr-group__summary { cursor: pointer; padding: 14px 18px; list-style: none; }
.rmr-group__summary::-webkit-details-marker { display: none; }
.rmr-group__title { font-weight: 600; font-size: 1.05rem; display: block; margin-bottom: 10px; }
.rmr-group__agg { margin-top: 4px; }
.rmr-summary-table { border-collapse: collapse; font-size: 13px; color: #334155; }
.rmr-summary-table th, .rmr-summary-table td { border: 1px solid #e2e8f0; padding: 6px 12px; }
.rmr-summary-table thead th { background: #f1f5f9; font-weight: 600; color: #475569; }
.rmr-summary-corner { width: 140px; background: #f8fafc; }
.rmr-summary-row-h { text-align: left; font-weight: 600; background: #f8fafc; white-space: nowrap; }
.rmr-group > *:not(summary) { padding: 0 18px 18px; }
.rmr-table-tools { margin-bottom: 10px; }
.rmr-filter-label { font-size: 13px; color: #64748b; }
.rmr-filter-input { margin-left: 6px; padding: 6px 10px; border: 1px solid #cbd5e1; border-radius: 6px; min-width: 220px; }
.rmr-table-wrap { overflow-x: auto; }
.rmr-table { width: 100%; border-collapse: collapse; font-size: 13px; }
.rmr-table th, .rmr-table td { border: 1px solid #e2e8f0; padding: 8px 10px; text-align: left; vertical-align: middle; }
.rmr-table th { background: #f1f5f9; font-weight: 600; cursor: pointer; user-select: none; white-space: nowrap; }
.rmr-table th:hover { background: #e2e8f0; }
.rmr-num { text-align: right; font-variant-numeric: tabular-nums; }
.rmr-delta--up { background: #fce4ec !important; }
.rmr-delta--down { background: #e8f5e9 !important; }
.rmr-expand-th { width: 36px; }
.rmr-expand-btn { border: none; background: #e2e8f0; border-radius: 4px; width: 28px; height: 28px; cursor: pointer; font-size: 14px; line-height: 1; }
.rmr-expand-btn:hover { background: #cbd5e1; }
.rmr-detail { padding: 16px; background: #f8fafc; border-radius: 8px; border: 1px solid #e2e8f0; }
.rmr-detail-empty { color: #64748b; font-style: italic; }
.rmr-charts { display: grid; grid-template-columns: repeat(auto-fill, minmax(320px, 1fr)); gap: 16px; margin-bottom: 16px; }
.rmr-chart-card { background: #fff; border: 1px solid #e2e8f0; border-radius: 8px; padding: 12px; }
.rmr-chart-title { font-weight: 600; font-size: 13px; margin-bottom: 8px; color: #334155; }
.rmr-chart-canvas { max-height: 200px; }
.rmr-recs-title { font-weight: 600; margin: 12px 0 8px; font-size: 13px; }
.rmr-recs { margin: 0; padding-left: 20px; }
.rmr-recs li { margin-bottom: 8px; line-height: 1.45; }
.rmr-rec-code { font-family: ui-monospace, monospace; font-size: 12px; color: #475569; }
`;

  function buildChartScript(chartJsInline, chartJsCdn) {
    const safeInline = chartJsInline
      ? String(chartJsInline).replace(/<\/script/gi, '<\\/script')
      : null;
    const chartBlock = safeInline
      ? `<script>${safeInline}<\/script>`
      : `<script src="${esc(chartJsCdn || 'https://cdn.jsdelivr.net/npm/chart.js@4.4.1/dist/chart.umd.min.js')}"><\/script>`;

    return chartBlock + `
<script>
(function(){
  var DATA = window.__RM_REPORT__;
  if (!DATA) return;

  var chartByCanvas = new Map();

  function yTickDecimals(ticks) {
    var vals = (ticks || []).map(function(t) {
      return (t && typeof t === 'object' && 'value' in t) ? Number(t.value) : Number(t);
    }).filter(function(v) { return isFinite(v); }).sort(function(a,b){ return a-b; });
    if (!vals.length) return 0;
    if (vals.length === 1) {
      var av = Math.abs(vals[0]);
      if (av === 0) return 2;
      if (av >= 100) return 0;
      if (av >= 10) return 1;
      if (av >= 1) return 2;
      return Math.min(6, Math.max(2, Math.ceil(-Math.log10(av)) + 1));
    }
    var minStep = Infinity;
    for (var i = 1; i < vals.length; i++) {
      var d = Math.abs(vals[i] - vals[i-1]);
      if (d > 0 && d < minStep) minStep = d;
    }
    if (!isFinite(minStep) || minStep <= 0) return 0;
    if (minStep >= 1) return 0;
    return Math.min(8, Math.ceil(-Math.log10(minStep) - 1e-12));
  }

  function fmtY(v, ticks) {
    var d = yTickDecimals(ticks);
    return Number(v).toLocaleString('ru-RU', {
      minimumFractionDigits: d > 0 ? d : 0,
      maximumFractionDigits: d,
      useGrouping: false
    });
  }

  function fmtTooltip(y, meta) {
    if (!isFinite(y)) return '—';
    var k = meta && meta.axisKind;
    if (k === 'cpu') return Number(y).toFixed(3) + ' ядра';
    if (k === 'ram' || k === 'storage') return Number(y).toFixed(2) + ' GiB';
    if (meta && meta.unit) return Number(y).toFixed(4) + ' ' + meta.unit;
    return String(y);
  }

  function renderDetail(rowId) {
    var panel = document.getElementById('rmr-detail-' + rowId);
    if (!panel || panel.dataset.rendered === '1') return;
    var detail = (DATA.details || {})[rowId];
    if (!detail) {
      panel.innerHTML = '<p class="rmr-detail-empty">Нет данных</p>';
      panel.dataset.rendered = '1';
      return;
    }
    if (detail.status === 'QUEUED') {
      panel.innerHTML = '<p class="rmr-detail-empty">Данные анализа ещё считаются (снапшот в очереди).</p>';
      panel.dataset.rendered = '1';
      return;
    }
    var html = '';
    var groups = detail.chartGroups || [];
    if (groups.length && typeof Chart !== 'undefined') {
      html += '<div class="rmr-charts">';
      groups.forEach(function(g, gi) {
        var cid = 'chart-' + rowId + '-' + gi;
        html += '<div class="rmr-chart-card"><div class="rmr-chart-title">' + escapeHtml(g.chartLabel || '') + '</div>';
        html += '<canvas class="rmr-chart-canvas" id="' + cid + '" height="200"></canvas></div>';
      });
      html += '</div>';
    } else if (!groups.length) {
      html += '<p class="rmr-detail-empty">Нет метрик за период анализа.</p>';
    } else {
      html += '<p class="rmr-detail-empty">Chart.js не загружен — графики недоступны.</p>';
    }
    var recs = detail.recommendations || [];
    if (recs.length) {
      html += '<div class="rmr-recs-title">Рекомендации</div><ul class="rmr-recs">';
      recs.forEach(function(line) {
        html += '<li>' + escapeHtml(line) + '</li>';
      });
      html += '</ul>';
    } else if (detail.status === 'READY') {
      html += '<p class="rmr-detail-empty">Сработавших правил нет.</p>';
    }
    panel.innerHTML = html;
    panel.dataset.rendered = '1';

    if (typeof Chart === 'undefined') return;
    groups.forEach(function(g, gi) {
      var cid = 'chart-' + rowId + '-' + gi;
      var canvas = document.getElementById(cid);
      if (!canvas) return;
      var yTitle = g.yAxisTitle || '';
      var seriesMeta = g.seriesMeta || [];
      var tickCb = function(value, _i, ticks) { return fmtY(value, ticks); };
      var cfg = {
        type: 'line',
        data: { labels: g.labels || [], datasets: (g.datasets || []).map(function(ds, dsi) {
          return {
            label: ds.label,
            data: ds.data,
            borderColor: ds.borderColor,
            backgroundColor: 'transparent',
            borderWidth: 2,
            tension: 0.28,
            fill: false,
            spanGaps: true,
            pointRadius: 0,
            pointHoverRadius: 5
          };
        })},
        options: {
          responsive: true,
          maintainAspectRatio: true,
          interaction: { mode: 'index', intersect: false },
          plugins: {
            legend: { display: (g.datasets || []).length > 1, position: 'bottom' },
            tooltip: {
              callbacks: {
                label: function(ctx) {
                  var meta = seriesMeta[ctx.datasetIndex] || {};
                  return ctx.dataset.label + ': ' + fmtTooltip(ctx.parsed.y, meta);
                }
              }
            }
          },
          scales: {
            x: { ticks: { maxRotation: 0, autoSkip: true, maxTicksLimit: 14 } },
            y: {
              beginAtZero: true,
              min: 0,
              max: g.yScaleMax,
              title: yTitle ? { display: true, text: yTitle } : { display: false },
              ticks: { callback: tickCb }
            }
          }
        }
      };
      chartByCanvas.set(cid, new Chart(canvas, cfg));
    });
  }

  function escapeHtml(s) {
    return String(s || '').replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;');
  }

  function destroyDetailCharts(rowId) {
    var prefix = 'chart-' + rowId + '-';
    chartByCanvas.forEach(function(ch, id) {
      if (id.indexOf(prefix) === 0) {
        ch.destroy();
        chartByCanvas.delete(id);
      }
    });
    var panel = document.getElementById('rmr-detail-' + rowId);
    if (panel) {
      panel.dataset.rendered = '';
      panel.innerHTML = '';
    }
  }

  document.querySelectorAll('.rmr-expand-btn').forEach(function(btn) {
    btn.addEventListener('click', function() {
      var rowId = btn.getAttribute('data-expand');
      var detailTr = document.querySelector('tr[data-detail="' + rowId + '"]');
      if (!detailTr) return;
      var open = detailTr.hidden;
      if (open) {
        detailTr.hidden = false;
        btn.setAttribute('aria-expanded', 'true');
        btn.textContent = '▾';
        renderDetail(rowId);
      } else {
        detailTr.hidden = true;
        btn.setAttribute('aria-expanded', 'false');
        btn.textContent = '▸';
        destroyDetailCharts(rowId);
      }
    });
  });

  document.querySelectorAll('.rmr-table').forEach(function(table) {
    var sortState = {};
    table.querySelectorAll('th[data-col]').forEach(function(th) {
      th.addEventListener('click', function() {
        var col = th.getAttribute('data-col');
        var dir = sortState[col] === 'asc' ? 'desc' : (sortState[col] === 'desc' ? null : 'asc');
        sortState = {};
        if (dir) sortState[col] = dir;
        var tbody = table.querySelector('tbody');
        var pairs = [];
        tbody.querySelectorAll('tr.rmr-data-row').forEach(function(tr) {
          var rowId = tr.getAttribute('data-row-id');
          var detail = tbody.querySelector('tr[data-detail="' + rowId + '"]');
          pairs.push({ data: tr, detail: detail });
        });
        pairs.sort(function(a, b) {
          if (!dir) return 0;
          var ac = a.data.querySelector('td[data-col="' + col + '"]');
          var bc = b.data.querySelector('td[data-col="' + col + '"]');
          var av = (ac && ac.textContent) || '';
          var bv = (bc && bc.textContent) || '';
          var an = parseFloat(av.replace(',', '.'));
          var bn = parseFloat(bv.replace(',', '.'));
          var cmp = (!isNaN(an) && !isNaN(bn)) ? (an - bn) : av.localeCompare(bv, 'ru');
          return dir === 'asc' ? cmp : -cmp;
        });
        pairs.forEach(function(p) {
          tbody.appendChild(p.data);
          if (p.detail) tbody.appendChild(p.detail);
        });
      });
    });
  });

  document.querySelectorAll('.rmr-filter-input').forEach(function(input) {
    input.addEventListener('input', function() {
      var gk = input.getAttribute('data-filter');
      var q = (input.value || '').trim().toLowerCase();
      document.querySelectorAll('table[data-table="' + gk + '"] tbody tr.rmr-data-row').forEach(function(tr) {
        var hay = (tr.getAttribute('data-search') || '').toLowerCase();
        var show = !q || hay.indexOf(q) >= 0;
        tr.style.display = show ? '' : 'none';
        var rowId = tr.getAttribute('data-row-id');
        var det = document.querySelector('tr[data-detail="' + rowId + '"]');
        if (det && !show) {
          det.hidden = true;
          var btn = tr.querySelector('.rmr-expand-btn');
          if (btn) { btn.textContent = '▸'; btn.setAttribute('aria-expanded', 'false'); }
          destroyDetailCharts(rowId);
        }
      });
    });
  });
})();
<\/script>`;
  }

  /**
   * @param {object} payload
   * @param {string|null} chartJsInline — исходник Chart.js для встраивания
   * @param {string} [chartJsCdn]
   */
  function buildRmReportHtml(payload, chartJsInline, chartJsCdn) {
    const p = payload || {};
    const okdEntries = p.okdEntries || [];
    const vmEntries = p.vmEntries || [];
    const meta = p.meta || {};

    let body = '';
    if (okdEntries.length) {
      body += groupSummaryHtml(okdEntries.map((e) => e.row), 'ОКД');
      body += buildGroupTableHtml('okd', okdEntries);
      body += '</details>';
    }
    if (vmEntries.length) {
      body += groupSummaryHtml(vmEntries.map((e) => e.row), 'Виртуальные машины');
      body += buildGroupTableHtml('vm', vmEntries);
      body += '</details>';
    }
    if (!okdEntries.length && !vmEntries.length) {
      body = '<p class="rmr-meta">Нет ресурсов OKD/VM для выбранных фильтров.</p>';
    }

    const safeJson = JSON.stringify({
      details: p.details || {},
    }).replace(/</g, '\\u003c');

    return `<!DOCTYPE html>
<html lang="ru">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${esc(p.productName || 'Отчёт')} — InfraAdvisor</title>
<style>${REPORT_CSS}</style>
</head>
<body>
<h1>${esc(p.productName || 'Продукт')}</h1>
<div class="rmr-meta">
  <div>Сформирован: ${esc(meta.generatedAt || '')}</div>
  <div>Только с рекомендациями: ${meta.onlyWithRecommendations ? 'да' : 'нет'}</div>
  <div>Контур: ${esc(meta.envLabel || 'все')}</div>
  <div>Тип ресурса: ${esc(meta.infraLabel || 'все')}</div>
</div>
${body}
<script>window.__RM_REPORT__ = ${safeJson};<\/script>
${buildChartScript(chartJsInline, chartJsCdn)}
</body>
</html>`;
  }

  global.buildRmReportHtml = buildRmReportHtml;
})(typeof window !== 'undefined' ? window : globalThis);
