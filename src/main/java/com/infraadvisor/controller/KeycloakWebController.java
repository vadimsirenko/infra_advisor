package com.infraadvisor.controller;

import com.infraadvisor.dto.ApiDtos.KeycloakPivotResponse;
import com.infraadvisor.dto.ApiDtos.KeycloakUsersSummaryResponse;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.service.KeycloakAnalyticsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST для сводок по Keycloak (логины и активность).
 *
 * <p>Вынесено из {@link OpsWebController}, чтобы разгрузить «операционный» контроллер.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Keycloak (аналитика)", description = "Сводки активности и пользователей из Keycloak.")
public class KeycloakWebController {

    private final KeycloakAnalyticsService keycloakAnalyticsService;

    @Operation(summary = "Keycloak: сводка активности пользователей (pivot)")
    @OpenApiDoc.Ok200
    @GetMapping("/keycloak/user-activity")
    public KeycloakPivotResponse kcPivot(
            @RequestParam(required = false) LocalDate fromDate,
            @RequestParam(required = false) LocalDate toDate,
            @RequestParam(defaultValue = "login") String metric,
            @RequestParam(required = false) String user,
            @RequestParam(required = false) Integer envId,
            @RequestParam(defaultValue = "false") boolean breakdown) {
        LocalDate to = toDate != null ? toDate : LocalDate.now();
        LocalDate from = fromDate != null ? fromDate : to.minusDays(29);
        return keycloakAnalyticsService.getPivot(from, to, metric, user, envId, breakdown);
    }

    @Operation(summary = "Keycloak: сводка уникальных пользователей за период")
    @OpenApiDoc.Ok200
    @GetMapping("/keycloak/users-summary")
    public KeycloakUsersSummaryResponse kcUsers(
            @RequestParam(required = false) LocalDate fromDate,
            @RequestParam(required = false) LocalDate toDate,
            @RequestParam(defaultValue = "login") String metric,
            @RequestParam(required = false) Integer envId) {
        LocalDate to = toDate != null ? toDate : LocalDate.now();
        LocalDate from = fromDate != null ? fromDate : to.minusDays(29);
        return keycloakAnalyticsService.usersSummary(from, to, metric, envId);
    }
}
