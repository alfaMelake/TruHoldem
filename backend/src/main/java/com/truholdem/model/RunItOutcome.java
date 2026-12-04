package com.truholdem.model;

import java.util.Collection;

/**
 * Why a hand's "run it once, or twice?" closed as it did, as its settlement record keeps it.
 * Worked out from the seats' parts in it ({@link RunItChoice}), which is all that decides it.
 */
public enum RunItOutcome {
    /** Every seat asked said twice: the board ran twice. */
    ALL_TWICE,
    /** A seat said once, which closed the question there and then. */
    ONCE,
    /** A seat left the table while asked, which closed the question. */
    LEFT,
    /** The time ran out before everyone had said twice. */
    TIME_UP;

    /**
     * How the question closed, from each asked seat's part in it and how many boards were run;
     * null when nobody was asked (no choices at all).
     */
    public static RunItOutcome of(Collection<RunItChoice> choices, int runCount) {
        if (choices.isEmpty()) {
            return null;
        }
        if (runCount == 2) {
            return ALL_TWICE;
        }
        if (choices.contains(RunItChoice.ONCE)) {
            return ONCE;
        }
        if (choices.contains(RunItChoice.LEFT)) {
            return LEFT;
        }
        return TIME_UP;
    }
}
