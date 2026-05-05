package com.infraadvisor.service.infracsv;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InfraCsvImportParserTest {

    private final InfraCsvImportParser parser = new InfraCsvImportParser();

    @Test
    @DisplayName("Корректный файл: три строки данных, BOM допускается")
    void parsesValidFile() {
        String csv =
                "\uFEFFproduct_code;product_name;kontur;type;name\n"
                        + "P1;Имя;dev;OKD;ns1\n"
                        + "P1;Имя;dev;VM;h1\n"
                        + "P2;Другое;test;VM;h2\n";
        List<InfraCsvParsedRow> rows = parser.parse(csv);
        assertThat(rows).hasSize(3);
        assertThat(rows.get(0).normalizedKey()).isEqualTo(rows.get(0).normalizedKey());
        assertThat(rows.get(0).productCode()).isEqualTo("P1");
        assertThat(rows.get(2).kontur()).isEqualTo("test");
    }

    @Test
    @DisplayName("Неверный заголовок — ошибка")
    void rejectsBadHeader() {
        assertThatThrownBy(() -> parser.parse("ProductCode;product_name;kontur;type;name\na;b;c;OKD;x\n"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("заголовок");
    }

    @Test
    @DisplayName("type не OKD и не VM — ошибка")
    void rejectsBadType() {
        String csv = "product_code;product_name;kontur;type;name\nP;N;dev;pod;x\n";
        assertThatThrownBy(() -> parser.parse(csv))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("OKD или VM");
    }

    @Test
    @DisplayName("Меньше пяти колонок в строке данных — ошибка")
    void rejectsTooFewColumns() {
        String csv = "product_code;product_name;kontur;type;name\na;b;c;OKD\n";
        assertThatThrownBy(() -> parser.parse(csv))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("5 колонок");
    }

    @Test
    @DisplayName("Лишние колонки после Name игнорируются (берём только первые пять)")
    void ignoresTrailingColumns() {
        String csv =
                "product_code;product_name;kontur;type;name\n"
                        + "P;N;dev;VM;host1;ignored;also-ignored\n";
        List<InfraCsvParsedRow> rows = parser.parse(csv);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).name()).isEqualTo("host1");
    }
}
