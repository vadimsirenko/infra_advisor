-- Разделение R-VM-RAM-UP-01 на два однозначных правила:
--  UP-01 — только низкий MemAvailable (без swap в условии);
--  UP-02 — только существенный swap-out (порог T_vm_swap_out_min уже в формуле).
-- Даунсайз RAM: убираем из формулы проверку swap — при активном «увеличить RAM» reduce_ram
-- всё равно отбрасывается в Java (dropContradictingSizingRecs); порог swap остаётся только в UP-02.

-- Множитель минимального роста RAM при срабатывании правила swap (гарантирует положительную Δ, если только ratio не дал прироста).
INSERT INTO rule_threshold (code, name, description, value, default_value)
VALUES (
  'K_vm_ram_swap_up_min_ratio',
  'VM: минимальный рост RAM при swap (множитель к текущей RAM)',
  'Для R-VM-RAM-UP-02: To-Be >= max(ceil(MemUsed_peak_30d / T_mem_target_ratio), RAM_current * K_vm_ram_swap_up_min_ratio). Нужен, чтобы при swap рекомендация add_ram всегда давала неотрицательную дельту в сайзинге.',
  1.05,
  1.05
)
ON CONFLICT (code) DO NOTHING;

-- Было: MemAvail ИЛИ swap. Становится: только MemAvail.
UPDATE recommendation_rule
SET
  name = 'VM: низкий MemAvailable (7d) — мало запаса RAM',
  formula = 'max_w7(VM_MEM_TOTAL) > 0 and min_w7(VM_MEM_AVAIL) < T_MEM_AVAIL_MIN_EFFECTIVE',
  description =
    'Methodology v2 R-VM-RAM-UP-01: худший MemAvailable за 7 суток ниже эффективного порога T_MEM_AVAIL_MIN_EFFECTIVE — мало свободного запаса. Swap вынесен в отдельное правило R-VM-RAM-UP-02.',
  priority = 21
WHERE infra_type = 'vm'
  AND methodology_code = 'R-VM-RAM-UP-01';

-- Новое правило: только swap (с тем же порогом, что и раньше в составном правиле).
INSERT INTO recommendation_rule (name, infra_type, result_status, formula, description, priority, enabled, methodology_code)
SELECT
  'VM: существенный swap-out (30d) — давление на RAM',
  'vm',
  'add_ram',
  'max_w7(VM_MEM_TOTAL) > 0 and max_w30(VM_SWAP_OUT) > T_vm_swap_out_min',
  'Methodology v2 R-VM-RAM-UP-02: заметный swap-out за 30 суток (выше T_vm_swap_out_min) — симптом нехватки RAM или утечки; целевой размер с минимальным приростом K_vm_ram_swap_up_min_ratio.',
  20,
  true,
  'R-VM-RAM-UP-02'
WHERE NOT EXISTS (
  SELECT 1 FROM recommendation_rule r WHERE r.methodology_code = 'R-VM-RAM-UP-02'
);

-- Те же теги, что у R-VM-RAM-UP-01 (если есть), — для нового правила.
INSERT INTO recommendation_rule_tag (rule_id, tag_id)
SELECT r_new.id, rt.tag_id
FROM recommendation_rule r_new
JOIN recommendation_rule r_old
  ON r_old.infra_type = 'vm' AND r_old.methodology_code = 'R-VM-RAM-UP-01'
JOIN recommendation_rule_tag rt ON rt.rule_id = r_old.id
WHERE r_new.methodology_code = 'R-VM-RAM-UP-02'
  AND NOT EXISTS (
    SELECT 1
    FROM recommendation_rule_tag x
    WHERE x.rule_id = r_new.id AND x.tag_id = rt.tag_id
  );

-- Даунсайз: формула без swap (сеть ошибок оставляем как guard).
UPDATE recommendation_rule
SET
  formula = 'max_w30(VM_MEM_USED) / max_w30(VM_MEM_TOTAL) < T_mem_low and max_w30(VM_NET_ERR_DROP) == 0',
  description =
    'Methodology v2 R-VM-RAM-DOWN-01: низкий пик использования памяти за 30 суток. Условие swap убрано: при swap сработает R-VM-RAM-UP-02 (add_ram), а reduce_ram для той же оси отбрасывается движком в пользу увеличения.'
WHERE infra_type = 'vm'
  AND methodology_code = 'R-VM-RAM-DOWN-01';
