package com.infraadvisor.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.databind.JsonNode;
import com.infraadvisor.domain.MetricCatalog;
import com.infraadvisor.domain.MetricCollectConfig;
import com.infraadvisor.domain.MetricPoint;
import com.infraadvisor.domain.MonitoredService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * DTO для инфраструктурных REST-эндпоинтов (OKD/VM, конфиги метрик и т.п.).
 *
 * <p>Jackson настроен на SNAKE_CASE, поэтому поля вида {@code productEnvironmentId} в JSON будут
 * автоматически превращаться в {@code product_environment_id}.
 */
public final class InfraDtos {

    private InfraDtos() {}

    public record OkResponse(boolean ok) {}

    public record CollectTargetResolveResponse(Integer collectTargetId) {}

    public record OkdRow(
            int id,
            String namespace,
            int productEnvironmentId,
            int productId,
            int environmentId,
            List<String> tags) {}

    public record VmRow(
            int id,
            String hostName,
            String ip,
            int productEnvironmentId,
            int productId,
            int environmentId,
            List<String> tags) {}

    /** Тэг (справочник): у тэга есть только код. */
    public record TagRow(int id, String code) {}

    /** Тело {@code POST /tags}. */
    public record TagCreateBody(String code) {}

    /** Тело {@code PUT /tags/{id}}: меняем только code. */
    public record TagPutBody(String code) {}

    /** Тело для установки тэгов на объект: это полный список тэгов (не «добавить/удалить»). */
    public record SetTagsBody(List<String> tagCodes) {}

    /** Тело {@code POST /okd}: продукт, контур и namespace кластера. */
    public record OkdCreateBody(Integer productId, Integer environmentId, String namespace) {}

    /** Тело {@code PATCH /okd/{id}}: новый namespace. */
    public record OkdNamespacePatchBody(String namespace) {}

    /** Тело {@code POST /virtual-machine}. */
    public record VmCreateBody(Integer productId, Integer environmentId, String hostName, String ip) {}

    /** Тело {@code POST /okd-pod}: привязка сервиса к кластеру OKD. */
    public record OkdPodCreateBody(Integer okdId, Integer serviceId) {}

    /**
     * Строка "метрика + статус/конфиг" для UI.
     *
     * <p>Поля соответствуют существующим ключам из SQL: metric_* + config_*.
     */
    public record MetricStatusRow(
            int metricId,
            String metricCode,
            String metricName,
            String metricUnit,
            String infraType,
            Integer configId,
            Boolean enabled,
            String handlerType,
            Object requestData,
            Integer intervalSec) {}

    /**
     * Строка метрик для PEC (product_environment): отличается от {@link MetricStatusRow} набором полей.
     *
     * <p>Здесь важно показать дефолтный шаблон из каталога, даже если override в {@code product_env_metric_config} пустой.
     */
    public record PecMetricStatusRow(
            int metricId,
            String metricCode,
            String metricName,
            String metricUnit,
            Object defaultRequestTemplate,
            Integer configId,
            Boolean enabled,
            Object requestData) {}

    /** Сохранённая настройка метрики для конкретного PEC (product_environment). */
    public record PecMetricConfigRow(
            int id, int productEnvironmentId, int metricId, boolean enabled, JsonNode requestData) {}

    public record ApplyPrometheusRequestDataResponse(String status, String error, List<Integer> updatedIds) {}

    public record BatchCreateErrorRow(Integer containerId, String error) {}

    public record BatchCreateCollectConfigResponse(List<Integer> createdConfigIds, List<BatchCreateErrorRow> errors) {}

    /** Тело {@code POST /collect-config/update_request_data_prometheus}. */
    public record ApplyPrometheusRequestDataBody(int metricId, JsonNode requestData) {}

    /**
     * Тело {@code POST /collect-config/batch_create_collect_config_for_all_services}: {@code enabled} по умолчанию
     * «включено», если поле не передали или передали {@code null}.
     */
    public record BatchCreateCollectConfigBody(
            int metricId, String handlerType, JsonNode requestData, Integer intervalSec, Boolean enabled) {}

    /** Импорт CSV с кастомными запросами (шаблоны сбора). */
    public record CollectTemplateCsvImportBody(String csv) {}

    public record CollectTemplateCsvImportResult(int created, int updated, List<String> errors) {}

    /** Как в старом разборе JSON: нет поля / {@code null} → считаем «включено». */
    public static boolean batchCreateEnabledOrDefault(Boolean enabled) {
        return enabled == null || Boolean.TRUE.equals(enabled);
    }

    public record OkdPodRow(int id, int okdId, int serviceId) {}

    /** Ответ API для строки контейнера (таблица {@code container}). */
    public record MonitoredServiceRow(int id, int productId, String code, String name) {}

    /**
     * Строка списка/карточки сервиса (контейнера) из SQL-представления: продукт, контур, OKD и т.д.
     *
     * <p>Поля окружения/инфры могут быть {@code null} для части выборок (например Keycloak).
     */
    public record MonitoredServiceViewRow(
            int id,
            String code,
            String name,
            Integer productId,
            Integer environmentId,
            String infraType,
            Integer okdPodId,
            Integer replicCount,
            Integer okdId,
            String namespace,
            List<String> tags) {}

    /** PATCH {@code /okd-pod/{id}}: без {@code okd_id} или с {@code null} — без изменений. */
    public record OkdPodPatchBody(Integer okdId) {}

    /**
     * PATCH {@code /virtual-machine/{id}}: в JSON должен быть хотя бы один из ключей {@code host_name}, {@code ip}.
     * Значение JSON {@code null} или пустая строка обнуляет поле (как раньше через {@link JsonNode}).
     */
    public record VmPatchBody(JsonNode hostName, JsonNode ip) {}

    /**
     * Шаблон сбора Prometheus для OKD/VM: {@code enabled} по умолчанию {@code true}, если поле не передали или
     * передали {@code null} (как в старом разборе {@link JsonNode}).
     */
    public record OkdVmMetricTemplateBody(Boolean enabled, JsonNode requestData) {}

    /**
     * Частичный PUT {@code /collect-config/{id}}: поля {@code JsonNode} равны {@code null}, если ключа в JSON не
     * было — тогда соответствующее поле сущности не меняем (логика как у {@code body.has(...)}).
     */
    public record MetricCollectConfigPartialBody(
            JsonNode handlerType, JsonNode requestData, JsonNode intervalSec, JsonNode enabled) {}

    /**
     * Создание контейнера: в UI поле продукта исторически называется {@code application_id} — принимаем и его, и
     * {@code product_id}.
     */
    public record MonitoredServiceCreateBody(
            @JsonAlias("application_id") Integer productId, String code, String name) {}

    /** Частичное обновление: поля {@code null} не меняем. */
    public record MonitoredServicePatchBody(String code, String name) {}

    // --- Каталог метрик и collect_config ---

    /** Строка каталога для API (без JPA). */
    public record MetricCatalogRow(
            int id,
            String code,
            String name,
            String description,
            String unit,
            String infraType,
            String aggregation,
            String handlerType,
            Object defaultRequestTemplate,
            int metricCoeff,
            /** Отображаемая подпись группы графика: из БД или, если пусто, {@code name}. */
            String chartLabel,
            List<String> tags) {}

    /**
     * Тело create/put каталога: при {@code PUT} поля {@code code}/{@code name} меняются только если не {@code null}
     * (как в старом контроллере); остальные поля перезаписываются целиком, в т.ч. {@code null}.
     */
    public record MetricCatalogBody(
            String code,
            String name,
            String description,
            String unit,
            String infraType,
            String aggregation,
            String handlerType,
            JsonNode defaultRequestTemplate,
            Integer metricCoeff,
            /** {@code null} или пустая строка — в БД {@code null} (подпись группы как {@code name}). */
            String chartLabel) {}

    public record MetricCollectConfigRow(
            int id,
            int metricId,
            int containerId,
            String handlerType,
            Object requestData,
            Integer intervalSec,
            boolean enabled) {}

    /** Создание / upsert конфига сбора по контейнеру (сервису). */
    public record MetricCollectConfigBody(
            int metricId,
            @JsonAlias("service_id") int containerId,
            String handlerType,
            JsonNode requestData,
            Integer intervalSec,
            Boolean enabled) {}

    /** Точка из таблицы {@code metrics} (те же имена полей, что у вложенного id + value/ts). */
    public record MetricPointRow(
            LocalDate metricDate,
            int collectTargetId,
            int metricId,
            double value,
            Instant ts) {}

    public static MetricCatalogRow fromCatalog(MetricCatalog m) {
        return fromCatalog(m, List.of());
    }

    public static MetricCatalogRow fromCatalog(MetricCatalog m, List<String> tags) {
        int coeff = m.getMetricCoeff() != null ? m.getMetricCoeff() : 1;
        String effectiveChartLabel = effectiveChartLabel(m);
        return new MetricCatalogRow(
                m.getId(),
                m.getCode(),
                m.getName(),
                m.getDescription(),
                m.getUnit(),
                m.getInfraType(),
                m.getAggregation(),
                m.getHandlerType(),
                m.getDefaultRequestTemplate(),
                coeff,
                effectiveChartLabel,
                tags != null ? tags : List.of());
    }

    /** Подпись группы для UI: непустой {@code chart_label} из БД, иначе {@code name}. */
    public static String effectiveChartLabel(MetricCatalog m) {
        String raw = m.getChartLabel();
        if (raw != null && !raw.isBlank()) {
            return raw.trim();
        }
        return m.getName() != null ? m.getName() : "";
    }

    /** Для POST каталога: {@code null} → 1, иначе целое ≥ 1. */
    public static int metricCoeffForCreate(Integer raw) {
        if (raw == null) {
            return 1;
        }
        return requireMetricCoeffAtLeastOne(raw);
    }

    /** Целое ≥ 1 (для {@code PUT}, когда поле передано в теле). */
    public static int requireMetricCoeffAtLeastOne(int raw) {
        if (raw < 1) {
            throw new IllegalArgumentException("metric_coeff должен быть целым числом не меньше 1");
        }
        return raw;
    }

    public static MetricCollectConfigRow fromCollectConfig(MetricCollectConfig c) {
        return new MetricCollectConfigRow(
                c.getId(),
                c.getMetricId(),
                c.getContainerId(),
                c.getHandlerType(),
                c.getRequestData(),
                c.getIntervalSec(),
                Boolean.TRUE.equals(c.getEnabled()));
    }

    public static MetricPointRow fromMetricPoint(MetricPoint p) {
        var id = p.getId();
        return new MetricPointRow(
                id.getMetricDate(),
                id.getCollectTargetId(),
                id.getMetricId(),
                p.getValue() != null ? p.getValue() : 0.0,
                p.getTs());
    }

    public static MonitoredServiceRow fromMonitoredService(MonitoredService s) {
        return new MonitoredServiceRow(s.getId(), s.getProductId(), s.getCode(), s.getName());
    }

    /** Применить частичное обновление к сущности (семантика как у прежнего разбора {@link JsonNode}). */
    public static void applyMetricCollectPartial(MetricCollectConfig ex, MetricCollectConfigPartialBody p) {
        if (p.handlerType() != null) {
            ex.setHandlerType(p.handlerType().asText());
        }
        if (p.requestData() != null) {
            ex.setRequestData(p.requestData());
        }
        if (p.intervalSec() != null && !p.intervalSec().isNull()) {
            ex.setIntervalSec(p.intervalSec().asInt());
        }
        if (p.enabled() != null) {
            ex.setEnabled(p.enabled().asBoolean());
        }
    }

    /** Для JDBC-шаблонов OKD/VM: строка JSON для {@code jsonb} или {@code null}. */
    public static String jsonNodeToJsonbStringOrNull(JsonNode rd) {
        return (rd == null || rd.isNull()) ? null : rd.toString();
    }

    /** {@code enabled} в теле шаблона: не передали / {@code null} → считаем «включено» (старое поведение). */
    public static boolean okdVmTemplateEnabledOrDefault(Boolean enabled) {
        return enabled == null || Boolean.TRUE.equals(enabled);
    }
}

