package com.truholdem.model;


public enum RegistrationStatus {


    REGISTERED,


    PLAYING,

    /**
     * Busted during the rebuy period with rebuys left. Still in the tournament, but not
     * seated, until they rebuy or the window to do so runs out.
     */
    AWAITING_REBUY,


    ELIMINATED,


    FINISHED,


    WITHDRAWN;


    public boolean canPlay() {
        return this == REGISTERED || this == PLAYING;
    }


    public boolean isTerminal() {
        return this == ELIMINATED || this == FINISHED || this == WITHDRAWN;
    }
}
