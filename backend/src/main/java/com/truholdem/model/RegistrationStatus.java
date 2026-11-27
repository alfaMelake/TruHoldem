package com.truholdem.model;

/** Where one entry in a tournament stands. */
public enum RegistrationStatus {

    /** Entered; the tournament has not started. */
    REGISTERED,

    /** In play: seated, or about to be. */
    PLAYING,

    /**
     * Busted during the rebuy period with rebuys left. Still in the tournament, but not
     * seated, until they rebuy or the window to do so runs out.
     */
    AWAITING_REBUY,

    /** Out of chips; has (or will have, once the field is final) a finishing place. */
    ELIMINATED,

    /** The winner. */
    FINISHED,

    /**
     * Removed by an administrator. Out at that moment, chips taken out of play, and any
     * prize for the place withheld.
     */
    DISQUALIFIED;

    public boolean canPlay() {
        return this == REGISTERED || this == PLAYING;
    }

    public boolean isTerminal() {
        return this == ELIMINATED || this == FINISHED || this == DISQUALIFIED;
    }

    /** Out of the tournament before the end: a place below the winner's. */
    public boolean isOut() {
        return this == ELIMINATED || this == DISQUALIFIED;
    }
}
