-- Сид chart_label для группировки графиков (UI «Диаграмма») и догоняющие тэги правил.
-- V49 добавляет колонку chart_label; значения ниже — как в эталонной dev-БД.
-- Пустой chart_label в UI = подпись name (см. MetricCatalogResponse).

-- --- chart_label: OKD namespace quota ----------------------------------------

UPDATE metric_catalog SET chart_label = 'CPU'
WHERE code IN ('NS_QUOTA_CPU_HARD', 'NS_QUOTA_CPU_USED') AND infra_type = 'okd';

UPDATE metric_catalog SET chart_label = 'RAM'
WHERE code IN ('NS_QUOTA_MEM_HARD', 'NS_QUOTA_MEM_USED') AND infra_type = 'okd';

UPDATE metric_catalog SET chart_label = 'Storage'
WHERE code IN ('NS_QUOTA_STOR_HARD', 'NS_QUOTA_STOR_USED') AND infra_type = 'okd';

-- --- chart_label: OKD container ----------------------------------------------

UPDATE metric_catalog SET chart_label = 'CPU'
WHERE code IN ('CPU_LIMITS', 'CPU_REQUESTS', 'CPU_USAGE') AND infra_type = 'okd_container';

UPDATE metric_catalog SET chart_label = 'CNT: CPU throttling (CFS throttled, rate[5m])'
WHERE code = 'CPU_THROTTLE' AND infra_type = 'okd_container';

UPDATE metric_catalog SET chart_label = 'RAM'
WHERE code IN ('RAM_LIMITS', 'RAM_REQUESTS', 'RAM_USAGE') AND infra_type = 'okd_container';

UPDATE metric_catalog SET chart_label = 'Storage'
WHERE code IN ('FS_LIMIT', 'FS_USAGE') AND infra_type = 'okd_container';

UPDATE metric_catalog SET chart_label = 'CNT: Container restarts (per 1d increase)'
WHERE code = 'RESTARTS' AND infra_type = 'okd_container';

-- --- chart_label: VM -----------------------------------------------------------

UPDATE metric_catalog SET chart_label = 'CPU'
WHERE code IN ('VM_CPU_CORES', 'VM_CPU_STEAL', 'VM_VCPU_COUNT') AND infra_type = 'vm';

UPDATE metric_catalog SET chart_label = 'RAM'
WHERE code IN ('VM_MEM_AVAIL', 'VM_MEM_TOTAL', 'VM_MEM_USED') AND infra_type = 'vm';

UPDATE metric_catalog SET chart_label = 'Storage'
WHERE code IN ('VM_FS_AVAIL', 'VM_FS_INODES', 'VM_FS_SIZE', 'VM_FS_USED') AND infra_type = 'vm';

UPDATE metric_catalog SET chart_label = 'VM: Disk'
WHERE code IN ('VM_DISK_BUSY', 'VM_DISK_READ_LAT', 'VM_DISK_WRITE_LAT') AND infra_type = 'vm';

UPDATE metric_catalog SET chart_label = 'VM: Swap'
WHERE code IN ('VM_SWAP_IN', 'VM_SWAP_OUT') AND infra_type = 'vm';

UPDATE metric_catalog SET chart_label = 'VM: Network'
WHERE code = 'VM_NET_ERR_DROP' AND infra_type = 'vm';

-- --- Тэг правила R-SVC-RAM-UP-02 (добавлено в V34 после backfill V30) --------

INSERT INTO recommendation_rule_tag (rule_id, tag_id)
SELECT r.id,
       (SELECT t.id FROM tag t WHERE t.code = 'container')
FROM recommendation_rule r
WHERE r.infra_type = 'okd_container'
  AND r.methodology_code = 'R-SVC-RAM-UP-02'
ON CONFLICT DO NOTHING;
