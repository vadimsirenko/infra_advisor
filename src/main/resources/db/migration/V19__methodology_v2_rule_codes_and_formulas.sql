-- METHODOLOGY v2 / PROMETHEUS_RULES.yaml: коды правил, выравнивание формул, gate, отключение дублей.

ALTER TABLE recommendation_rule
  ADD COLUMN IF NOT EXISTS methodology_code VARCHAR(32) NULL;

COMMENT ON COLUMN recommendation_rule.methodology_code IS 'Код правила из METHODOLOGY.v2 / PROMETHEUS_RULES.yaml (R-VM-CPU-UP-01, …).';

-- Пороги для gate и тренда диска (идемпотентно).
INSERT INTO rule_threshold (code, name, description, value, default_value)
VALUES
(
  'T_disk_lat_gate',
  'VM: задержка диска (gate)',
  'Порог средней задержки чтения/записи (с/оп), выше которого не доверяем даунсайзу CPU/RAM (как R-VM-GATE-DISK).',
  0.05,
  0.05
),
(
  'T_gate_steal_min',
  'VM: минимальный steal для gate',
  'Минимальное значение steal (ядра rate), при котором считаем R-VM-GATE-STEAL активным.',
  0.0001,
  0.0001
),
(
  'T_disk_slope_flat_max',
  'VM: диск — «плоский» тренд (МиБ/сутки)',
  'Модуль наклона линейной регрессии занятого места в тех же единицах, что и метрики после metric_coeff (обычно МиБ/сутки).',
  8,
  8
)
ON CONFLICT (code) DO NOTHING;

-- methodology_code по имени правила
UPDATE recommendation_rule SET methodology_code = 'R-SVC-CPU-UP-01' WHERE name = 'OKD: высокая утилизация CPU / лимит';
UPDATE recommendation_rule SET methodology_code = 'R-SVC-RAM-UP-01' WHERE name = 'OKD: высокая утилизация RAM / лимит';
UPDATE recommendation_rule SET methodology_code = 'R-SVC-CPU-DOWN-01' WHERE name = 'OKD: низкое потребление CPU и RAM';
UPDATE recommendation_rule SET methodology_code = 'R-K8S-02' WHERE name = 'OKD: throttling CPU';
UPDATE recommendation_rule SET methodology_code = 'R-K8S-04' WHERE name = 'OKD: рестарты подов';
UPDATE recommendation_rule SET methodology_code = 'R-VM-RAM-UP-01' WHERE name = 'VM: низкий MemAvailable относительно total';
UPDATE recommendation_rule SET methodology_code = 'R-VM-RAM-UP-01' WHERE name = 'VM: подозрение на swap';
UPDATE recommendation_rule SET methodology_code = 'R-VM-GATE-STEAL' WHERE name = 'VM: steal time';
UPDATE recommendation_rule SET methodology_code = 'R-NS-CPU-UP-01' WHERE name = 'OKD namespace: квота CPU близко к потолку';
UPDATE recommendation_rule SET methodology_code = 'R-NS-RAM-UP-01' WHERE name = 'OKD namespace: квота RAM близко к потолку';
UPDATE recommendation_rule SET methodology_code = 'R-NS-CPU-DOWN-01' WHERE name = 'OKD namespace: квота CPU сильно завышена';
UPDATE recommendation_rule SET methodology_code = 'R-NS-RAM-DOWN-01' WHERE name = 'OKD namespace: квота RAM сильно завышена';
UPDATE recommendation_rule SET methodology_code = 'R-VM-CPU-UP-01' WHERE name = 'VM: CPU близко к потолку (30d пик)';
UPDATE recommendation_rule SET methodology_code = 'R-VM-CPU-DOWN-01' WHERE name = 'VM: CPU заметно завышен (30d пик)';
UPDATE recommendation_rule SET methodology_code = 'R-VM-RAM-UP-01' WHERE name = 'VM: RAM мало (7d min) или swap';
UPDATE recommendation_rule SET methodology_code = 'R-VM-RAM-DOWN-01' WHERE name = 'VM: RAM заметно завышена (30d пик)';
UPDATE recommendation_rule SET methodology_code = 'R-VM-DISK-UP-01' WHERE name = 'VM: диск близко к заполнению (30d)';
UPDATE recommendation_rule SET methodology_code = 'R-VM-DISK-DOWN-01' WHERE name = 'VM: диск заметно недоиспользуется (90d пик) — на следующий цикл';
UPDATE recommendation_rule SET methodology_code = 'R-NS-STOR-UP-01' WHERE name = 'OKD namespace: квота storage близко к потолку';
UPDATE recommendation_rule SET methodology_code = 'R-NS-STOR-DOWN-01' WHERE name = 'OKD namespace: квота storage сильно завышена';
UPDATE recommendation_rule SET methodology_code = 'R-SVC-EPH-UP-01' WHERE name = 'OKD: ephemeral storage близко к лимиту';
UPDATE recommendation_rule SET methodology_code = 'R-SVC-EPH-DOWN-01' WHERE name = 'OKD: ephemeral storage заметно завышен';

-- R-SVC-CPU-UP-01: утилизация ИЛИ throttling (как в YAML).
UPDATE recommendation_rule
SET formula = '(CPU_LIMITS > 0 and max_w30(CPU_USAGE) / max_w30(CPU_LIMITS) > T_cpu_high) or (max_w30(CPU_THROTTLE) > T_throttle_rate)'
WHERE name = 'OKD: высокая утилизация CPU / лимит';

-- Отдельное правило throttling отключаем (дубль OR в R-SVC-CPU-UP-01).
UPDATE recommendation_rule SET enabled = false WHERE name = 'OKD: throttling CPU';

-- Split: было одно правило CPU+RAM — оставляем строку как CPU-down, добавляем RAM-down.
UPDATE recommendation_rule
SET
  name = 'OKD: низкое потребление CPU (лимит)',
  formula = 'CPU_LIMITS > 0 and max_w30(CPU_USAGE) / max_w30(CPU_LIMITS) < T_cpu_low and max_w30(CPU_THROTTLE) <= 0.00001 and max_w30(RESTARTS) <= 0.00001',
  description = 'Methodology v2 R-SVC-CPU-DOWN-01: низкий пик CPU к лимиту за 30 суток, без throttling и без роста рестартов (суточная модель).'
WHERE name = 'OKD: низкое потребление CPU и RAM';

INSERT INTO recommendation_rule (name, infra_type, result_status, formula, description, priority, enabled, methodology_code)
SELECT
  'OKD: низкое потребление RAM (лимит)',
  'okd_container',
  'reduce_ram',
  'RAM_LIMITS > 0 and max_w30(RAM_USAGE) / max_w30(RAM_LIMITS) < T_mem_low and max_w30(RESTARTS) <= 0.00001',
  'Methodology v2 R-SVC-RAM-DOWN-01: низкий пик working set к memory limit за 30 суток, без симптома рестартов.',
  31,
  true,
  'R-SVC-RAM-DOWN-01'
WHERE NOT EXISTS (
  SELECT 1 FROM recommendation_rule r WHERE r.name = 'OKD: низкое потребление RAM (лимит)' AND r.infra_type = 'okd_container'
);

UPDATE recommendation_rule SET methodology_code = 'R-SVC-CPU-DOWN-01' WHERE name = 'OKD: низкое потребление CPU (лимит)';

-- R-SVC-RAM-UP-01: ratio ИЛИ рестарты за 7 суток.
UPDATE recommendation_rule
SET formula =
  '(RAM_LIMITS > 0 and max_w30(RAM_USAGE) / max_w30(RAM_LIMITS) > T_near_mem_limit) or (max_w7(RESTARTS) > T_restarts_per_day)'
WHERE name = 'OKD: высокая утилизация RAM / лимит';

-- Дубли VM: отключаем старые короткие правила (покрыты R-VM-RAM-UP-01 и gate).
UPDATE recommendation_rule SET enabled = false WHERE name IN (
  'VM: низкий MemAvailable относительно total',
  'VM: подозрение на swap',
  'VM: steal time'
);

-- R-VM-RAM-UP-01: минимальный «пол» MemAvailable по корзинам RAM — Java подставляет T_MEM_AVAIL_MIN_EFFECTIVE (те же единицы, что у метрик после metric_coeff).
UPDATE recommendation_rule
SET formula =
  'max_w7(VM_MEM_TOTAL) > 0 and (min_w7(VM_MEM_AVAIL) < T_MEM_AVAIL_MIN_EFFECTIVE or max_w30(VM_SWAP_OUT) > 0)'
WHERE name = 'VM: RAM мало (7d min) или swap';

-- R-VM-CPU-DOWN-01: load/vCPU за 30 суток как в §8.3.
UPDATE recommendation_rule
SET formula =
  'max_w30(VM_CPU_CORES) / max_w30(VM_VCPU_COUNT) < T_cpu_low and max_w30(VM_LOAD5) / max_w30(VM_VCPU_COUNT) < T_load_low and max_w30(VM_CPU_STEAL) <= 0 and max_w30(VM_SWAP_OUT) == 0 and max_w30(VM_NET_ERR_DROP) == 0'
WHERE name = 'VM: CPU заметно завышен (30d пик)';

-- R-VM-DISK-UP-01: мало места ИЛИ прогноз заполнения (переменные VM_FS_USED_LIN90_FORECAST / slope из Java).
UPDATE recommendation_rule
SET formula =
  '(max_w30(VM_FS_SIZE) > 0 and min_w30(VM_FS_AVAIL) / max_w30(VM_FS_SIZE) < T_disk_low) or (max_w30(VM_FS_SIZE) > 0 and VM_FS_USED_LIN90_FORECAST > 0 and VM_FS_USED_LIN90_FORECAST >= max_w30(VM_FS_SIZE) * (1 - T_disk_low))'
WHERE name = 'VM: диск близко к заполнению (30d)';

-- R-VM-DISK-DOWN-01: включить + плоский тренд.
UPDATE recommendation_rule
SET
  enabled = true,
  formula =
    'max_w90(VM_FS_SIZE) > 0 and max_w90(VM_FS_USED) / max_w90(VM_FS_SIZE) < T_disk_low_for_down and abs(VM_FS_USED_REG_SLOPE) < T_disk_slope_flat_max',
  result_status = 'plan_disk_shrink',
  description = 'Methodology v2 R-VM-DISK-DOWN-01: низкий пик заполненности 90 суток и плоский тренд; применять на следующий цикл/миграцию.'
WHERE name = 'VM: диск заметно недоиспользуется (90d пик) — на следующий цикл';

-- Gate: отдельные правила (result_status = gate).
INSERT INTO recommendation_rule (name, infra_type, result_status, formula, description, priority, enabled, methodology_code)
SELECT 'VM: gate — заметный CPU steal', 'vm', 'gate',
  'max_w7(VM_CPU_STEAL) > T_gate_steal_min',
  'R-VM-GATE-STEAL: есть steal time — увеличение/уменьшение vCPU проверять вручную (гипервизор/переподписка).',
  5, true, 'R-VM-GATE-STEAL'
WHERE NOT EXISTS (SELECT 1 FROM recommendation_rule WHERE methodology_code = 'R-VM-GATE-STEAL');

INSERT INTO recommendation_rule (name, infra_type, result_status, formula, description, priority, enabled, methodology_code)
SELECT 'VM: gate — высокая задержка диска', 'vm', 'gate',
  '(max_w7(VM_DISK_READ_LAT) > T_disk_lat_gate) or (max_w7(VM_DISK_WRITE_LAT) > T_disk_lat_gate)',
  'R-VM-GATE-DISK: высокая latency диска — даунсайз CPU/RAM не считаем безопасным до разборки сториджа.',
  6, true, 'R-VM-GATE-DISK'
WHERE NOT EXISTS (SELECT 1 FROM recommendation_rule WHERE methodology_code = 'R-VM-GATE-DISK');
