package com.infraadvisor.controller;

import com.infraadvisor.dto.ApiDtos.AggregationPolicyRow;
import com.infraadvisor.dto.ApiDtos.HandlerTypeRow;
import com.infraadvisor.dto.ApiDtos.InfraTypeRow;
import com.infraadvisor.dto.ApiDtos.VersionResponse;
import com.infraadvisor.openapi.OpenApiDoc;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Версия REST API и SQL-справочники для UI.
 *
 * <p>Вынесено из бывшего монолитного {@code DomainWebController}.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Домен", description = "Версия API и справочники (handler_type, aggregation_policy, infra_type).")
public class DomainMetaWebController {

    private final JdbcTemplate jdbc;

    @Operation(summary = "Версия REST API (для UI)")
    @OpenApiDoc.Ok200
    @GetMapping("/api/version")
    public VersionResponse version() {
        return new VersionResponse(1);
    }

    @Operation(summary = "Справочник типов обработчиков метрик")
    @OpenApiDoc.Ok200
    @GetMapping("/dict/handler-types")
    public List<HandlerTypeRow> dictHandlerTypes() {
        return jdbc.query(
                "SELECT code, name, description FROM handler_type ORDER BY code",
                (rs, i) -> new HandlerTypeRow(rs.getString("code"), rs.getString("name"), rs.getString("description")));
    }

    @Operation(summary = "Справочник политик агрегации")
    @OpenApiDoc.Ok200
    @GetMapping("/dict/aggregation-policies")
    public List<AggregationPolicyRow> dictAggregationPolicies() {
        return jdbc.query(
                "SELECT code, description FROM aggregation_policy ORDER BY code",
                (rs, i) -> new AggregationPolicyRow(rs.getString("code"), rs.getString("description")));
    }

    @Operation(summary = "Справочник типов инфраструктуры")
    @OpenApiDoc.Ok200
    @GetMapping("/dict/infra-types")
    public List<InfraTypeRow> dictInfraTypes() {
        return jdbc.query(
                "SELECT code, name, description, default_handler_type FROM infra_type ORDER BY code",
                (rs, i) ->
                        new InfraTypeRow(
                                rs.getString("code"),
                                rs.getString("name"),
                                rs.getString("description"),
                                rs.getString("default_handler_type")));
    }
}
