package com.truholdem.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** What an administrator sends to manage cash games. Every change carries a reason for the audit log. */
public final class AdminCashRequest {

    private AdminCashRequest() {
    }

    /**
     * A rake rule.
     *
     * @param percent      the share of the pots played for, as written ("7", "7.5"), at most two decimals
     * @param capChips     the most taken from one hand, in chips (birr); required to switch the rake on
     * @param minPotChips  pots played for below this are not raked; 0 for none
     * @param noFlopNoDrop whether a hand that ends before the flop is not raked
     * @param enabled      whether the rake is taken at all
     */
    public record RakeRule(
            @NotBlank(message = "Enter the percentage") @Size(max = 10) String percent,
            @Min(1) Integer capChips,
            @Min(0) int minPotChips,
            boolean noFlopNoDrop,
            boolean enabled,
            @NotBlank(message = "Give a reason: it is recorded in the audit log") @Size(max = 500) String reason) {
    }

    /** Why something is being removed or switched off. */
    public record Reason(@NotBlank(message = "Give a reason: it is recorded in the audit log") @Size(max = 500) String reason) {
    }

    /**
     * A table's settings. Stakes, seats and the buy-in range change only while nobody is seated.
     *
     * @param minBuyInBb  the smallest buy-in in big blinds; left out, a new table takes the
     *                    platform's default and an existing one keeps its own
     * @param maxBuyInBb  the largest, the same way
     * @param turnSeconds the time to act; left out, the same way
     */
    public record Table(
            @NotBlank @Size(max = 100) String name,
            @Min(1) int smallBlind,
            @Min(2) int bigBlind,
            @Min(2) @Max(6) int maxSeats,
            @Min(1) @Max(1000) Integer minBuyInBb,
            @Min(1) @Max(1000) Integer maxBuyInBb,
            @Min(10) @Max(120) Integer turnSeconds,
            @Size(max = 500) String reason) {
    }

    /** Takes a table out of service or puts it back; or closes it to new players or opens it. */
    public record Availability(Boolean active, Boolean acceptingPlayers,
                               @NotBlank(message = "Give a reason: it is recorded in the audit log") @Size(max = 500) String reason) {
    }

    /** Keeps a player away from cash tables until a moment; null lifts it. */
    public record Restriction(java.time.Instant until,
                              @NotBlank(message = "Give a reason: it is recorded in the audit log") @Size(max = 500) String reason) {
    }
}
