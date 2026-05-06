-- Дополнение правил до методологии v2 / PROMETHEUS_RULES.yaml.
-- Ограничение системы: метрики храним по суткам, семантика "истинно на текущем срезе окна".
-- Поэтому правила используем через оконные функции max_w30/min_w7/... и пороги T_* из START_LIMITS.md.

-- Вставляем только отсутствующие по имени+infra_type (чтобы миграция была идемпотентной).
INSERT INTO recommendation_rule (name, infra_type, result_status, formula, description, priority, enabled)
SELECT x.name, x.infra_type, x.result_status, x.formula, x.description, x.priority, x.enabled
FROM (
  VALUES
-- VM: CPU up/down
(
  'VM: CPU близко к потолку (30d пик)',
  'vm',
  'add_cpu',
  'max_w30(VM_CPU_CORES) / max_w30(VM_VCPU_COUNT) > T_cpu_high or max_w7(VM_LOAD5) / max_w30(VM_VCPU_COUNT) > T_load_high',
  'Methodology v2: CPU близко к потолку по пику за 30 суток или saturation по load/vCPU. Пороговые значения редактируются в «Конфигурация → Пороги».',
  11,
  true
),
(
  'VM: CPU заметно завышен (30d пик)',
  'vm',
  'reduce_cpu',
  'max_w30(VM_CPU_CORES) / max_w30(VM_VCPU_COUNT) < T_cpu_low and max_w30(VM_LOAD5) / max_w30(VM_VCPU_COUNT) < T_load_low and max_w30(VM_CPU_STEAL) <= 0 and max_w30(VM_SWAP_OUT) == 0 and max_w30(VM_NET_ERR_DROP) == 0',
  'Methodology v2: низкий пик CPU за 30 суток + нет признаков узких мест (steal/swap/network). Для уменьшения требуется больше подтверждений, чем для увеличения.',
  82,
  true
),

-- VM: RAM up/down
(
  'VM: RAM мало (7d min) или swap',
  'vm',
  'add_ram',
  'max_w7(VM_MEM_TOTAL) > 0 and (min_w7(VM_MEM_AVAIL) / max_w7(VM_MEM_TOTAL) < T_vm_mem_avail_ratio_low or max_w30(VM_SWAP_OUT) > 0)',
  'Methodology v2: низкий MemAvailable (худший запас за 7 суток) или есть swap — это симптом давления на память.',
  21,
  true
),
(
  'VM: RAM заметно завышена (30d пик)',
  'vm',
  'reduce_ram',
  'max_w30(VM_MEM_USED) / max_w30(VM_MEM_TOTAL) < T_mem_low and max_w30(VM_SWAP_OUT) == 0 and max_w30(VM_NET_ERR_DROP) == 0',
  'Methodology v2: низкий пик использования памяти за 30 суток + swap отсутствует. Память уменьшаем осторожнее CPU (safe-step).',
  83,
  true
),

-- VM: Disk up/down (упрощённо под суточную модель)
(
  'VM: диск близко к заполнению (30d)',
  'vm',
  'expand_disk',
  'max_w30(VM_FS_SIZE) > 0 and min_w30(VM_FS_AVAIL) / max_w30(VM_FS_SIZE) < T_disk_low',
  'Methodology v2: мало свободного места по худшему значению за период. Для прогноза (predict_linear) в суточной модели потребуется отдельная derived-метрика.',
  30,
  true
),
(
  'VM: диск заметно недоиспользуется (90d пик) — на следующий цикл',
  'vm',
  'plan_disk_shrink',
  'max_w90(VM_FS_SIZE) > 0 and max_w90(VM_FS_USED) / max_w90(VM_FS_SIZE) < T_disk_low_for_down',
  'Methodology v2: уменьшение диска обычно применяют только на следующий цикл/миграцию. В текущей версии правило маркирует кандидата при низком пике заполненности.',
  95,
  false
),

-- OKD namespace: storage quota up/down (NS_QUOTA_STOR_*)
(
  'OKD namespace: квота storage близко к потолку',
  'okd',
  'expand_disk',
  'NS_QUOTA_STOR_HARD > 0 and max_w30(NS_QUOTA_STOR_USED) / max_w30(NS_QUOTA_STOR_HARD) > T_quota_high',
  'Methodology v2: storage quota близка к исчерпанию (пик used/hard за 30 суток).',
  14,
  true
),
(
  'OKD namespace: квота storage сильно завышена',
  'okd',
  'plan_disk_shrink',
  'NS_QUOTA_STOR_HARD > 0 and max_w60(NS_QUOTA_STOR_USED) / max_w60(NS_QUOTA_STOR_HARD) < T_quota_storage_low',
  'Methodology v2: storage quota долго недоиспользуется (окно 60 суток).',
  82,
  true
),

-- OKD containers: ephemeral FS up/down
(
  'OKD: ephemeral storage близко к лимиту',
  'okd_container',
  'expand_disk',
  'FS_LIMIT > 0 and max_w30(FS_USAGE) / max_w30(FS_LIMIT) > T_fs_ratio',
  'Methodology v2: используемый ephemeral storage близок к лимиту (пик за 30 суток).',
  16,
  true
),
(
  'OKD: ephemeral storage заметно завышен',
  'okd_container',
  'plan_disk_shrink',
  'FS_LIMIT > 0 and max_w30(FS_USAGE) / max_w30(FS_LIMIT) < T_fs_low',
  'Methodology v2: лимит ephemeral storage долго недоиспользуется (кандидат на снижение).',
  90,
  true
)
) AS x(name, infra_type, result_status, formula, description, priority, enabled)
WHERE NOT EXISTS (
  SELECT 1 FROM recommendation_rule r
  WHERE r.name = x.name AND r.infra_type = x.infra_type
);

