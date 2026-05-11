-- Однозначные правила «увеличить ресурс»: убираем OR из одного methodology-кода (разные причины → разные правила).
-- Приоритет «увеличить» над «уменьшить» на уровне сайзинга уже в Java (dropContradictingSizingRecs + merge в ResourceSizingCalculator).

-- ─── OKD container: CPU near-limit vs throttling ─────────────────────────
UPDATE recommendation_rule
SET
  formula = 'CPU_LIMITS > 0 and max_w30(CPU_USAGE) / max_w30(CPU_LIMITS) > T_cpu_high',
  description =
    'Methodology v2 R-SVC-CPU-UP-01: только высокий пик CPU к лимиту за 30 суток. Throttling — отдельное правило R-SVC-CPU-UP-02.'
WHERE infra_type = 'okd_container'
  AND methodology_code = 'R-SVC-CPU-UP-01';

INSERT INTO recommendation_rule (name, infra_type, result_status, formula, description, priority, enabled, methodology_code)
SELECT
  'OKD: throttling CPU (лимит) — отдельное правило',
  'okd_container',
  'add_cpu',
  'CPU_LIMITS > 0 and max_w30(CPU_THROTTLE) > T_throttle_rate',
  'Methodology v2 R-SVC-CPU-UP-02: заметный throttling при ненулевом CPU limit. Ранее было OR внутри R-SVC-CPU-UP-01.',
  9,
  true,
  'R-SVC-CPU-UP-02'
WHERE NOT EXISTS (
  SELECT 1 FROM recommendation_rule r WHERE r.methodology_code = 'R-SVC-CPU-UP-02'
);

INSERT INTO recommendation_rule_tag (rule_id, tag_id)
SELECT r_new.id, rt.tag_id
FROM recommendation_rule r_new
JOIN recommendation_rule r_old
  ON r_old.infra_type = 'okd_container' AND r_old.methodology_code = 'R-SVC-CPU-UP-01'
JOIN recommendation_rule_tag rt ON rt.rule_id = r_old.id
WHERE r_new.methodology_code = 'R-SVC-CPU-UP-02'
  AND NOT EXISTS (
    SELECT 1 FROM recommendation_rule_tag x WHERE x.rule_id = r_new.id AND x.tag_id = rt.tag_id
  );

-- ─── VM: CPU saturation vs load5 ───────────────────────────────────────────
UPDATE recommendation_rule
SET
  formula =
    'max_w30(VM_VCPU_COUNT) > 0 and max_w30(VM_CPU_CORES) / max_w30(VM_VCPU_COUNT) > T_cpu_high',
  description =
    'Methodology v2 R-VM-CPU-UP-01: пик CPU к vCPU за 30 суток выше T_cpu_high. Нагрузка load5 — правило R-VM-CPU-UP-02.'
WHERE infra_type = 'vm'
  AND methodology_code = 'R-VM-CPU-UP-01';

INSERT INTO recommendation_rule (name, infra_type, result_status, formula, description, priority, enabled, methodology_code)
SELECT
  'VM: высокая нагрузка load5 относительно vCPU (7d)',
  'vm',
  'add_cpu',
  'max_w30(VM_VCPU_COUNT) > 0 and max_w7(VM_LOAD5) / max_w30(VM_VCPU_COUNT) > T_load_high'
    || ' and max_w30(VM_CPU_CORES) / max_w30(VM_VCPU_COUNT) <= T_cpu_high',
  'Methodology v2 R-VM-CPU-UP-02: saturation по load5, когда отношение пика CPU к vCPU ещё не выше T_cpu_high (нет дубля с UP-01).',
  10,
  true,
  'R-VM-CPU-UP-02'
WHERE NOT EXISTS (
  SELECT 1 FROM recommendation_rule r WHERE r.methodology_code = 'R-VM-CPU-UP-02'
);

INSERT INTO recommendation_rule_tag (rule_id, tag_id)
SELECT r_new.id, rt.tag_id
FROM recommendation_rule r_new
JOIN recommendation_rule r_old ON r_old.infra_type = 'vm' AND r_old.methodology_code = 'R-VM-CPU-UP-01'
JOIN recommendation_rule_tag rt ON rt.rule_id = r_old.id
WHERE r_new.methodology_code = 'R-VM-CPU-UP-02'
  AND NOT EXISTS (
    SELECT 1 FROM recommendation_rule_tag x WHERE x.rule_id = r_new.id AND x.tag_id = rt.tag_id
  );

-- ─── VM: диск — мало места vs прогноз заполнения ───────────────────────────
UPDATE recommendation_rule
SET
  formula = 'max_w30(VM_FS_SIZE) > 0 and min_w30(VM_FS_AVAIL) / max_w30(VM_FS_SIZE) < T_disk_low',
  description =
    'Methodology v2 R-VM-DISK-UP-01: мало свободного места (худший avail/size за 30 суток). Прогноз — R-VM-DISK-UP-02.'
WHERE infra_type = 'vm'
  AND methodology_code = 'R-VM-DISK-UP-01';

INSERT INTO recommendation_rule (name, infra_type, result_status, formula, description, priority, enabled, methodology_code)
SELECT
  'VM: диск — прогноз заполнения (linear 90d)',
  'vm',
  'expand_disk',
  'max_w30(VM_FS_SIZE) > 0 and VM_FS_USED_LIN90_FORECAST > 0'
    || ' and VM_FS_USED_LIN90_FORECAST >= max_w30(VM_FS_SIZE) * (1 - T_disk_low)',
  'Methodology v2 R-VM-DISK-UP-02: прогноз использования достигает критического запаса по T_disk_low. Отдельно от «мало места сейчас».',
  29,
  true,
  'R-VM-DISK-UP-02'
WHERE NOT EXISTS (
  SELECT 1 FROM recommendation_rule r WHERE r.methodology_code = 'R-VM-DISK-UP-02'
);

INSERT INTO recommendation_rule_tag (rule_id, tag_id)
SELECT r_new.id, rt.tag_id
FROM recommendation_rule r_new
JOIN recommendation_rule r_old ON r_old.infra_type = 'vm' AND r_old.methodology_code = 'R-VM-DISK-UP-01'
JOIN recommendation_rule_tag rt ON rt.rule_id = r_old.id
WHERE r_new.methodology_code = 'R-VM-DISK-UP-02'
  AND NOT EXISTS (
    SELECT 1 FROM recommendation_rule_tag x WHERE x.rule_id = r_new.id AND x.tag_id = rt.tag_id
  );
