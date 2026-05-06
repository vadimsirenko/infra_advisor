-- Правила рекомендаций для OKD namespace (квоты ResourceQuota).
--
-- Методология: docs/METHODOLOGY/METHODOLOGY.v2.md (§7.2 реестр namespace, §8 правила; исторические коды R‑K8S‑01 / R‑NS‑* в тексте INSERT).
-- Смысл: это не "usage контейнеров", а доля used/hard в квоте namespace.

INSERT INTO recommendation_rule (name, infra_type, result_status, formula, description, priority, enabled) VALUES
(
  'OKD namespace: квота CPU близко к потолку',
  'okd',
  'add_cpu',
  'NS_QUOTA_CPU_HARD > 0 and NS_QUOTA_CPU_USED / NS_QUOTA_CPU_HARD > 0.85',
  'Methodology R‑K8S‑01: квота CPU почти исчерпана (used/hard > 0.85). Поднимите hard или уменьшите суммарные limits/requests в namespace.',
  12,
  true
),
(
  'OKD namespace: квота RAM близко к потолку',
  'okd',
  'add_ram',
  'NS_QUOTA_MEM_HARD > 0 and NS_QUOTA_MEM_USED / NS_QUOTA_MEM_HARD > 0.85',
  'Methodology R‑K8S‑01: квота памяти почти исчерпана (used/hard > 0.85). Поднимите hard или уменьшите суммарные limits/requests в namespace.',
  13,
  true
),
(
  'OKD namespace: квота CPU сильно завышена',
  'okd',
  'reduce_cpu',
  'NS_QUOTA_CPU_HARD > 0 and NS_QUOTA_CPU_USED / NS_QUOTA_CPU_HARD < 0.20',
  'Methodology R‑NS‑01: квота CPU долго почти не используется (used/hard < 0.20). Можно рассмотреть снижение hard при согласовании.',
  80,
  true
),
(
  'OKD namespace: квота RAM сильно завышена',
  'okd',
  'reduce_ram',
  'NS_QUOTA_MEM_HARD > 0 and NS_QUOTA_MEM_USED / NS_QUOTA_MEM_HARD < 0.20',
  'Methodology R‑NS‑02: квота памяти долго почти не используется (used/hard < 0.20). Можно рассмотреть снижение hard при согласовании.',
  81,
  true
);

