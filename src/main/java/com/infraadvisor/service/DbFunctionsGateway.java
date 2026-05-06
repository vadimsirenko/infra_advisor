package com.infraadvisor.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infraadvisor.dto.InfraDtos.CollectTemplateCsvImportResult;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Единая точка вызова функций Postgres.
 *
 * <p>Зачем: чтобы SQL-вызовы не расползались по контроллерам/сервисам и их было проще тестировать/менять.
 */
@Service
public class DbFunctionsGateway {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public DbFunctionsGateway(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public String exportInfraCsv() {
        return jdbc.queryForObject("SELECT infra_export_csv()", String.class);
    }

    public String exportCollectTemplatesCsv() {
        return jdbc.queryForObject("SELECT ia_collect_templates_export_csv()", String.class);
    }

    public CollectTemplateCsvImportResult importCollectTemplatesCsv(String csvText) {
        JsonNode res =
                jdbc.queryForObject(
                        "SELECT ia_collect_templates_import_csv(?::text)",
                        (rs, i) -> {
                            try {
                                return objectMapper.readTree(rs.getString(1));
                            } catch (Exception ex) {
                                throw new IllegalArgumentException(
                                        "db: не смог распарсить JSON от функции импорта: " + ex.getMessage(), ex);
                            }
                        },
                        csvText);
        if (res == null || !res.isObject()) {
            return new CollectTemplateCsvImportResult(0, 0, List.of("db: пустой ответ функции импорта"));
        }
        int created = res.path("created").asInt(0);
        int updated = res.path("updated").asInt(0);
        List<String> errors =
                res.path("errors").isArray()
                        ? objectMapper.convertValue(
                                res.path("errors"),
                                objectMapper.getTypeFactory()
                                        .constructCollectionType(List.class, String.class))
                        : List.of();
        return new CollectTemplateCsvImportResult(created, updated, errors);
    }
}

