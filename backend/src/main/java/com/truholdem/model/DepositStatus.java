package com.truholdem.model;

import java.util.EnumSet;
import java.util.Set;

/**
 * Where a deposit request stands. Only {@link #APPROVED} has put money in the wallet; only an
 * administrator moves a request out of {@link #PENDING}, except the player withdrawing it.
 *
 * <pre>
 *   PENDING --approve--> APPROVED --reverse--> REVERSED
 *      |  \--reject---> REJECTED
 *      \----cancel----> CANCELLED (by the player)
 * </pre>
 */
public enum DepositStatus {
    PENDING,
    APPROVED,
    REJECTED,
    CANCELLED,
    REVERSED;

    /** Whether a request may move from this status to {@code next}. */
    public boolean canBecome(DepositStatus next) {
        return switch (this) {
            case PENDING -> EnumSet.of(APPROVED, REJECTED, CANCELLED).contains(next);
            case APPROVED -> next == REVERSED;
            default -> false;
        };
    }

    /** Statuses a request can still leave. */
    public static Set<DepositStatus> open() {
        return EnumSet.of(PENDING);
    }
}
