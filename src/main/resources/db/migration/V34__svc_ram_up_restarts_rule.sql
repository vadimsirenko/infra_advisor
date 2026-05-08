-- OKD service/container: отдельное правило "рестарты → увеличить RAM" с числовым To-Be/Δ.
-- Причина: рестарты (OOM/краши) могут давать рекомендацию add_ram, но базовая формула R-SVC-RAM-UP-01
-- (по working_set/limit) не меняет sizing, если пики памяти низкие. Выносим рестарты в отдельное правило
-- с методологическим кодом, который учитывается в rightsizing.

-- 1) Новый порог: "сколько рестартов в сутки считаем симптомом нехватки памяти"
INSERT INTO rule_threshold (code, name, description, value, default_value)
VALUES (
  'T_restarts_mem_per_day',
  'OKD service: рестарты как симптом RAM (в сутки)',
  'Порог max_w7(RESTARTS) (шт/сутки), после которого считаем, что рестарты — устойчивый симптом проблем (часто OOMKilled) и нужен запас по памяти.',
  0.50,
  0.50
)
ON CONFLICT (code) DO NOTHING;

-- 2) Порог-множитель: насколько увеличиваем текущий memory limit при рестартах, если пики RAM не "ведут" расчёт.
INSERT INTO rule_threshold (code, name, description, value, default_value)
VALUES (
  'K_ram_restart_step',
  'OKD service: шаг увеличения RAM при рестартах (множитель)',
  'Множитель к текущему memory limit при рестартах: To-Be >= RAM_LIMITS * K_ram_restart_step. Нужен, чтобы рекомендация имела числовую Δ даже при низком working_set.',
  1.25,
  1.25
)
ON CONFLICT (code) DO NOTHING;

-- 3) R-SVC-RAM-UP-01: оставляем только близость working_set к лимиту (без рестартов),
--    чтобы не смешивать "нагрузку" и "симптом рестартов" в одном правиле.
UPDATE recommendation_rule
SET
  formula = 'RAM_LIMITS > 0 and max_w30(RAM_USAGE) / max_w30(RAM_LIMITS) > T_near_mem_limit',
  description = 'Methodology v2 R-SVC-RAM-UP-01: высокий пик working set к memory limit за 30 суток (суточная модель).'
WHERE infra_type = 'okd_container'
  AND methodology_code = 'R-SVC-RAM-UP-01';

-- 4) Новое правило: R-SVC-RAM-UP-02 (рестарты).
INSERT INTO recommendation_rule (name, infra_type, result_status, formula, description, priority, enabled, methodology_code)
SELECT
  'OKD: рост рестартов контейнера (симптом RAM)',
  'okd_container',
  'add_ram',
  'RAM_LIMITS > 0 and (K_ram_restart_step >= 1) and max_w7(RESTARTS) > T_restarts_mem_per_day',
  'Methodology v2 R-SVC-RAM-UP-02: устойчивые рестарты (часто OOMKilled/краши) — даём запас по memory limit даже если working_set не близок к лимиту.',
  21,
  true,
  'R-SVC-RAM-UP-02'
WHERE NOT EXISTS (
  SELECT 1 FROM recommendation_rule r
  WHERE r.infra_type = 'okd_container' AND r.methodology_code = 'R-SVC-RAM-UP-02'
);

