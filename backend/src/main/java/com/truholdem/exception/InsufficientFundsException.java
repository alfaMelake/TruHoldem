package com.truholdem.exception;

/**
 * A movement of money refused because an account it would take from does not hold enough: a buy-in,
 * a withdrawal or a debit for more than the available balance. Nothing was changed. Answered with
 * 409 and the message, which says how much is available.
 */
public class InsufficientFundsException extends RuntimeException {

    private final long available;
    private final long requested;

    public InsufficientFundsException(String message, long available, long requested) {
        super(message);
        this.available = available;
        this.requested = requested;
    }

    /** What the account holds, in santim. */
    public long getAvailable() {
        return available;
    }

    /** What was asked for, in santim. */
    public long getRequested() {
        return requested;
    }
}
