package com.truholdem.model;

/**
 * What a ledger transaction was. Each one is a fact that happened; a mistake is put right by a
 * further transaction that undoes it ({@link #REVERSAL}, or the release of a withdrawal hold),
 * never by changing the first.
 */
public enum LedgerTransactionKind {

    /** An approved deposit: money received from outside into the player's available balance. */
    DEPOSIT,
    /** An approved deposit undone after the fact (the payment turned out not to be real). */
    DEPOSIT_REVERSAL,
    /** A withdrawal asked for: its amount set aside so it cannot be spent meanwhile. */
    WITHDRAWAL_HOLD,
    /** A withdrawal rejected, cancelled or failed: its amount back to the available balance. */
    WITHDRAWAL_RELEASE,
    /** A withdrawal paid: its amount leaves the platform. */
    WITHDRAWAL_PAYOUT,
    /** Money brought to a real-money cash table when taking a seat (or coming back to one). */
    BUY_IN,
    /** An empty stack bought back in. */
    REBUY,
    /** Money added to a stack that is not empty. */
    TOP_UP,
    /** A stack taken back from a cash table into the wallet. */
    CASH_OUT,
    /** The house's share of a cash-game hand, taken once as the hand is settled. */
    RAKE,
    /** An administrator adding to a player's available balance, with a reason. */
    ADMIN_CREDIT,
    /** An administrator taking from a player's available balance, with a reason. */
    ADMIN_DEBIT,
    /** Any other transaction undone: the same legs, the other way, pointing at the original. */
    REVERSAL;

    /** Money moving between a wallet and a cash table. */
    public boolean isTableMovement() {
        return this == BUY_IN || this == REBUY || this == TOP_UP || this == CASH_OUT;
    }
}
