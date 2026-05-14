-- Подпись группы графиков на карточке ресурса (UI «Диаграмма»). Пусто в БД = как name.
ALTER TABLE metric_catalog
  ADD COLUMN chart_label VARCHAR(512);
