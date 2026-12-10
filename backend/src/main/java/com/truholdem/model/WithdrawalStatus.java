package com.truholdem.model;

import java.util.EnumSet;
import java.util.Set;

/**
 * Where a withdrawal request stands. Its amount is set aside (held) from the moment it is asked
 * for until it is either paid ({@link #COMPLETED}) or given back ({@link #REJECTED},
 * {@link #CANCELLED}, {@link #FAILED}). Approving it pays nothing: an administrator marks it
 * {@link #PROCESSING} while sending the money, and {@link #COMPLETED} only once the payment has
 * gone through, with its reference.
 *
 * <pre>
 *   PENDING --approve--> APPROVED --processing--> PROCESSING --complete--> COMPLETED
 *      |                    |                         |
 *      |--reject------------+---> REJECTED            |
 *      |                    \--fail------------------ +--fail--> FAILED
 *      \--cancel (player)--> CANCELLED
 * </pre>
 */
public enum WithdrawalStatus {
    PENDING,
    APPROVED,
    PROCESSING,
    COMPLETED,
    REJECTED,
    CANCELLED,
    FAILED;

    /** Whether a request may move from this status to {@code next}. */
    public boolean canBecome(WithdrawalStatus next) {
        return switch (this) {
            case PENDING -> EnumSet.of(APPROVED, REJECTED, CANCELLED).contains(next);
            case APPROVED -> EnumSet.of(PROCESSING, REJECTED, FAILED).contains(next);
            case PROCESSING -> EnumSet.of(COMPLETED, FAILED).contains(next);
            default -> false;
        };
    }

    /** Statuses whose amount is still held. */
    public static Set<WithdrawalStatus> holding() {
        return EnumSet.of(PENDING, APPROVED, PROCESSING);
    }

    /** Whether this status gives the held amount back to the player. */
    public boolean releasesHold() {
        return this == REJECTED || this == CANCELLED || this == FAILED;
    }
}
