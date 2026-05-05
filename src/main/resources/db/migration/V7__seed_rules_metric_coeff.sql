-- Сиды правил рекомендаций и коэффициенты metric_coeff для байтовых метрик.
-- Требует строки metric_catalog из V6.

-- --- recommendation_rule: формулы ссылаются на коды из metric_catalog (§3.4 SPEC + Methodology §8) ---
INSERT INTO recommendation_rule (name, infra_type, result_status, formula, description, priority, enabled) VALUES
('OKD: высокая утилизация CPU / лимит', 'okd_container', 'add_cpu', 'CPU_LIMITS > 0 and CPU_USAGE / CPU_LIMITS > 0.85', 'Methodology R-SVC-01: близко к лимиту CPU', 10, true),
('OKD: высокая утилизация RAM / лимит', 'okd_container', 'add_ram', 'RAM_LIMITS > 0 and RAM_USAGE / RAM_LIMITS > 0.85', 'Methodology R-K8S-03', 20, true),
('OKD: низкое потребление CPU и RAM', 'okd_container', 'reduce_cpu', 'CPU_LIMITS > 0 and RAM_LIMITS > 0 and CPU_USAGE / CPU_LIMITS < 0.20 and RAM_USAGE / RAM_LIMITS < 0.20', 'Methodology R-K8S-05 / R-K8S-06 (кандидат на снижение)', 30, true),
('OKD: throttling CPU', 'okd_container', 'add_cpu', 'CPU_THROTTLE > 0.1', 'Methodology R-K8S-02: признак throttling CFS', 15, true),
('OKD: рестарты подов', 'okd_container', 'add_ram', 'RESTARTS > 0.5', 'Methodology R-K8S-04: рост restarts; проверить OOM/приложение', 25, true),
('VM: низкий MemAvailable относительно total', 'vm', 'add_ram', 'VM_MEM_TOTAL > 0 and VM_MEM_AVAIL / VM_MEM_TOTAL < 0.10', 'Methodology R-VM-01: мало свободной памяти', 20, true),
('VM: подозрение на swap', 'vm', 'add_ram', 'VM_SWAP_OUT > 0', 'Methodology R-VM-02: pswpout > 0', 18, true),
('VM: steal time', 'vm', 'add_cpu', 'VM_CPU_STEAL > 0.01', 'Methodology R-VM-03: virtualization steal', 22, true);

-- Значения metric_catalog.metric_coeff (делитель для байтовых метрик в UI и формулах).
-- После INSERT каталога у строк по умолчанию metric_coeff = 1; ниже — осмысленные величины (МиБ).
UPDATE metric_catalog SET metric_coeff = 1048576 WHERE code = 'RAM_USAGE' AND infra_type = 'okd_container';
UPDATE metric_catalog SET metric_coeff = 1048576 WHERE code = 'RAM_REQUESTS' AND infra_type = 'okd_container';
UPDATE metric_catalog SET metric_coeff = 1048576 WHERE code = 'RAM_LIMITS' AND infra_type = 'okd_container';
UPDATE metric_catalog SET metric_coeff = 1048576 WHERE code = 'NS_QUOTA_MEM_USED' AND infra_type = 'okd';
UPDATE metric_catalog SET metric_coeff = 1048576 WHERE code = 'NS_QUOTA_MEM_HARD' AND infra_type = 'okd';
UPDATE metric_catalog SET metric_coeff = 1048576 WHERE code = 'VM_MEM_TOTAL' AND infra_type = 'vm';
UPDATE metric_catalog SET metric_coeff = 1048576 WHERE code = 'VM_MEM_AVAIL' AND infra_type = 'vm';
