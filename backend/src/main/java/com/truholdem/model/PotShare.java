package com.truholdem.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.util.UUID;

/**
 * One seat's part in one settled pot: which pot, how big it was, and what this seat took
 * from it (0 for a seat that could win it and did not).
 *
 * <p>A settled hand keeps a row for every seat eligible for every pot, so the table can show
 * each pot with who could win it and who did, exactly as it was paid out.
 */
@Embeddable
public class PotShare {

    @Column(name = "pot_index", nullable = false)
    private int potIndex;

    @Column(name = "pot_amount", nullable = false)
    private int potAmount;

    @Column(name = "player_id", nullable = false)
    private UUID playerId;

    @Column(name = "won", nullable = false)
    private int won;

    protected PotShare() {
    }

    public PotShare(int potIndex, int potAmount, UUID playerId, int won) {
        this.potIndex = potIndex;
        this.potAmount = potAmount;
        this.playerId = playerId;
        this.won = won;
    }

    public int getPotIndex() {
        return potIndex;
    }

    public int getPotAmount() {
        return potAmount;
    }

    public UUID getPlayerId() {
        return playerId;
    }

    public int getWon() {
        return won;
    }
}
