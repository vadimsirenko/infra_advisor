package com.infraadvisor.service.infracsv;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Разбор CSV импорта инфраструктуры: UTF-8, разделитель {@code ;}, колонки до {@code tags} включительно.
 */
@Component
public class InfraCsvImportParser {

    private static final String[] EXPECTED_HEADER =
            new String[] {"product_code", "product_name", "kontur", "type", "name", "ip", "tags"};

    public List<InfraCsvParsedRow> parse(String raw) {
        String text = stripBom(raw == null ? "" : raw);
        List<String> lines = text.lines().toList();
        if (lines.isEmpty() || lines.get(0).isBlank()) {
            throw new IllegalArgumentException("Файл пустой или нет строки заголовка");
        }
        validateHeader(lines.get(0));
        List<InfraCsvParsedRow> out = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.isBlank()) {
                continue;
            }
            out.add(parseDataLine(i + 1, line));
        }
        return out;
    }

    private static String stripBom(String s) {
        if (s.startsWith("\uFEFF")) {
            return s.substring(1);
        }
        return s;
    }

    private void validateHeader(String headerLine) {
        String[] cells = splitSemicolon(headerLine);
        if (cells.length < 5) {
            throw new IllegalArgumentException("В заголовке ожидается минимум 5 колонок");
        }
        for (int i = 0; i < EXPECTED_HEADER.length; i++) {
            if (i >= cells.length) {
                break;
            }
            String got = cells[i] == null ? "" : cells[i].trim().toLowerCase(Locale.ROOT);
            if (!EXPECTED_HEADER[i].equals(got)) {
                throw new IllegalArgumentException(
                        "Неверный заголовок колонки "
                                + (i + 1)
                                + ": ожидается «"
                                + EXPECTED_HEADER[i]
                                + "», получено «"
                                + cells[i]
                                + "»");
            }
        }
    }

    private InfraCsvParsedRow parseDataLine(int lineNo, String line) {
        String[] cells = splitSemicolon(line);
        if (cells.length < 5) {
            throw new IllegalArgumentException("Строка " + lineNo + ": ожидается минимум 5 колонок до конца поля Name");
        }
        String productCode = cells[0] == null ? "" : cells[0].trim();
        String productName = cells[1] == null ? "" : cells[1].trim();
        String kontur = cells[2] == null ? "" : cells[2].trim();
        String type = cells[3] == null ? "" : cells[3].trim();
        String name = cells[4] == null ? "" : cells[4].trim();
        String ip = cells.length >= 6 && cells[5] != null ? cells[5].trim() : "";
        String tagsRaw = cells.length >= 7 && cells[6] != null ? cells[6].trim() : "";
        List<String> tagCodes = InfraCsvParsedRow.parseTagCodes(tagsRaw);
        if (productCode.isEmpty()) {
            throw new IllegalArgumentException("Строка " + lineNo + ": пустой Product_code");
        }
        if (productName.isEmpty()) {
            throw new IllegalArgumentException("Строка " + lineNo + ": пустой Product_name");
        }
        if (kontur.isEmpty()) {
            throw new IllegalArgumentException("Строка " + lineNo + ": пустой Kontur");
        }
        if (type.isEmpty()) {
            throw new IllegalArgumentException("Строка " + lineNo + ": пустой type");
        }
        if (name.isEmpty()) {
            throw new IllegalArgumentException("Строка " + lineNo + ": пустое поле Name");
        }
        String t = type.toLowerCase(Locale.ROOT);
        if (!"okd".equals(t) && !"vm".equals(t)) {
            throw new IllegalArgumentException("Строка " + lineNo + ": type должен быть OKD или VM, сейчас: " + type);
        }
        return new InfraCsvParsedRow(lineNo, productCode, productName, kontur, type, name, ip, tagCodes);
    }

    private static String[] splitSemicolon(String line) {
        return line.split(";", -1);
    }
}
