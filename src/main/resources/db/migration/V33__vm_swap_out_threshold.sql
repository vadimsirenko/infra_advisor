-- Порог для VM_SWAP_OUT, чтобы правило RAM не реагировало на «шум».
-- Идея: swap-out бывает кратковременным и маленьким, это не всегда повод рекомендовать увеличение RAM.

INSERT INTO rule_threshold (code, name, description, value, default_value)
VALUES
(
  'T_vm_swap_out_min',
  'VM: swap-out — минимальный порог',
  'Минимальный порог для max_w30(VM_SWAP_OUT). Если значение ниже порога — считаем, что swap-out несущественный и не триггерим правило увеличения RAM только из-за swap.',
  1.0,
  1.0
)
ON CONFLICT (code) DO NOTHING;

-- R-VM-RAM-UP-01: теперь swap учитываем только если он больше порога.
UPDATE recommendation_rule
SET formula =
  'max_w7(VM_MEM_TOTAL) > 0 and (min_w7(VM_MEM_AVAIL) < T_MEM_AVAIL_MIN_EFFECTIVE or max_w30(VM_SWAP_OUT) > T_vm_swap_out_min)'
WHERE name = 'VM: RAM мало (7d min) или swap';

