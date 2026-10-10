package com.truholdem.model;


public enum TournamentStatus {


    REGISTERING,


    LATE_REGISTRATION,


    RUNNING,


    PAUSED,

    /** A scheduled break: no hands are dealt and the level clock is stopped. */
    ON_BREAK,


    FINAL_TABLE,


    HEADS_UP,


    COMPLETED,


    CANCELLED;


    /** Hands are being dealt. */
    public boolean isPlayable() {
        return this == RUNNING || this == LATE_REGISTRATION ||
               this == FINAL_TABLE || this == HEADS_UP;
    }

    /** Started and not yet over -- including paused and on a break. */
    public boolean isInProgress() {
        return isPlayable() || this == PAUSED || this == ON_BREAK;
    }


    public boolean allowsRegistration() {
        return this == REGISTERING || this == LATE_REGISTRATION;
    }


    public boolean isTerminal() {
        return this == COMPLETED || this == CANCELLED;
    }
}
