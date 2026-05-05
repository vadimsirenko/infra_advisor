-- Перевод seed-правил на методологию v2:
-- - используем оконные функции max_w30/min_w7/... (по суткам)
-- - используем пороги T_* из START_LIMITS.md (редактируются в UI)

-- OKD containers: near limit (CPU/RAM) — пики за 30 суток.
UPDATE recommendation_rule
SET formula = 'CPU_LIMITS > 0 and max_w30(CPU_USAGE) / max_w30(CPU_LIMITS) > T_cpu_high'
WHERE name = 'OKD: высокая утилизация CPU / лимит';

UPDATE recommendation_rule
SET formula = 'RAM_LIMITS > 0 and max_w30(RAM_USAGE) / max_w30(RAM_LIMITS) > T_near_mem_limit'
WHERE name = 'OKD: высокая утилизация RAM / лимит';

-- OKD containers: downsize candidate — низкие пики CPU и RAM за 30 суток.
UPDATE recommendation_rule
SET formula =
  'CPU_LIMITS > 0 and RAM_LIMITS > 0'
  || ' and max_w30(CPU_USAGE) / max_w30(CPU_LIMITS) < T_cpu_low'
  || ' and max_w30(RAM_USAGE) / max_w30(RAM_LIMITS) < T_mem_low'
WHERE name = 'OKD: низкое потребление CPU и RAM';

-- OKD containers: throttling / restarts — берём худшее/макс за 30/7 суток.
UPDATE recommendation_rule
SET formula = 'max_w30(CPU_THROTTLE) > T_throttle_rate'
WHERE name = 'OKD: throttling CPU';

UPDATE recommendation_rule
SET formula = 'max_w7(RESTARTS) > T_restarts_per_day'
WHERE name = 'OKD: рестарты подов';

-- VM: MemAvailable ratio low — худший запас за 7 суток.
UPDATE recommendation_rule
SET formula = 'max_w7(VM_MEM_TOTAL) > 0 and min_w7(VM_MEM_AVAIL) / max_w7(VM_MEM_TOTAL) < T_vm_mem_avail_ratio_low'
WHERE name = 'VM: низкий MemAvailable относительно total';

-- VM: steal time — максимум за 30 суток.
UPDATE recommendation_rule
SET formula = 'max_w30(VM_CPU_STEAL) > T_vm_cpu_steal_high'
WHERE name = 'VM: steal time';

-- OKD namespace quota правила из V10: используем пики за 30 суток.
UPDATE recommendation_rule
SET formula = 'NS_QUOTA_CPU_HARD > 0 and max_w30(NS_QUOTA_CPU_USED) / max_w30(NS_QUOTA_CPU_HARD) > T_quota_high'
WHERE name = 'OKD namespace: квота CPU близко к потолку';

UPDATE recommendation_rule
SET formula = 'NS_QUOTA_MEM_HARD > 0 and max_w30(NS_QUOTA_MEM_USED) / max_w30(NS_QUOTA_MEM_HARD) > T_quota_high'
WHERE name = 'OKD namespace: квота RAM близко к потолку';

UPDATE recommendation_rule
SET formula = 'NS_QUOTA_CPU_HARD > 0 and max_w30(NS_QUOTA_CPU_USED) / max_w30(NS_QUOTA_CPU_HARD) < T_quota_low'
WHERE name = 'OKD namespace: квота CPU сильно завышена';

UPDATE recommendation_rule
SET formula = 'NS_QUOTA_MEM_HARD > 0 and max_w30(NS_QUOTA_MEM_USED) / max_w30(NS_QUOTA_MEM_HARD) < T_quota_low'
WHERE name = 'OKD namespace: квота RAM сильно завышена';

