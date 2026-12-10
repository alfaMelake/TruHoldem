package com.truholdem.model;

/**
 * The kinds of account in the ledger. Every movement of money is a transaction between two or more
 * of them whose amounts add up to zero (double entry).
 *
 * <ul>
 *   <li>A player has two: what they can spend ({@link #PLAYER_AVAILABLE}) and what is set aside
 *       for withdrawals they have asked for ({@link #PLAYER_WITHDRAWAL_HOLD}). Both keep a balance
 *       on the row, changed only under the row's lock, and neither may go below zero.</li>
 *   <li>A real-money cash table has one ({@link #TABLE_ESCROW}): the money behind every chip at
 *       that table. It always equals the table's stacks, waiting top-ups and pot.</li>
 *   <li>The platform has the rest: the rake it has earned, its own corrections, and the two sides
 *       of money crossing the platform's edge -- received from outside (deposits) and paid out
 *       (withdrawals). These are written to by every table and every payment at once, so they
 *       keep no balance on the row (that row would be locked by everybody); theirs is the sum of
 *       their entries.</li>
 * </ul>
 */
public enum LedgerAccountType {

    PLAYER_AVAILABLE(true, false, true),
    PLAYER_WITHDRAWAL_HOLD(true, false, true),
    TABLE_ESCROW(false, false, false),
    HOUSE_RAKE(false, true, false),
    HOUSE_ADJUSTMENTS(false, true, false),
    DEPOSIT_CLEARING(false, true, false),
    WITHDRAWAL_CLEARING(false, true, false);

    private final boolean player;
    private final boolean mayGoNegative;
    private final boolean cachedBalance;

    LedgerAccountType(boolean player, boolean mayGoNegative, boolean cachedBalance) {
        this.player = player;
        this.mayGoNegative = mayGoNegative;
        this.cachedBalance = cachedBalance;
    }

    /** One of a player's own accounts. */
    public boolean isPlayer() {
        return player;
    }

    /**
     * Whether the balance may be below zero. The platform's clearing and adjustment accounts are
     * the other side of money coming in and going out, so they run negative by design.
     */
    public boolean mayGoNegative() {
        return mayGoNegative;
    }

    /** Whether the row keeps the balance (changed under its lock) rather than it being summed. */
    public boolean keepsBalance() {
        return cachedBalance;
    }

    /** Whether the platform has exactly one of these. */
    public boolean isPlatform() {
        return !player && this != TABLE_ESCROW;
    }
}
