package com.truholdem.dto;

import com.truholdem.model.PaymentMethod;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * What a player sends to the wallet. Amounts are birr as written ("150" or "150.50"), read exactly,
 * never through a floating-point number.
 */
public final class WalletRequest {

    private WalletRequest() {
    }

    /** "I have paid the platform": method, amount, the payment's reference and who paid. */
    public record Deposit(
            @NotNull(message = "Choose how you paid") PaymentMethod method,
            @NotBlank(message = "Enter the amount") @Size(max = 20) String amount,
            @NotBlank(message = "Enter the payment's transaction reference") @Size(max = 80) String providerReference,
            @Size(max = 100) String payerName,
            @NotBlank(message = "Enter the phone number or account you paid from") @Size(max = 40) String payerAccount,
            @Size(max = 500) String note) {
    }

    /** "Pay me": method, amount, and the account to pay. */
    public record Withdrawal(
            @NotNull(message = "Choose how to be paid") PaymentMethod method,
            @NotBlank(message = "Enter the amount") @Size(max = 20) String amount,
            @NotBlank(message = "Enter the account holder's name") @Size(max = 100) String payeeName,
            @NotBlank(message = "Enter the phone number or account to pay") @Size(max = 40) String payeeAccount,
            @Size(max = 500) String note) {
    }
}
