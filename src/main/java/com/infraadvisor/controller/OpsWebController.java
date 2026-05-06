package com.infraadvisor.controller;

import com.infraadvisor.dto.ApiDtos.MetricProbeRow;
import com.infraadvisor.dto.ApiDtos.UiConfigResponse;
import com.infraadvisor.dto.MetricLoadDtos.MetricLoadRequest;
import com.infraadvisor.dto.MetricLoadDtos.MetricLoadResult;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.service.MetricLoadService;
import com.infraadvisor.service.MetricProbeReportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Отчёты, загрузка метрик в БД и вспомогательные эндпоинты для UI.
 *
 * <p>Эндпоинты Keycloak и {@code /collector/*} вынесены в {@link KeycloakWebController} и
 * {@link CollectorWebController}.
 */
@RestController
@RequiredArgsConstructor
@Tag(
        name = "Операции",
        description = "Отчёты по пробам, загрузка Prometheus в БД, зарезервированный ui-config.")
public class OpsWebController {

    private final MetricProbeReportService metricProbeReportService;
    private final MetricLoadService metricLoadService;

    @Operation(summary = "Отчёт по пробам метрик (Prometheus)")
    @OpenApiDoc.Ok200
    @GetMapping("/report/metric-probe")
    public List<MetricProbeRow> metricProbeReport(
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false, name = "infra_type") String infraType) {
        return metricProbeReportService.probeAll(limit, infraType);
    }

    @Operation(summary = "UI-конфиг (зарезервировано; делитель метрики — metric_catalog.metric_coeff)")
    @OpenApiDoc.Ok200
    @GetMapping("/ui-config")
    public UiConfigResponse uiConfig() {
        return new UiConfigResponse();
    }

    /**
     * Загрузка Prometheus-метрики за период: слияние {@code metric_catalog.default_request_template}
     * и {@code *_collect_config.request_data}, подстановка плейсхолдеров, {@code response_parse}, запись в {@code metrics}.
     */
    @Operation(
            operationId = "loadMetric",
            summary = "Загрузить одну Prometheus-метрику за период",
            description =
                    "Выполняет Prometheus query_range по слитому шаблону (каталог + collect_config), "
                            + "разбирает ответ по `response_parse` из шаблона и upsert-ит точки в таблицу `metrics`. "
                            + "Цель сбора: либо `collect_target_id`, либо `infra_type` вместе с `container_id`, "
                            + "`virtual_machine_id` или `okd_id` в зависимости от типа.")
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Запрос к Prometheus выполнен; в теле — число записанных точек и предупреждения.",
                content =
                        @Content(
                                mediaType = "application/json",
                                schema = @Schema(implementation = MetricLoadResult.class))),
        @ApiResponse(responseCode = "400", description = "Некорректные параметры, несовпадение infra_type, ошибка HTTP/разбора Prometheus."),
        @ApiResponse(responseCode = "404", description = "Не найдены metric, collect_target или связанные сущности."),
        @ApiResponse(responseCode = "500", description = "Внутренняя ошибка сервера.")
    })
    @PostMapping({"/metric/load", "/metric/load/"})
    public MetricLoadResult loadMetric(@RequestBody MetricLoadRequest body) {
        return metricLoadService.load(body);
    }
}
