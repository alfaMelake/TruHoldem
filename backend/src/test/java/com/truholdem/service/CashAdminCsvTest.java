package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("CSV cells in the cash-game exports")
class CashAdminCsvTest {

    @Test
    @DisplayName("plain text is written as it is; nothing is written for nothing")
    void plain() {
        assertThat(CashAdminService.cell("Addis 50/100")).isEqualTo("Addis 50/100");
        assertThat(CashAdminService.cell("")).isEmpty();
        assertThat(CashAdminService.cell(null)).isEmpty();
    }

    @Test
    @DisplayName("commas, quotes and line breaks are quoted, quotes doubled")
    void quoted() {
        assertThat(CashAdminService.cell("Table, the big one")).isEqualTo("\"Table, the big one\"");
        assertThat(CashAdminService.cell("the \"VIP\" table")).isEqualTo("\"the \"\"VIP\"\" table\"");
        assertThat(CashAdminService.cell("two\nlines")).isEqualTo("\"two\nlines\"");
    }

    @Test
    @DisplayName("a name a spreadsheet would run as a formula is written as text")
    void formulas() {
        assertThat(CashAdminService.cell("=HYPERLINK(\"x\")")).isEqualTo("\"'=HYPERLINK(\"\"x\"\")\"");
        assertThat(CashAdminService.cell("+1")).isEqualTo("'+1");
        assertThat(CashAdminService.cell("-1")).isEqualTo("'-1");
        assertThat(CashAdminService.cell("@SUM(A1)")).isEqualTo("'@SUM(A1)");
    }
}
