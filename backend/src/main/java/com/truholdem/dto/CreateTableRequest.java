package com.truholdem.dto;

import com.truholdem.model.Game;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/** Request body for creating a new table in the lobby. */
public class CreateTableRequest {

    @Size(max = 50, message = "Table name must be 50 characters or fewer")
    private String name;

    @Min(value = 2, message = "A table needs at least 2 seats")
    @Max(value = 6, message = "A cash table seats at most 6")
    private int maxSeats = Game.DEFAULT_MAX_SEATS;

    @Min(value = 1, message = "Small blind must be positive")
    private int smallBlind = 10;

    @Min(value = 2, message = "Big blind must be positive")
    private int bigBlind = 20;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public int getMaxSeats() {
        return maxSeats;
    }

    public void setMaxSeats(int maxSeats) {
        this.maxSeats = maxSeats;
    }

    public int getSmallBlind() {
        return smallBlind;
    }

    public void setSmallBlind(int smallBlind) {
        this.smallBlind = smallBlind;
    }

    public int getBigBlind() {
        return bigBlind;
    }

    public void setBigBlind(int bigBlind) {
        this.bigBlind = bigBlind;
    }
}
