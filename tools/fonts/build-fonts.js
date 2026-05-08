const fs = require('node:fs');
const path = require('node:path');

const subsetFont = require('subset-font');

function ensureDir(p) {
  fs.mkdirSync(p, { recursive: true });
}

function read(p) {
  return fs.readFileSync(p);
}

function write(p, buf) {
  ensureDir(path.dirname(p));
  fs.writeFileSync(p, buf);
}

async function main() {
  const outDir = path.resolve('docker/ui/static/vendor/fonts');
  const licensesDir = path.resolve('docker/ui/static/vendor/fonts/licenses');
  ensureDir(outDir);
  ensureDir(licensesDir);

  // ---- Material Symbols Outlined (делаем поднабор по реально используемым "лигатурам")
  // Это сильно уменьшает размер по сравнению с полным шрифтом.
  const msBase = path.dirname(require.resolve('@fontsource-variable/material-symbols-outlined/package.json'));
  const msFilesDir = path.join(msBase, 'files');

  // В variable-версии Fontsource файл обычно называется так:
  // material-symbols-outlined-latin-wght-normal.woff2
  // Если когда-то имя изменится — скрипт упадёт, и это сразу будет видно.
  const msSource = path.join(msFilesDir, 'material-symbols-outlined-latin-wght-normal.woff2');

  // Лигатуры Material Symbols, которые встречаются в статике (index.html, app.js, модалки).
  // Если добавили новую иконку — допишите имя сюда и выполните: npm run fonts:build
  const iconLigatures = [
    'badge',
    'check_circle',
    'chevron_left',
    'chevron_right',
    'database',
    'delete_sweep',
    'dns',
    'download',
    'help',
    'info',
    'play_arrow',
    'play_circle',
    'query_stats',
    'refresh',
    'rule',
    'schedule',
    'science',
    'sell',
    'show_chart',
    'space_dashboard',
    'table_chart',
    'table_view',
    'touch_app',
    'travel_explore',
    'tune',
    'warning',
  ];

  const msText = iconLigatures.join(' ');
  const msSubset = await subsetFont(read(msSource), msText, {
    targetFormat: 'woff2',
    // "Замораживаем" вариативные оси, чтобы не тащить лишние варианты глифов.
    // Важно: в файле "*-wght-normal.woff2" реально есть только ось wght.
    // Остальные оси (opsz/FILL/GRAD) живут в других файлах (см. node_modules/@fontsource-variable/.../files).
    variationAxes: {
      wght: 400,
    },
  });
  write(path.join(outDir, 'MaterialSymbolsOutlined-subset.woff2'), msSubset);

  // Лицензии (OFL). Кладём рядом, чтобы было понятно, откуда ноги растут.
  // Fontsource хранит лицензию в package root.
  const msLicense = path.join(msBase, 'LICENSE');
  if (fs.existsSync(msLicense)) write(path.join(licensesDir, 'MaterialSymbolsOutlined-LICENSE.txt'), read(msLicense));

  // Готово.
  // Примечание: PT Root UI мы скачиваем и храним прямо в репозитории (см. vendor/fonts + OFL).
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});

