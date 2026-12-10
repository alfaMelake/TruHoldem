package com.truholdem.model;

/**
 * The poker game a cash table deals. Rake rules, reports and the ledger are kept per game type, so
 * a further game (Pot-Limit Omaha) is a new value here, not a new money system.
 */
public enum GameType {

    NLHE("No-Limit Texas Hold'em");

    private final String label;

    GameType(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
