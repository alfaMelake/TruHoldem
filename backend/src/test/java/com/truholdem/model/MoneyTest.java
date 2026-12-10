package com.truholdem.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Money, accounts and request steps")
class MoneyTest {

    @Test
    @DisplayName("birr as written is read exactly into santim, never through a floating-point number")
    void parsesBirr() {
        assertThat(Money.parseBirr("150")).isEqualTo(15000);
        assertThat(Money.parseBirr("150.5")).isEqualTo(15050);
        assertThat(Money.parseBirr(" 150.50 ")).isEqualTo(15050);
        assertThat(Money.parseBirr("0.01")).isEqualTo(1);
        assertThat(Money.parseBirr("1,000.25")).isEqualTo(100025);
        assertThat(Money.parseBirr("0.10")).isEqualTo(10);
        assertThat(Money.parseBirr("150.500")).isEqualTo(15050);
        for (String bad : new String[] {"", " ", "abc", "0", "-1", "1.001", "1e3x", "0.00"}) {
            assertThatThrownBy(() -> Money.parseBirr(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> Money.parseBirr("999999999999999999999")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("one chip is one birr: whole chips from santim, left-over santim stay behind")
    void chips() {
        assertThat(Money.ofChips(400)).isEqualTo(40000);
        assertThat(Money.wholeChips(15050)).isEqualTo(150);
        assertThat(Money.wholeChips(99)).isZero();
        assertThat(Money.format(15050)).isEqualTo("150.50");
        assertThat(Money.format(-2000)).isEqualTo("-20.00");
        assertThat(Money.format(7)).isEqualTo("0.07");
    }

    @Test
    @DisplayName("accounts and payment references are stored in one form however they were typed")
    void accounts() {
        assertThat(PaymentMethod.TELEBIRR.normalizeAccount("0911 234 567")).isEqualTo("+251911234567");
        assertThat(PaymentMethod.TELEBIRR.normalizeAccount("+251 711 234 567")).isEqualTo("+251711234567");
        assertThatThrownBy(() -> PaymentMethod.TELEBIRR.normalizeAccount("+44 7700 900123"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(PaymentMethod.CBE.normalizeAccount("1000-1234-5678 9")).isEqualTo("1000123456789");
        assertThatThrownBy(() -> PaymentMethod.CBE.normalizeAccount("12-34")).isInstanceOf(IllegalArgumentException.class);
        assertThat(PaymentMethod.normalizeReference(" cg 12ab-99 ")).isEqualTo("CG12AB-99");
        assertThatThrownBy(() -> PaymentMethod.normalizeReference("<script>")).isInstanceOf(IllegalArgumentException.class);
        assertThat(PaymentMethod.CBE.paymentKey("FT1")).isEqualTo("CBE:FT1");
    }

    @Test
    @DisplayName("a deposit is decided once; a withdrawal is approved, paid only after processing, or given back")
    void steps() {
        assertThat(DepositStatus.PENDING.canBecome(DepositStatus.APPROVED)).isTrue();
        assertThat(DepositStatus.APPROVED.canBecome(DepositStatus.APPROVED)).isFalse();
        assertThat(DepositStatus.REJECTED.canBecome(DepositStatus.APPROVED)).isFalse();
        assertThat(DepositStatus.APPROVED.canBecome(DepositStatus.REVERSED)).isTrue();
        assertThat(DepositStatus.CANCELLED.canBecome(DepositStatus.REVERSED)).isFalse();

        assertThat(WithdrawalStatus.PENDING.canBecome(WithdrawalStatus.COMPLETED)).isFalse();
        assertThat(WithdrawalStatus.APPROVED.canBecome(WithdrawalStatus.COMPLETED)).isFalse();
        assertThat(WithdrawalStatus.PROCESSING.canBecome(WithdrawalStatus.COMPLETED)).isTrue();
        assertThat(WithdrawalStatus.PROCESSING.canBecome(WithdrawalStatus.REJECTED)).isFalse();
        assertThat(WithdrawalStatus.COMPLETED.canBecome(WithdrawalStatus.FAILED)).isFalse();
        assertThat(WithdrawalStatus.holding()).containsExactlyInAnyOrder(WithdrawalStatus.PENDING,
                WithdrawalStatus.APPROVED, WithdrawalStatus.PROCESSING);
        assertThat(WithdrawalStatus.FAILED.releasesHold()).isTrue();
        assertThat(WithdrawalStatus.COMPLETED.releasesHold()).isFalse();
    }

    @Test
    @DisplayName("a setting's value is checked before it is stored")
    void settings() {
        assertThat(SettingKey.DEPOSIT_MIN.normalize("10.5")).isEqualTo("1050");
        assertThat(SettingKey.DEPOSIT_MAX.normalize("0")).isEqualTo("0");
        assertThat(SettingKey.WITHDRAWAL_TELEBIRR_ENABLED.normalize("FALSE")).isEqualTo("false");
        assertThat(SettingKey.DEPOSIT_TELEBIRR_ACCOUNT.normalize("0911000000")).isEqualTo("+251911000000");
        assertThat(SettingKey.DEPOSIT_TELEBIRR_ACCOUNT.normalize("")).isEmpty();
        assertThatThrownBy(() -> SettingKey.DEPOSIT_PENDING_LIMIT.normalize("0")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SettingKey.WITHDRAWAL_CBE_ENABLED.normalize("yes")).isInstanceOf(IllegalArgumentException.class);
        assertThat(SettingKey.byKey("wallet.deposit.min")).isEqualTo(SettingKey.DEPOSIT_MIN);
        assertThat(SettingKey.byKey("nope")).isNull();
    }
}
