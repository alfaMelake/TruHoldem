package com.truholdem.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Phone numbers")
class PhoneNumberTest {

    @ParameterizedTest(name = "\"{0}\"")
    @DisplayName("are one number however they are typed")
    @ValueSource(strings = {
        "0911234567", "911234567", "251911234567", "+251911234567", "00251911234567",
        "0911 234 567", " 0911-23-45-67 ", "(0911) 234.567", "+251 911 234 567", "+251 0911 234 567",
        "+251\u00A0911\u00A0234\u00A0567", "\u202A+251 911 234 567\u202C", "0911\u2013234\u2013567",
    })
    void ethiopianMobiles(String typed) {
        assertThat(PhoneNumber.parse(typed)).contains(new PhoneNumber("+251911234567"));
    }

    @Test
    @DisplayName("may be on either Ethiopian mobile network")
    void bothNetworks() {
        assertThat(PhoneNumber.parse("0711234567")).contains(new PhoneNumber("+251711234567"));
    }

    @Test
    @DisplayName("from elsewhere are written with their country code")
    void otherCountries() {
        assertThat(PhoneNumber.parse("+1 (415) 555-0123")).contains(new PhoneNumber("+14155550123"));
        assertThat(PhoneNumber.parse("0044 7911 123456")).contains(new PhoneNumber("+447911123456"));
        assertThat(PhoneNumber.parse("4155550123")).isEmpty();
    }

    @ParameterizedTest(name = "\"{0}\"")
    @DisplayName("are refused when they are not numbers, or not whole ones")
    @NullAndEmptySource
    @ValueSource(strings = {
        "   ", "abebe", "abebe@example.com", "091123456", "09112345678", "0811234567", "0115517700",
        "+25191123456", "+2519112345678", "+251115517700", "+", "+0911234567", "+1234567890123456",
        "0911234567 ext 2", "0911234567; DROP TABLE users",
    })
    void notNumbers(String typed) {
        assertThat(PhoneNumber.parse(typed)).isEmpty();
    }

    @Test
    @DisplayName("do not give themselves away in a log")
    void maskedInLogs() {
        assertThat(new PhoneNumber("+251911234567")).hasToString("***567");
    }
}
