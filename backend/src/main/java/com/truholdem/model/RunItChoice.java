package com.truholdem.model;

/**
 * A player's answer to "run it once, or twice?" -- asked at a cash table when every player
 * left in the hand is all in (or called and has nothing left to decide) with cards still to
 * come. The board is run twice only if every one of them says twice.
 */
public enum RunItChoice {
    ONCE,
    TWICE
}
