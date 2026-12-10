package com.truholdem.dto;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * What an administrator sends to the wallet's administration. Every action that moves money or
 * decides a request carries a reason or note, which goes into the audit log; most also carry the
 * version of the request the administrator was looking at, so a request another administrator has
 * just changed is not acted on blind.
 */
public final class AdminWalletRequest {

    private AdminWalletRequest() {
    }

    /**
     * Approving or rejecting a request, or moving a withdrawal on.
     *
     * @param note            what the player is told (required to reject or fail)
     * @param internalNote    for administrators only
     * @param expectedVersion the version the administrator saw; refused if it has changed since
     */
    public record Decision(@Size(max = 500) String note, @Size(max = 1000) String internalNote, Long expectedVersion) {
    }

    /** Confirming a withdrawal was paid: the payment's own reference is required. */
    public record Complete(
            @NotBlank(message = "Enter the payment's reference") @Size(max = 80) String paymentReference,
            @Size(max = 500) String note, @Size(max = 1000) String internalNote, Long expectedVersion) {
    }

    /** Undoing an approved deposit: why, for the audit log and the player. */
    public record Reverse(@NotBlank(message = "Give a reason: it is recorded in the audit log") @Size(max = 500) String reason,
                          Long expectedVersion) {
    }

    /** An internal note on a request. */
    public record Note(@NotBlank @Size(max = 1000) String internalNote) {
    }

    /**
     * Adding to or taking from a player's available balance.
     *
     * @param clientKey a fresh value per adjustment, so the same click sent twice adjusts once
     */
    public record Adjustment(
            @NotNull UUID userId,
            @NotBlank @Pattern(regexp = "CREDIT|DEBIT", message = "direction is CREDIT or DEBIT") String direction,
            @NotBlank(message = "Enter the amount") @Size(max = 20) String amount,
            @NotBlank(message = "Give a reason: it is recorded in the audit log") @Size(max = 500) String reason,
            @NotBlank(message = "Send a key for this adjustment") @Size(max = 64) String clientKey) {
    }

    /** Changing a setting. */
    public record Setting(@Size(max = 2000) String value,
                          @NotBlank(message = "Give a reason: it is recorded in the audit log") @Size(max = 500) String reason) {
    }
}
