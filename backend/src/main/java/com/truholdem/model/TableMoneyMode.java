package com.truholdem.model;

/**
 * Whether a cash table plays for money (decision B-4).
 *
 * <ul>
 *   <li>{@link #PLAY}: free chips, as the tables always have. Buying in takes nothing from a
 *       wallet, leaving gives nothing back, and no rake is taken.</li>
 *   <li>{@link #REAL}: every chip is a birr from the player's wallet. Buying in, refilling and
 *       topping up move money from the wallet into the table's escrow; every way a seat ends
 *       moves its stack back; the rake goes to the house.</li>
 * </ul>
 *
 * <p>A table's mode changes only while nobody is seated, so a table never mixes free chips with
 * money. The platform's real-money setting decides which mode cash tables should be in; a table
 * with players on it when that changes stops taking new players and changes once it is empty.
 * Tournament tables are always {@link #PLAY}.
 */
public enum TableMoneyMode {
    PLAY,
    REAL
}
