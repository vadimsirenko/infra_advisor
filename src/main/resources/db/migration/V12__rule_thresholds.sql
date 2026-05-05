-- Пороги для правил рекомендаций.
-- Цель: чтобы пороги можно было менять через UI без правки формул и перезалива миграций.

CREATE TABLE IF NOT EXISTS rule_threshold (
  code VARCHAR(128) PRIMARY KEY,
  name VARCHAR(255) NOT NULL,
  description TEXT,
  value DOUBLE PRECISION NOT NULL,
  default_value DOUBLE PRECISION NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Дефолты из методологии (METHODOLOGY.md / METHODOLOGY.v2.md).
INSERT INTO rule_threshold (code, name, description, value, default_value)
VALUES
  (
    'THR_UTIL_NEAR_LIMIT',
    'Близко к лимиту (утилизация)',
    'Порог, после которого считаем, что ресурс близок к лимиту (например CPU_USAGE/CPU_LIMITS).',
    0.85,
    0.85
  ),
  (
    'THR_UTIL_TOO_LOW',
    'Сильно ниже лимита (утилизация)',
    'Порог, ниже которого считаем, что лимиты сильно завышены (например CPU_USAGE/CPU_LIMITS).',
    0.20,
    0.20
  ),
  (
    'THR_CPU_THROTTLE',
    'CPU throttling',
    'Порог доли throttling (CPU_THROTTLE), после которого рекомендуем добавить CPU.',
    0.10,
    0.10
  ),
  (
    'THR_POD_RESTARTS',
    'Рестарты подов',
    'Порог частоты рестартов (RESTARTS), после которого считаем ситуацию проблемной.',
    0.50,
    0.50
  ),
  (
    'THR_VM_MEM_AVAIL_LOW',
    'VM: мало доступной памяти',
    'Порог для VM_MEM_AVAIL/VM_MEM_TOTAL: ниже этого значения рекомендуем увеличить RAM.',
    0.10,
    0.10
  ),
  (
    'THR_VM_CPU_STEAL',
    'VM: высокий steal time',
    'Порог VM_CPU_STEAL, после которого считаем, что VM страдает от гипервизора/переподписки.',
    0.01,
    0.01
  )
ON CONFLICT (code) DO NOTHING;

-- Подмена "зашитых" чисел в seed-правилах на имена порогов.
-- Важно: обновляем только те формулы, которые совпадают с исходными строками (чтобы не ломать кастомные правки).

UPDATE recommendation_rule
SET formula = 'CPU_LIMITS > 0 and CPU_USAGE / CPU_LIMITS > THR_UTIL_NEAR_LIMIT'
WHERE formula = 'CPU_LIMITS > 0 and CPU_USAGE / CPU_LIMITS > 0.85';

UPDATE recommendation_rule
SET formula = 'RAM_LIMITS > 0 and RAM_USAGE / RAM_LIMITS > THR_UTIL_NEAR_LIMIT'
WHERE formula = 'RAM_LIMITS > 0 and RAM_USAGE / RAM_LIMITS > 0.85';

UPDATE recommendation_rule
SET formula = 'CPU_LIMITS > 0 and RAM_LIMITS > 0 and CPU_USAGE / CPU_LIMITS < THR_UTIL_TOO_LOW and RAM_USAGE / RAM_LIMITS < THR_UTIL_TOO_LOW'
WHERE formula = 'CPU_LIMITS > 0 and RAM_LIMITS > 0 and CPU_USAGE / CPU_LIMITS < 0.20 and RAM_USAGE / RAM_LIMITS < 0.20';

UPDATE recommendation_rule
SET formula = 'CPU_THROTTLE > THR_CPU_THROTTLE'
WHERE formula = 'CPU_THROTTLE > 0.1';

UPDATE recommendation_rule
SET formula = 'RESTARTS > THR_POD_RESTARTS'
WHERE formula = 'RESTARTS > 0.5';

UPDATE recommendation_rule
SET formula = 'VM_MEM_TOTAL > 0 and VM_MEM_AVAIL / VM_MEM_TOTAL < THR_VM_MEM_AVAIL_LOW'
WHERE formula = 'VM_MEM_TOTAL > 0 and VM_MEM_AVAIL / VM_MEM_TOTAL < 0.10';

UPDATE recommendation_rule
SET formula = 'VM_CPU_STEAL > THR_VM_CPU_STEAL'
WHERE formula = 'VM_CPU_STEAL > 0.01';

UPDATE recommendation_rule
SET formula = 'NS_QUOTA_CPU_HARD > 0 and NS_QUOTA_CPU_USED / NS_QUOTA_CPU_HARD > THR_UTIL_NEAR_LIMIT'
WHERE formula = 'NS_QUOTA_CPU_HARD > 0 and NS_QUOTA_CPU_USED / NS_QUOTA_CPU_HARD > 0.85';

UPDATE recommendation_rule
SET formula = 'NS_QUOTA_MEM_HARD > 0 and NS_QUOTA_MEM_USED / NS_QUOTA_MEM_HARD > THR_UTIL_NEAR_LIMIT'
WHERE formula = 'NS_QUOTA_MEM_HARD > 0 and NS_QUOTA_MEM_USED / NS_QUOTA_MEM_HARD > 0.85';

UPDATE recommendation_rule
SET formula = 'NS_QUOTA_CPU_HARD > 0 and NS_QUOTA_CPU_USED / NS_QUOTA_CPU_HARD < THR_UTIL_TOO_LOW'
WHERE formula = 'NS_QUOTA_CPU_HARD > 0 and NS_QUOTA_CPU_USED / NS_QUOTA_CPU_HARD < 0.20';

UPDATE recommendation_rule
SET formula = 'NS_QUOTA_MEM_HARD > 0 and NS_QUOTA_MEM_USED / NS_QUOTA_MEM_HARD < THR_UTIL_TOO_LOW'
WHERE formula = 'NS_QUOTA_MEM_HARD > 0 and NS_QUOTA_MEM_USED / NS_QUOTA_MEM_HARD < 0.20';

