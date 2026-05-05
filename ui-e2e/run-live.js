const { spawn } = require('node:child_process');
const { setTimeout: sleep } = require('node:timers/promises');

async function run(cmd, args, opts = {}) {
  return new Promise((resolve, reject) => {
    const isCmdOnWindows = process.platform === 'win32' && String(cmd).toLowerCase().endsWith('.cmd');
    const p = spawn(cmd, args, { stdio: 'inherit', shell: isCmdOnWindows, ...opts });
    p.on('error', reject);
    p.on('exit', (code) => {
      if (code === 0) resolve();
      else reject(new Error(`${cmd} ${args.join(' ')} exited with code ${code}`));
    });
  });
}

async function probe(url) {
  // Node 18+ has fetch globally
  const res = await fetch(url, { method: 'GET', cache: 'no-store' });
  const ct = (res.headers.get('content-type') || '').toLowerCase();
  // Actuator health часто отдаёт "application/vnd.spring-boot.actuator.v3+json".
  // Нам важно только что это JSON.
  const okJson = res.ok && ct.includes('json');
  return { ok: res.ok, okJson, status: res.status, ct };
}

async function waitFor(url, { timeoutMs = 120_000, stepMs = 2_000 } = {}) {
  const startedAt = Date.now();
  // eslint-disable-next-line no-constant-condition
  while (true) {
    try {
      const r = await probe(url);
      if (r.okJson) return;
    } catch (_) {
      // ignore and retry
    }
    if (Date.now() - startedAt > timeoutMs) {
      throw new Error(`Не дождались готовности по URL: ${url}`);
    }
    await sleep(stepMs);
  }
}

async function main() {
  const composeArgs = ['compose', '-f', 'docker-compose.dev.yml', '-f', 'docker-compose.e2e.yml'];

  // 1) Сборка JAR (docker/app/Dockerfile копирует target/*-exec.jar)
  // Используем wrapper, чтобы не зависеть от установки Maven в PATH.
  const mvnCmd = process.platform === 'win32' ? 'mvnw.cmd' : './mvnw';
  await run(mvnCmd, ['-q', '-DskipTests', 'package']);

  // 2) Чистый старт окружения (важно для детерминированных сидов)
  await run('docker', [...composeArgs, 'down', '-v'], { env: process.env }).catch(() => {});

  // 3) Поднимаем окружение. Схему+сиды поднимает Postgres через /docker-entrypoint-initdb.d
  // (см. docker-compose.dev.yml), а в e2e-оверлее мы отключаем фонового воркера.
  await run('docker', [...composeArgs, 'up', '-d', '--build'], { env: process.env });

  try {
    // 4) Ждём готовность бэкенда
    await waitFor('http://127.0.0.1:8080/actuator/health', { timeoutMs: 240_000 });
    // 5) Ждём UI (nginx)
    await waitFor('http://127.0.0.1:4200/api/actuator/health', { timeoutMs: 240_000 });

    // 6) Запускаем Playwright live-тесты
    const npxCmd = process.platform === 'win32' ? 'npx.cmd' : 'npx';
    await run(npxCmd, ['playwright', 'test', '-c', 'playwright.live.config.js']);
  } finally {
    // 7) Гасим окружение и чистим volume, чтобы следующий запуск был повторяемым
    await run('docker', [...composeArgs, 'down', '-v'], { env: process.env }).catch(() => {});
    // маленькая пауза, чтобы docker успел освободить порты
    await sleep(1000);
  }
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});

