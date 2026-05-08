package com.infraadvisor.controller;

import com.infraadvisor.dto.InfraDtos.CollectTargetResolveResponse;
import com.infraadvisor.openapi.OpenApiDoc;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Поиск {@code collect_target} по OKD или VM.
 *
 * <p>Вынесено из бывшего {@code InfraWebController}.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Collect target", description = "Разрешение collect_target для целей сбора.")
public class CollectTargetWebController {

    private final JdbcTemplate jdbc;

    @Operation(summary = "Найти collect_target по OKD или VM")
    @OpenApiDoc.AnalyzeOrReport
    @GetMapping("/collect-target/resolve")
    public CollectTargetResolveResponse resolveCollectTarget(
            @RequestParam(required = false) String infraType,
            @RequestParam(required = false, name = "infra_type") String infraTypeSnake,
            @RequestParam(required = false) Integer okdId,
            @RequestParam(required = false, name = "okd_id") Integer okdIdSnake,
            @RequestParam(required = false) Integer containerId,
            @RequestParam(required = false, name = "container_id") Integer containerIdSnake,
            @RequestParam(required = false) Integer productId,
            @RequestParam(required = false, name = "product_id") Integer productIdSnake,
            @RequestParam(required = false) Integer environmentId,
            @RequestParam(required = false, name = "environment_id") Integer environmentIdSnake,
            @RequestParam(required = false) Integer virtualMachineId,
            @RequestParam(required = false, name = "virtual_machine_id") Integer virtualMachineIdSnake) {
        String infra = infraType != null ? infraType : infraTypeSnake;
        Integer okd = okdId != null ? okdId : okdIdSnake;
        Integer cid = containerId != null ? containerId : containerIdSnake;
        Integer pid = productId != null ? productId : productIdSnake;
        Integer eid = environmentId != null ? environmentId : environmentIdSnake;
        Integer vm = virtualMachineId != null ? virtualMachineId : virtualMachineIdSnake;

        String it = infra == null ? "" : infra.trim().toLowerCase();
        return switch (it) {
            case "okd" -> {
                if (okd == null) throw new IllegalArgumentException("okd_id обязателен для infra_type=okd");
                Integer id =
                        jdbc.query(
                                        "SELECT id FROM collect_target WHERE infra_type='okd' AND okd_id = ? LIMIT 1",
                                        (rs, i) -> (Integer) rs.getObject(1),
                                        okd)
                                .stream()
                                .findFirst()
                                .orElse(null);
                yield new CollectTargetResolveResponse(id);
            }
            case "okd_container" -> {
                if (cid == null) throw new IllegalArgumentException("container_id обязателен для infra_type=okd_container");
                // Разрешение по контуру: либо прямой okd_id, либо (product_id, environment_id) -> okd_id.
                Integer okdResolved = okd;
                if (okdResolved == null) {
                    if (pid == null || eid == null) {
                        throw new IllegalArgumentException("Для infra_type=okd_container нужен okd_id либо пара product_id+environment_id");
                    }
                    okdResolved =
                            jdbc.query(
                                            """
                                            SELECT op.okd_id
                                            FROM okd_pod op
                                            JOIN okd o ON o.id = op.okd_id
                                            JOIN product_environment pe ON pe.id = o.product_environment_id
                                            WHERE op.container_id = ?
                                              AND pe.product_id = ?
                                              AND pe.environment_id = ?
                                            ORDER BY op.id DESC
                                            LIMIT 1
                                            """,
                                            (rs, i) -> (Integer) rs.getObject(1),
                                            cid,
                                            pid,
                                            eid)
                                    .stream()
                                    .findFirst()
                                    .orElse(null);
                }
                if (okdResolved == null) {
                    yield new CollectTargetResolveResponse(null);
                }
                Integer id =
                        jdbc.query(
                                        "SELECT id FROM collect_target WHERE infra_type='okd_container' AND okd_id = ? AND container_id = ? LIMIT 1",
                                        (rs, i) -> (Integer) rs.getObject(1),
                                        okdResolved,
                                        cid)
                                .stream()
                                .findFirst()
                                .orElse(null);
                yield new CollectTargetResolveResponse(id);
            }
            case "vm" -> {
                if (vm == null) throw new IllegalArgumentException("virtual_machine_id обязателен для infra_type=vm");
                Integer id =
                        jdbc.query(
                                        "SELECT id FROM collect_target WHERE infra_type='vm' AND virtual_machine_id = ? LIMIT 1",
                                        (rs, i) -> (Integer) rs.getObject(1),
                                        vm)
                                .stream()
                                .findFirst()
                                .orElse(null);
                yield new CollectTargetResolveResponse(id);
            }
            default -> throw new IllegalArgumentException("infra_type должен быть okd, vm или okd_container");
        };
    }
}
