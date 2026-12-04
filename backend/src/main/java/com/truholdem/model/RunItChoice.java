package com.truholdem.model;

/**
 * A seat's part in "run it once, or twice?" -- asked at a cash table when every player left in
 * the hand is all in (or called and has nothing left to decide) with cards still to come. The
 * board is run twice only if every seat asked says twice.
 *
 * <p>Two of these are answers the player gave; the other two say how a seat that gave none was
 * counted. Both of those count as once, but are kept apart from it so a hand's record shows
 * what each player actually did.
 */
public enum RunItChoice {
    /** Answered: run it once. Closes the question there and then. */
    ONCE,
    /** Answered: run it twice. */
    TWICE,
    /** Gave no answer before the question closed -- the time ran out, or somebody said once. */
    NO_ANSWER,
    /** Left the table while asked, or was already leaving: counted as once, and closes the question. */
    LEFT;

    /** Whether this rules out running it twice: an answer of once, or a seat that has left. */
    public boolean rulesOutTwice() {
        return this == ONCE || this == LEFT;
    }
}
