package com.infraadvisor.service.persistence;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infraadvisor.domain.CollectTarget;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Чтение {@code request_data} из {@code *_collect_config} для merge с шаблоном каталога.
 * Вынесено из {@link com.infraadvisor.service.MetricLoadService}.
 */
@Service
@RequiredArgsConstructor
public class CollectConfigOverrideLoader {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    /** {@code null}, если переопределения нет или тип цели не поддерживается. */
    public JsonNode loadCollectOverride(int metricId, CollectTarget target) {
        String sql =
                switch (target.getInfraType()) {
                    case "okd_container", "docker" -> """
                            SELECT request_data FROM container_collect_config
                            WHERE metric_id = ? AND container_id = ?
                            """;
                    case "vm" -> """
                            SELECT request_data FROM virtual_machine_collect_config
                            WHERE metric_id = ? AND virtual_machine_id = ?
                            """;
                    case "okd" -> """
                            SELECT request_data FROM okd_collect_config
                            WHERE metric_id = ? AND okd_id = ?
                            """;
                    default -> null;
                };
        if (sql == null) {
            return null;
        }
        Integer id2 =
                switch (target.getInfraType()) {
                    case "okd_container", "docker" -> target.getContainerId();
                    case "vm" -> target.getVirtualMachineId();
                    case "okd" -> target.getOkdId();
                    default -> null;
                };
        if (id2 == null) {
            return null;
        }
        List<JsonNode> rows =
                jdbc.query(
                        sql,
                        (rs, i) -> {
                            String s = rs.getString(1);
                            if (s == null || s.isBlank()) {
                                return null;
                            }
                            try {
                                return objectMapper.readTree(s);
                            } catch (Exception e) {
                                return null;
                            }
                        },
                        metricId,
                        id2);
        return rows.stream().filter(n -> n != null && !n.isNull()).findFirst().orElse(null);
    }
}
