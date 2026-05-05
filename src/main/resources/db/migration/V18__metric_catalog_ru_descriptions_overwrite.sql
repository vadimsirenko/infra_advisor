-- Перезапись description у метрик «человеческим» текстом без ссылок на параграфы.
-- V17 обновляла только NULL/пустые строки; после V6/V11 в БД уже лежали тексты вида «Methodology §…»,
-- поэтому они не менялись. Здесь обновляем по коду безусловно (кроме случаев, когда решите править каталог вручную — тогда правьте уже эту миграцию не задним числом, а новой V19+).

-- OKD container
UPDATE metric_catalog SET description = 'Сколько CPU контейнер реально использует сейчас/в пиках. Единица — ядра (например 0.5 = половина ядра).'
WHERE infra_type = 'okd_container' AND code = 'CPU_USAGE';

UPDATE metric_catalog SET description = 'Какой максимум CPU контейнеру разрешено использовать (лимит). Если лимит низкий, контейнер может «упираться» и тормозить.'
WHERE infra_type = 'okd_container' AND code = 'CPU_LIMITS';

UPDATE metric_catalog SET description = 'Признак, что контейнеру не дают CPU из‑за лимита (throttling). Чем больше — тем чаще контейнер «упирается» в CPU limit.'
WHERE infra_type = 'okd_container' AND code = 'CPU_THROTTLE';

UPDATE metric_catalog SET description = 'Сколько памяти контейнер реально держит «в работе» (working set). Это главный ориентир для memory limit.'
WHERE infra_type = 'okd_container' AND code = 'RAM_USAGE';

UPDATE metric_catalog SET description = 'Какой максимум памяти контейнеру разрешён (memory limit). При превышении обычно ловим OOM/перезапуски.'
WHERE infra_type = 'okd_container' AND code = 'RAM_LIMITS';

UPDATE metric_catalog SET description = 'Запрошенный CPU (requests.cpu). Это гарантия планировщика: сколько CPU контейнеру обещают при размещении.'
WHERE infra_type = 'okd_container' AND code = 'CPU_REQUESTS';

UPDATE metric_catalog SET description = 'Запрошенная память (requests.memory). Это гарантия планировщика: сколько памяти контейнеру обещают при размещении.'
WHERE infra_type = 'okd_container' AND code = 'RAM_REQUESTS';

UPDATE metric_catalog SET description = 'Рост рестартов контейнеров. Это симптом проблем (OOM/ошибки приложения), а не прямой ответ «нужно больше ресурсов» — сначала расследование.'
WHERE infra_type = 'okd_container' AND code = 'RESTARTS';

UPDATE metric_catalog SET description = 'Сколько места занято временными файлами/логами внутри контейнеров (ephemeral storage). Если растёт — можно упереться в лимит.'
WHERE infra_type = 'okd_container' AND code = 'FS_USAGE';

UPDATE metric_catalog SET description = 'Какой максимум места для временных файлов/логов разрешён (ephemeral storage limit), если лимит задан.'
WHERE infra_type = 'okd_container' AND code = 'FS_LIMIT';

-- OKD (namespace / служебное)
UPDATE metric_catalog SET description = 'Служебный запрос к Prometheus: список контейнеров в namespace (поды и имена контейнеров). Нужен, чтобы обновить учёт и реплики; в дневные метрики как отдельное значение обычно не складывается.'
WHERE infra_type = 'okd' AND code = 'FIND_CONTAINERS';

-- OKD namespace quotas
UPDATE metric_catalog SET description = 'Сколько CPU квоты в namespace уже занято (used).'
WHERE infra_type = 'okd' AND code = 'NS_QUOTA_CPU_USED';

UPDATE metric_catalog SET description = 'Верхняя граница CPU квоты в namespace (hard).'
WHERE infra_type = 'okd' AND code = 'NS_QUOTA_CPU_HARD';

UPDATE metric_catalog SET description = 'Сколько памяти квоты в namespace уже занято (used).'
WHERE infra_type = 'okd' AND code = 'NS_QUOTA_MEM_USED';

UPDATE metric_catalog SET description = 'Верхняя граница памяти квоты в namespace (hard).'
WHERE infra_type = 'okd' AND code = 'NS_QUOTA_MEM_HARD';

UPDATE metric_catalog SET description = 'Сколько storage квоты в namespace уже занято по PVC (requests.storage, used).'
WHERE infra_type = 'okd' AND code = 'NS_QUOTA_STOR_USED';

UPDATE metric_catalog SET description = 'Верхняя граница storage квоты в namespace (requests.storage, hard).'
WHERE infra_type = 'okd' AND code = 'NS_QUOTA_STOR_HARD';

-- VM
UPDATE metric_catalog SET description = 'Сколько CPU VM реально использует (в ядрах). Если значение часто близко к количеству vCPU — CPU может не хватать.'
WHERE infra_type = 'vm' AND code = 'VM_CPU_CORES';

UPDATE metric_catalog SET description = 'Load average за 5 минут. Грубо: сколько задач «ждут CPU». Обычно смотрят load/vCPU.'
WHERE infra_type = 'vm' AND code = 'VM_LOAD5';

UPDATE metric_catalog SET description = 'Steal time: VM хотела CPU, но гипервизор не дал. Если steal заметный — проблема может быть в хосте/переподписке, а не в размерах VM.'
WHERE infra_type = 'vm' AND code = 'VM_CPU_STEAL';

UPDATE metric_catalog SET description = 'Сколько RAM выделено VM всего.'
WHERE infra_type = 'vm' AND code = 'VM_MEM_TOTAL';

UPDATE metric_catalog SET description = 'Свободная/доступная память (MemAvailable). Если она часто маленькая или падает до нуля — RAM не хватает.'
WHERE infra_type = 'vm' AND code = 'VM_MEM_AVAIL';

UPDATE metric_catalog SET description = 'Использованная память (примерно): MemTotal − MemAvailable. Удобно смотреть пики за период; для правил rightsizing по RAM.'
WHERE infra_type = 'vm' AND code = 'VM_MEM_USED';

UPDATE metric_catalog SET description = 'Swap out: система начинает выталкивать память на диск (swap). Это почти всегда симптом нехватки RAM или утечки.'
WHERE infra_type = 'vm' AND code = 'VM_SWAP_OUT';

UPDATE metric_catalog SET description = 'Swap in: страницы возвращаются из swap в RAM. Если есть заметный swap in/out — производительность обычно падает.'
WHERE infra_type = 'vm' AND code = 'VM_SWAP_IN';

UPDATE metric_catalog SET description = 'Размер корневой файловой системы (/) в байтах. Нужна вместе со свободным местом, чтобы оценить заполненность.'
WHERE infra_type = 'vm' AND code = 'VM_FS_SIZE';

UPDATE metric_catalog SET description = 'Свободное место на файловой системе (/) в байтах. Если мало — скоро может закончиться место.'
WHERE infra_type = 'vm' AND code = 'VM_FS_AVAIL';

UPDATE metric_catalog SET description = 'Занятое место на корневой ФС в байтах: размер минус свободно. Удобно для пиков заполненности и правил по диску.'
WHERE infra_type = 'vm' AND code = 'VM_FS_USED';

UPDATE metric_catalog SET description = 'Свободные inode на файловой системе (/). Если inode заканчиваются, место может быть, но новые файлы не создаются.'
WHERE infra_type = 'vm' AND code = 'VM_FS_INODES';

UPDATE metric_catalog SET description = 'Насколько диск занят операциями ввода‑вывода (I/O busy). Если постоянно высокий — диск может быть узким местом.'
WHERE infra_type = 'vm' AND code = 'VM_DISK_BUSY';

UPDATE metric_catalog SET description = 'Средняя задержка чтения с диска (по всем устройствам суммарно). Рост часто означает проблемы со сториджем.'
WHERE infra_type = 'vm' AND code = 'VM_DISK_READ_LAT';

UPDATE metric_catalog SET description = 'Средняя задержка записи на диск (по всем устройствам суммарно). Рост часто означает проблемы со сториджем.'
WHERE infra_type = 'vm' AND code = 'VM_DISK_WRITE_LAT';

UPDATE metric_catalog SET description = 'Ошибки и дропы сети (суммарно по интерфейсам, кроме lo). Если растёт — может искажать выводы про CPU/RAM.'
WHERE infra_type = 'vm' AND code = 'VM_NET_ERR_DROP';

UPDATE metric_catalog SET description = 'Количество vCPU у VM (как видит ОС). Используется, чтобы сравнивать загрузку CPU и load average с числом ядер.'
WHERE infra_type = 'vm' AND code = 'VM_VCPU_COUNT';

-- Keycloak (если включены в каталоге)
UPDATE metric_catalog SET description = 'Сколько раз пользователи успешно вошли в realm (событие LOGIN в Keycloak).'
WHERE infra_type = 'keycloak' AND code = 'KC_LOGIN';

UPDATE metric_catalog SET description = 'Сколько раз пользователи вышли из realm (событие LOGOUT).'
WHERE infra_type = 'keycloak' AND code = 'KC_LOGOUT';

UPDATE metric_catalog SET description = 'Сколько было неудачных попыток входа (LOGIN_ERROR): пароль, блокировка, интеграции и т.п.'
WHERE infra_type = 'keycloak' AND code = 'KC_LOGIN_ERROR';
