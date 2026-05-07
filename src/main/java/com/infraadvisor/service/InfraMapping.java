package com.infraadvisor.service;

import java.util.Locale;
import java.util.Map;

public final class InfraMapping {

    private static final Map<String, String> INFRA_TO_HANDLER =
            Map.of(
                    "okd", "prometheus",
                    "okd_container", "prometheus",
                    "vm", "prometheus",
                    "docker", "prometheus",
                    "keycloak", "keycloak");

    /** Где применяется фильтр {@code metric_catalog.infra_type} при выборе строк каталога. */
    public enum MetricCatalogTarget {
        /** Сбор по {@code service_id} и {@code container_collect_config}. */
        SERVICE,
        /** Сбор по {@code okd_id} / {@code okd_collect_config}, без pod-сервиса. */
        OKD_CLUSTER,
        /** Сбор по {@code virtual_machine_id}. */
        VIRTUAL_MACHINE
    }

    private InfraMapping() {}

    public static String handlerForInfra(String infraType) {
        if (infraType == null || infraType.isBlank()) {
            return "prometheus";
        }
        return INFRA_TO_HANDLER.getOrDefault(infraType, "prometheus");
    }

    /**
     * Тип {@code okd_container} в каталоге относится к pod/контейнеру и привязке контейнера к OKD.
     * Если сервиса нет ({@code serviceId == null}) или нет строки {@code okd_pod} — для выборки
     * метрик используется тип {@code docker}. Для контекста только OKD-кластера — то же; для ВМ
     * при запросе {@code okd_container} подставляется {@code vm}.
     */
    public static String resolveCatalogInfraType(
            String requested,
            Integer serviceId,
            boolean serviceLinkedToOkdPod,
            MetricCatalogTarget target) {
        String def =
                switch (target) {
                    // Для контейнера вне OKD (нет okd_pod) считаем, что это docker-контейнер.
                    case SERVICE -> serviceLinkedToOkdPod ? "okd_container" : "docker";
                    case OKD_CLUSTER -> "okd";
                    case VIRTUAL_MACHINE -> "vm";
                };
        // В БД infra_type в нижнем регистре; иначе «OKD»/«VM» в query дают пустой список, а в UI все метрики без cc.*
        String r =
                requested == null || requested.isBlank()
                        ? def
                        : requested.trim().toLowerCase(Locale.ROOT);
        if (!"okd_container".equals(r)) {
            return r;
        }
        return switch (target) {
            case SERVICE ->
                    serviceId != null && serviceLinkedToOkdPod ? "okd_container" : "docker";
            case OKD_CLUSTER -> "okd";
            case VIRTUAL_MACHINE -> "vm";
        };
    }
}
