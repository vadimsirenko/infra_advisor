package com.infraadvisor.service.infracsv;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Одна строка данных CSV (после заголовка).
 *
 * @param lineNo номер строки в файле (1 = заголовок; первая строка данных = 2)
 * @param tagCodes коды тэгов из колонки {@code tags} (через запятую), нормализованы в lower case
 */
public record InfraCsvParsedRow(
        int lineNo,
        String productCode,
        String productName,
        String kontur,
        String type,
        String name,
        String ip,
        List<String> tagCodes) {

    public InfraCsvParsedRow {
        tagCodes = tagCodes == null ? List.of() : List.copyOf(tagCodes);
    }

    public String normalizedKey() {
        return keyPart(productCode)
                + "|"
                + keyPart(kontur)
                + "|"
                + keyPart(type)
                + "|"
                + keyPart(name);
    }

    /** Объединяет коды тэгов с другой строкой того же ключа (дубликат в файле). */
    public InfraCsvParsedRow mergeTagsFrom(InfraCsvParsedRow other) {
        if (other == null || other.tagCodes.isEmpty()) {
            return this;
        }
        Set<String> merged = new LinkedHashSet<>(tagCodes);
        merged.addAll(other.tagCodes);
        return new InfraCsvParsedRow(
                lineNo, productCode, productName, kontur, type, name, ip, List.copyOf(merged));
    }

    /** Разбор колонки tags: коды через запятую, trim, lower case, без пустых. */
    public static List<String> parseTagCodes(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (String part : raw.split(",")) {
            String code = part == null ? "" : part.trim().toLowerCase(Locale.ROOT);
            if (!code.isEmpty()) {
                out.add(code);
            }
        }
        return new ArrayList<>(out);
    }

    private static String keyPart(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }
}
