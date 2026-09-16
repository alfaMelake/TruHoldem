package com.truholdem.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * Request body for taking a seat at an existing table.
 *
 * <p>Carries no player name: the seat is labelled with the caller's own account
 * username. Letting the client choose would mean one account could sit down under
 * another player's name, and the name is what private WebSocket messages are addressed
 * to.
 */
public class JoinTableRequest {

    @Min(value = 1, message = "Starting chips must be positive")
    @Max(value = 1_000_000, message = "Starting chips must be at most 1,000,000")
    private int startingChips = 1000;

    public int getStartingChips() {
        return startingChips;
    }

    public void setStartingChips(int startingChips) {
        this.startingChips = startingChips;
    }
}
