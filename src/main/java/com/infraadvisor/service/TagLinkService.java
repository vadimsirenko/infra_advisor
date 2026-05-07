package com.infraadvisor.service;

import com.infraadvisor.exception.NotFoundException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Привязка тэгов к объектам.
 *
 * <p>Модель простая: на объекте хранится полный список тэгов. Мы не делаем «добавить один тэг»,
 * а делаем «установить список» — так проще избежать мусора и дубликатов.
 */
@Service
public class TagLinkService {

    private final JdbcTemplate jdbc;

    public TagLinkService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // --- Read ---

    @Transactional(readOnly = true)
    public List<String> vmTags(int vmId) {
        return jdbc.query(
                        """
                        SELECT t.code
                        FROM virtual_machine_tag x
                        JOIN tag t ON t.id = x.tag_id
                        WHERE x.virtual_machine_id = ?
                        ORDER BY t.code
                        """,
                        (rs, i) -> rs.getString(1),
                        vmId)
                .stream()
                .filter(s -> s != null && !s.isBlank())
                .toList();
    }

    @Transactional(readOnly = true)
    public List<String> okdTags(int okdId) {
        return jdbc.query(
                        """
                        SELECT t.code
                        FROM okd_tag x
                        JOIN tag t ON t.id = x.tag_id
                        WHERE x.okd_id = ?
                        ORDER BY t.code
                        """,
                        (rs, i) -> rs.getString(1),
                        okdId)
                .stream()
                .filter(s -> s != null && !s.isBlank())
                .toList();
    }

    @Transactional(readOnly = true)
    public List<String> containerTags(int containerId) {
        return jdbc.query(
                        """
                        SELECT t.code
                        FROM container_tag x
                        JOIN tag t ON t.id = x.tag_id
                        WHERE x.container_id = ?
                        ORDER BY t.code
                        """,
                        (rs, i) -> rs.getString(1),
                        containerId)
                .stream()
                .filter(s -> s != null && !s.isBlank())
                .toList();
    }

    @Transactional(readOnly = true)
    public List<String> metricTags(int metricId) {
        return jdbc.query(
                        """
                        SELECT t.code
                        FROM metric_catalog_tag x
                        JOIN tag t ON t.id = x.tag_id
                        WHERE x.metric_id = ?
                        ORDER BY t.code
                        """,
                        (rs, i) -> rs.getString(1),
                        metricId)
                .stream()
                .filter(s -> s != null && !s.isBlank())
                .toList();
    }

    @Transactional(readOnly = true)
    public List<String> ruleTags(int ruleId) {
        return jdbc.query(
                        """
                        SELECT t.code
                        FROM recommendation_rule_tag x
                        JOIN tag t ON t.id = x.tag_id
                        WHERE x.rule_id = ?
                        ORDER BY t.code
                        """,
                        (rs, i) -> rs.getString(1),
                        ruleId)
                .stream()
                .filter(s -> s != null && !s.isBlank())
                .toList();
    }

    // --- Write ---

    @Transactional
    public void setVmTags(int vmId, List<String> tagCodes) {
        setTags("virtual_machine_tag", "virtual_machine_id", vmId, tagCodes);
    }

    @Transactional
    public void setOkdTags(int okdId, List<String> tagCodes) {
        setTags("okd_tag", "okd_id", okdId, tagCodes);
    }

    @Transactional
    public void setContainerTags(int containerId, List<String> tagCodes) {
        setTags("container_tag", "container_id", containerId, tagCodes);
    }

    @Transactional
    public void setMetricTags(int metricId, List<String> tagCodes) {
        setTags("metric_catalog_tag", "metric_id", metricId, tagCodes);
    }

    @Transactional
    public void setRuleTags(int ruleId, List<String> tagCodes) {
        setTags("recommendation_rule_tag", "rule_id", ruleId, tagCodes);
    }

    private void setTags(String table, String idColumn, int objectId, List<String> tagCodes) {
        List<String> normalized = normalizeCodes(tagCodes);

        // Для объектов инфры запрещаем пустой список: «должен быть хотя бы один тэг».
        boolean infraObject =
                table.equals("virtual_machine_tag") || table.equals("okd_tag") || table.equals("container_tag");
        if (infraObject && normalized.isEmpty()) {
            throw new IllegalArgumentException("Нужно указать хотя бы один тэг");
        }

        jdbc.update("DELETE FROM " + table + " WHERE " + idColumn + " = ?", objectId);
        for (String code : normalized) {
            Integer tagId =
                    jdbc.query(
                                    "SELECT id FROM tag WHERE lower(code) = ? LIMIT 1",
                                    (rs, i) -> (Integer) rs.getObject(1),
                                    code.toLowerCase(Locale.ROOT))
                            .stream()
                            .findFirst()
                            .orElse(null);
            if (tagId == null) {
                throw new NotFoundException("tag");
            }
            jdbc.update(
                    "INSERT INTO " + table + " (" + idColumn + ", tag_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                    objectId,
                    tagId);
        }
    }

    private static List<String> normalizeCodes(List<String> tagCodes) {
        if (tagCodes == null) {
            return Collections.emptyList();
        }
        List<String> out = new ArrayList<>();
        for (String c : tagCodes) {
            if (c == null) {
                continue;
            }
            String s = c.trim();
            if (s.isBlank()) {
                continue;
            }
            out.add(s);
        }
        return out.stream().distinct().collect(Collectors.toList());
    }
}

