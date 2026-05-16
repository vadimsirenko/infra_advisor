package com.infraadvisor.service.infracsv;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infraadvisor.dto.InfraCsvImportDtos;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Импорт инфраструктуры из CSV: после парсинга и проверок формируется JSON и одним вызовом выполняется функция PostgreSQL
 * {@code infra_apply_csv_import} (продукты → PEC → OKD → ВМ → collect_target и конфиги метрик).
 */
@Service
@RequiredArgsConstructor
public class InfraCsvImportService {

    private final InfraCsvImportParser parser;
    private final ObjectMapper objectMapper;
    private final JdbcTemplate jdbcTemplate;

    @Transactional
    public InfraCsvImportDtos.InfraCsvImportResponse importUtf8(String raw) {
        List<InfraCsvParsedRow> parsedRows = parser.parse(raw);
        DedupResult dedup = dedupeRowsInFileOrder(parsedRows);

        validateKonturCodesExist(dedup.uniqueRows());

        ObjectNode payload = InfraCsvImportPayloadBuilder.build(objectMapper, dedup.uniqueRows());

        JsonNode stats;
        try {
            stats = invokeInfraApplyCsvImport(payload);
        } catch (DataAccessException ex) {
            Throwable root = ex.getMostSpecificCause();
            if (root instanceof SQLException sqlEx) {
                throw new IllegalArgumentException(missingSqlFunctionHint(sqlEx), ex);
            }
            throw ex;
        }

        return new InfraCsvImportDtos.InfraCsvImportResponse(
                dedup.rowsTotal(),
                dedup.uniqueRows().size(),
                dedup.skippedDuplicateInFile(),
                stats.path("created_products").asInt(0),
                stats.path("created_pec").asInt(0),
                stats.path("created_okd").asInt(0),
                stats.path("created_vm").asInt(0),
                stats.path("skipped_okd_idempotent").asInt(0),
                stats.path("skipped_vm_idempotent").asInt(0),
                new ArrayList<>());
    }

    private JsonNode invokeInfraApplyCsvImport(ObjectNode payload) {
        try {
            String jsonPayload = objectMapper.writeValueAsString(payload);
            String jsonText =
                    jdbcTemplate.queryForObject(
                            "SELECT infra_apply_csv_import(cast(? AS jsonb))::text",
                            String.class,
                            jsonPayload);
            return objectMapper.readTree(jsonText);
        } catch (DataAccessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("infra_apply_csv_import: вызов или разбор JSON", ex);
        }
    }

    /**
     * Подсказка, если в БД нет функции (часто: образ приложения без миграции V8 или Flyway не накатился).
     */
    private static String missingSqlFunctionHint(SQLException sqlEx) {
        String msg = sqlEx.getMessage() != null ? sqlEx.getMessage() : "";
        String lower = msg.toLowerCase();
        boolean undefined =
                "42883".equals(sqlEx.getSQLState())
                        || (msg.contains("infra_apply_csv_import")
                                && (lower.contains("does not exist") || lower.contains("не существует")));
        if (undefined) {
            return "В PostgreSQL нет функции infra_apply_csv_import(jsonb). Нужна миграция V8 из classpath: "
                    + "соберите актуальный JAR (mvn package), пересоберите образ app и перезапустите контейнеры "
                    + "(или проверьте таблицу flyway_schema_history). Исходное сообщение: "
                    + msg;
        }
        return msg;
    }

    private static DedupResult dedupeRowsInFileOrder(List<InfraCsvParsedRow> parsedRows) {
        Map<String, InfraCsvParsedRow> byKey = new HashMap<>();
        int skippedDuplicateInFile = 0;
        for (InfraCsvParsedRow r : parsedRows) {
            String key = r.normalizedKey();
            InfraCsvParsedRow existing = byKey.get(key);
            if (existing == null) {
                byKey.put(key, r);
            } else {
                byKey.put(key, existing.mergeTagsFrom(r));
                skippedDuplicateInFile++;
            }
        }
        return new DedupResult(
                parsedRows.size(), new ArrayList<>(byKey.values()), skippedDuplicateInFile);
    }

    private void validateKonturCodesExist(List<InfraCsvParsedRow> uniqueRows) {
        Set<String> konturCodes = new HashSet<>();
        for (InfraCsvParsedRow r : uniqueRows) {
            konturCodes.add(r.kontur().trim());
        }
        for (String kc : konturCodes) {
            Integer n =
                    jdbcTemplate.queryForObject(
                            "SELECT COUNT(*)::int FROM environment WHERE lower(code) = lower(?)",
                            Integer.class,
                            kc);
            if (n == null || n == 0) {
                throw new IllegalArgumentException(
                        "В файле указан неизвестный контур «" + kc + "». Импорт отменён.");
            }
        }
    }

    private record DedupResult(int rowsTotal, List<InfraCsvParsedRow> uniqueRows, int skippedDuplicateInFile) {}
}
