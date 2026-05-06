package com.infraadvisor.service.infracsv;

/**
 * Одна строка данных CSV (после заголовка). Колонки после {@code Name} в исходной строке не хранятся.
 *
 * @param lineNo номер строки в файле (1 = заголовок; первая строка данных = 2)
 */
public record InfraCsvParsedRow(
        int lineNo,
        String productCode,
        String productName,
        String kontur,
        String type,
        String name,
        String ip) {

    public String normalizedKey() {
        return keyPart(productCode)
                + "|"
                + keyPart(kontur)
                + "|"
                + keyPart(type)
                + "|"
                + keyPart(name);
    }

    private static String keyPart(String s) {
        return s == null ? "" : s.trim().toLowerCase();
    }
}
