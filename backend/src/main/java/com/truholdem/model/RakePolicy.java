package com.truholdem.model;

import java.util.List;

/**
 * What the house takes from a hand. Worked out <b>once per hand</b>, from the pots that are
 * played for -- after uncalled and unwinnable chips have gone back, which are never raked --
 * and taken before a pot is divided between runs ({@link PotDistribution}), so a hand is never
 * charged twice however it is settled.
 *
 * <p>No rake is taken anywhere today: {@link #NONE}. A rake (percentage, cap per hand, minimum
 * pot, no flop no drop) needs somewhere for it to go -- a house account and a ledger -- before
 * it can be anything else.
 */
@FunctionalInterface
public interface RakePolicy {

    /** No rake: every chip in a pot goes to the players. */
    RakePolicy NONE = (game, pots) -> 0;

    /**
     * The rake for this hand, in whole chips: at least 0, at most what the pots hold.
     *
     * @param game the table, as the hand is about to be settled
     * @param pots the pots being played for, main pot first
     */
    int rakeFor(Game game, List<Pots.Pot> pots);
}
