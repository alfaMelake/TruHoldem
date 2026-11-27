package com.truholdem.model;

/**
 * The tournament formats offered. Specialised formats (knockouts, satellites, spins) are not
 * supported; tournaments created as a knockout or as the old "multi-table" type were turned
 * into freezeouts by changelog 25.
 */
public enum TournamentType {

    /** One stack per entry: out when it is gone. Late registration optional. */
    FREEZEOUT,

    /** Rebuys while the rebuy period lasts, and an add-on at the break that ends it. */
    REBUY,

    /** A player who busts may enter again, as a new entry, while late registration is open. */
    REENTRY,

    /** One table, no start time: it starts as soon as every seat is taken. */
    SIT_AND_GO
}
