-- Дополняем каталог порогов до START_LIMITS.md и приводим к именам T_*.
-- Сохраняем совместимость: где раньше использовали THR_* — переводим формулы на T_*.

INSERT INTO rule_threshold (code, name, description, value, default_value)
VALUES
  (
    'T_cpu_target_ratio',
    'CPU: целевая загрузка после изменения',
    'После изменения ресурса пик CPU должен занимать примерно эту долю от нового размера (rightsizing target).',
    0.70,
    0.70
  ),
  (
    'T_cpu_high',
    'CPU: близко к потолку',
    'Порог для «пик близко к лимиту/выделенному CPU».',
    0.85,
    0.85
  ),
  (
    'T_cpu_low',
    'CPU: заметно завышен',
    'Порог для кандидатов на уменьшение CPU (низкие пики usage относительно выделенного).',
    0.45,
    0.45
  ),
  (
    'T_load_high',
    'CPU: высокий load/vCPU',
    'Порог saturation по нормализованному load (load/vCPU).',
    1.20,
    1.20
  ),
  (
    'T_load_low',
    'CPU: низкий load/vCPU',
    'Порог «очередь на CPU стабильно низкая» для кандидатов на уменьшение.',
    0.70,
    0.70
  ),
  (
    'T_throttle_rate',
    'CPU: заметный throttling (доля)',
    'Порог доли throttling (rate), после которого считаем throttling устойчивым симптомом.',
    0.05,
    0.05
  ),
  (
    'T_throttle_s_per_day',
    'CPU: throttling секунд в сутки',
    'Суммарный throttling за сутки (секунды/день), после которого это повод разбирать (symptom).',
    300,
    300
  ),
  (
    'T_mem_target_ratio',
    'RAM: целевая загрузка после изменения',
    'После изменения ресурса пик памяти должен занимать примерно эту долю от нового размера.',
    0.75,
    0.75
  ),
  (
    'T_mem_low',
    'RAM: заметно завышена',
    'Порог для кандидатов на уменьшение RAM (низкие пики working set относительно выделенного).',
    0.50,
    0.50
  ),
  (
    'T_near_mem_limit',
    'RAM: близко к лимиту',
    'Порог близости working set к limit для OKD service/container.',
    0.85,
    0.85
  ),
  (
    'T_disk_target_ratio',
    'Диск: целевая заполненность после изменения',
    'После увеличения диска целевая заполненность (used/size) должна быть около этого значения.',
    0.70,
    0.70
  ),
  (
    'T_disk_low',
    'Диск: мало свободного места',
    'Порог avail/size: ниже этого значения считаем, что диск близок к заполнению.',
    0.20,
    0.20
  ),
  (
    'T_disk_low_for_down',
    'Диск: низкая заполненность (кандидат на уменьшение)',
    'Порог peak_used/size: ниже этого значения долгое время можно рассматривать уменьшение на следующий цикл/миграцию.',
    0.50,
    0.50
  ),
  (
    'T_quota_high',
    'OKD quota: близко к потолку',
    'Порог used/hard для квот namespace, когда квота близка к исчерпанию.',
    0.85,
    0.85
  ),
  (
    'T_quota_low',
    'OKD quota: заметно завышена',
    'Порог used/hard для квот namespace, когда квота долго недоиспользуется.',
    0.50,
    0.50
  ),
  (
    'T_quota_storage_low',
    'OKD storage quota: недоиспользуется',
    'Порог used/hard для storage quota, когда квота на storage долго недоиспользуется.',
    0.40,
    0.40
  ),
  (
    'T_fs_ratio',
    'Ephemeral storage: близко к лимиту',
    'Порог used/limit для ephemeral storage контейнеров.',
    0.85,
    0.85
  ),
  (
    'T_fs_low',
    'Ephemeral storage: заметно завышен',
    'Порог used/limit для кандидатов на уменьшение ephemeral storage лимитов.',
    0.50,
    0.50
  )
ON CONFLICT (code) DO NOTHING;

-- Совместимость с уже введёнными THR_*: переводим формулы на T_* (если они ещё в таком виде).
UPDATE recommendation_rule
SET formula = replace(formula, 'THR_UTIL_NEAR_LIMIT', 'T_cpu_high')
WHERE formula LIKE '%THR_UTIL_NEAR_LIMIT%';

UPDATE recommendation_rule
SET formula = replace(formula, 'THR_UTIL_TOO_LOW', 'T_quota_low')
WHERE formula LIKE '%THR_UTIL_TOO_LOW%';

UPDATE recommendation_rule
SET formula = replace(formula, 'THR_CPU_THROTTLE', 'T_throttle_rate')
WHERE formula LIKE '%THR_CPU_THROTTLE%';

UPDATE recommendation_rule
SET formula = replace(formula, 'THR_POD_RESTARTS', 'T_restarts_per_day')
WHERE formula LIKE '%THR_POD_RESTARTS%';

-- Для restarts в START_LIMITS явного T_* нет; заводим его как отдельный порог и применяем.
INSERT INTO rule_threshold (code, name, description, value, default_value)
VALUES (
  'T_restarts_per_day',
  'Рестарты контейнеров (в сутки)',
  'Порог роста рестартов контейнеров (шт/сутки), после которого это симптом проблем (OOM/краши).',
  0.50,
  0.50
)
ON CONFLICT (code) DO NOTHING;

UPDATE recommendation_rule
SET formula = replace(formula, 'THR_VM_MEM_AVAIL_LOW', 'T_vm_mem_avail_ratio_low')
WHERE formula LIKE '%THR_VM_MEM_AVAIL_LOW%';

INSERT INTO rule_threshold (code, name, description, value, default_value)
VALUES (
  'T_vm_mem_avail_ratio_low',
  'VM: мало доступной памяти (доля)',
  'Порог для VM_MEM_AVAIL/VM_MEM_TOTAL: ниже этого значения считаем, что RAM не хватает.',
  0.10,
  0.10
)
ON CONFLICT (code) DO NOTHING;

UPDATE recommendation_rule
SET formula = replace(formula, 'THR_VM_CPU_STEAL', 'T_vm_cpu_steal_high')
WHERE formula LIKE '%THR_VM_CPU_STEAL%';

INSERT INTO rule_threshold (code, name, description, value, default_value)
VALUES (
  'T_vm_cpu_steal_high',
  'VM: высокий steal time',
  'Порог VM_CPU_STEAL, после которого считаем, что VM страдает от гипервизора/переподписки.',
  0.01,
  0.01
)
ON CONFLICT (code) DO NOTHING;

