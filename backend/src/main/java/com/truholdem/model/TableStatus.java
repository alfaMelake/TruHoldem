package com.truholdem.model;

/**
 * Lifecycle of a poker table, independent of the phase of any individual hand.
 *
 * <p>{@link GamePhase} describes where a hand is (pre-flop, flop, ...). This describes
 * whether the table itself is open for players to sit down.
 */
public enum TableStatus {

    /** Table exists and has open seats; no cards dealt yet. Players may join freely. */
    WAITING,

    /** A hand is in progress. Players may still join and are seated for the next hand. */
    RUNNING,

    /** Table is closed and accepts no further players. */
    CLOSED
}
