package com.truholdem.model;

/**
 * Enum representing the type of game update being broadcast.
 * Located in model package to be accessible by all layers.
 */
public enum GameUpdateType {
    GAME_STATE,
    /** A single player's own view of the table, sent only to that player. */
    PRIVATE_STATE,
    PLAYER_ACTION,
    PHASE_CHANGE,
    SHOWDOWN,
    GAME_ENDED,
    NEW_HAND,
    PLAYER_JOINED,
    PLAYER_LEFT,
    /** The table itself is gone; any page still showing it should go back to the lobby. */
    TABLE_CLOSED,
    /** Chips nobody could win went back to whoever put them in, before a runout. */
    POT_REFUNDED,
    /** A hand's pots were settled: what went back, who could win each pot, who did. */
    POT_SETTLED,
    /** The players all in are asked to run the board once or twice. */
    RUN_IT_OFFERED,
    /** A player has answered (who, never what: the choice is made blind). */
    RUN_IT_CHOSEN,
    /** The choice is made: the board runs once or twice, and each player's answer. */
    RUN_IT_DECIDED
}
