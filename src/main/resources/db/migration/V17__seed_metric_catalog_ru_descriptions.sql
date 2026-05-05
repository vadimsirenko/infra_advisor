-- Заполняем description у метрик понятным русским текстом.
-- Принцип: НЕ перезатираем то, что уже заполнено вручную (обновляем только NULL/пустое).

UPDATE metric_catalog SET description = 'Сколько CPU контейнер реально использует сейчас/в пиках. Единица — ядра (например 0.5 = половина ядра).'
WHERE infra_type = 'okd_container' AND code = 'CPU_USAGE' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Какой максимум CPU контейнеру разрешено использовать (лимит). Если лимит низкий, контейнер может «упираться» и тормозить.'
WHERE infra_type = 'okd_container' AND code = 'CPU_LIMITS' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Признак, что контейнеру не дают CPU из‑за лимита (throttling). Чем больше — тем чаще контейнер «упирается» в CPU limit.'
WHERE infra_type = 'okd_container' AND code = 'CPU_THROTTLE' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Сколько памяти контейнер реально держит «в работе» (working set). Это главный ориентир для memory limit.'
WHERE infra_type = 'okd_container' AND code = 'RAM_USAGE' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Какой максимум памяти контейнеру разрешён (memory limit). При превышении обычно ловим OOM/перезапуски.'
WHERE infra_type = 'okd_container' AND code = 'RAM_LIMITS' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Запрошенный CPU (requests.cpu). Это гарантия планировщика: сколько CPU контейнеру обещают при размещении.'
WHERE infra_type = 'okd_container' AND code = 'CPU_REQUESTS' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Запрошенная память (requests.memory). Это гарантия планировщика: сколько памяти контейнеру обещают при размещении.'
WHERE infra_type = 'okd_container' AND code = 'RAM_REQUESTS' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Рост рестартов контейнеров. Это симптом проблем (OOM/ошибки приложения), а не прямой ответ «нужно больше ресурсов» — сначала расследование.'
WHERE infra_type = 'okd_container' AND code = 'RESTARTS' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Сколько места занято временными файлами/логами внутри контейнеров (ephemeral storage). Если растёт — можно упереться в лимит.'
WHERE infra_type = 'okd_container' AND code = 'FS_USAGE' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Какой максимум места для временных файлов/логов разрешён (ephemeral storage limit), если лимит задан.'
WHERE infra_type = 'okd_container' AND code = 'FS_LIMIT' AND (description IS NULL OR btrim(description) = '');

-- OKD namespace quotas
UPDATE metric_catalog SET description = 'Сколько CPU квоты в namespace уже занято (used).'
WHERE infra_type = 'okd' AND code = 'NS_QUOTA_CPU_USED' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Верхняя граница CPU квоты в namespace (hard).'
WHERE infra_type = 'okd' AND code = 'NS_QUOTA_CPU_HARD' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Сколько памяти квоты в namespace уже занято (used).'
WHERE infra_type = 'okd' AND code = 'NS_QUOTA_MEM_USED' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Верхняя граница памяти квоты в namespace (hard).'
WHERE infra_type = 'okd' AND code = 'NS_QUOTA_MEM_HARD' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Сколько storage квоты в namespace уже занято (used).'
WHERE infra_type = 'okd' AND code = 'NS_QUOTA_STOR_USED' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Верхняя граница storage квоты в namespace (hard).'
WHERE infra_type = 'okd' AND code = 'NS_QUOTA_STOR_HARD' AND (description IS NULL OR btrim(description) = '');

-- VM
UPDATE metric_catalog SET description = 'Сколько CPU VM реально использует (в ядрах). Если значение часто близко к количеству vCPU — CPU может не хватать.'
WHERE infra_type = 'vm' AND code = 'VM_CPU_CORES' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Load average за 5 минут. Грубо: сколько задач «ждут CPU». Обычно смотрят load/vCPU.'
WHERE infra_type = 'vm' AND code = 'VM_LOAD5' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Steal time: VM хотела CPU, но гипервизор не дал. Если steal заметный — проблема может быть в хосте/переподписке, а не в размерах VM.'
WHERE infra_type = 'vm' AND code = 'VM_CPU_STEAL' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Сколько RAM выделено VM всего.'
WHERE infra_type = 'vm' AND code = 'VM_MEM_TOTAL' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Свободная/доступная память (MemAvailable). Если она часто маленькая или падает до нуля — RAM не хватает.'
WHERE infra_type = 'vm' AND code = 'VM_MEM_AVAIL' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Использованная память (примерно): MemTotal - MemAvailable. Удобно смотреть пики за период.'
WHERE infra_type = 'vm' AND code = 'VM_MEM_USED' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Swap out: система начинает выталкивать память на диск (swap). Это почти всегда симптом нехватки RAM или утечки.'
WHERE infra_type = 'vm' AND code = 'VM_SWAP_OUT' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Swap in: система читает страницы памяти обратно из swap. Если есть swap in/out — производительность обычно падает.'
WHERE infra_type = 'vm' AND code = 'VM_SWAP_IN' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Размер файловой системы (/) в байтах.'
WHERE infra_type = 'vm' AND code = 'VM_FS_SIZE' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Свободное место на файловой системе (/) в байтах. Если мало — скоро может закончиться место.'
WHERE infra_type = 'vm' AND code = 'VM_FS_AVAIL' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Занятое место на файловой системе (/) в байтах.'
WHERE infra_type = 'vm' AND code = 'VM_FS_USED' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Свободные inode на файловой системе (/). Если inode заканчиваются, место может быть, но новые файлы не создаются.'
WHERE infra_type = 'vm' AND code = 'VM_FS_INODES' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Насколько диск занят операциями ввода‑вывода (I/O busy). Если постоянно высокий — диск может быть узким местом.'
WHERE infra_type = 'vm' AND code = 'VM_DISK_BUSY' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Средняя задержка чтения с диска (latency). Рост latency часто означает проблемы со сториджем.'
WHERE infra_type = 'vm' AND code = 'VM_DISK_READ_LAT' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Средняя задержка записи на диск (latency). Рост latency часто означает проблемы со сториджем.'
WHERE infra_type = 'vm' AND code = 'VM_DISK_WRITE_LAT' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Ошибки и дропы сети (суммарно по интерфейсам, кроме lo). Если растёт — может искажать выводы про CPU/RAM.'
WHERE infra_type = 'vm' AND code = 'VM_NET_ERR_DROP' AND (description IS NULL OR btrim(description) = '');

UPDATE metric_catalog SET description = 'Количество vCPU у VM (инвентарная метрика). Используется для нормализации CPU и load.'
WHERE infra_type = 'vm' AND code = 'VM_VCPU_COUNT' AND (description IS NULL OR btrim(description) = '');

