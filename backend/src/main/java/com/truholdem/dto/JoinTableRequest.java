package com.truholdem.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Request body for taking a seat at an existing table. */
public class JoinTableRequest {

    @NotBlank(message = "Player name is required")
    @Size(max = 50, message = "Player name must be 50 characters or fewer")
    private String playerName;

    @Min(value = 1, message = "Starting chips must be positive")
    @Max(value = 1_000_000, message = "Starting chips must be at most 1,000,000")
    private int startingChips = 1000;

    /** Lets a player seat a bot to fill the table. */
    @JsonProperty("isBot")
    private boolean isBot;

    public String getPlayerName() {
        return playerName;
    }

    public void setPlayerName(String playerName) {
        this.playerName = playerName;
    }

    public int getStartingChips() {
        return startingChips;
    }

    public void setStartingChips(int startingChips) {
        this.startingChips = startingChips;
    }

    @JsonProperty("isBot")
    public boolean isBot() {
        return isBot;
    }

    @JsonProperty("isBot")
    public void setBot(boolean bot) {
        this.isBot = bot;
    }
}
