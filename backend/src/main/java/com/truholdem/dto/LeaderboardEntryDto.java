package com.truholdem.dto;

import com.truholdem.model.TournamentRegistration;
import com.truholdem.model.RegistrationStatus;

import java.util.UUID;


public record LeaderboardEntryDto(
    int rank,
    UUID playerId,
    String playerName,
    /** Chips on the table plus any bought and waiting to go on it. */
    int chips,
    RegistrationStatus status,
    Integer finishPosition,
    Integer prizeWon,
    int rebuysUsed,
    int addOnsUsed,
    int bountiesCollected,
    /** The bounty on this player's head, in a knockout tournament. */
    int bountyValue,
    UUID tableId,
    Integer tableNumber
) {

    public static LeaderboardEntryDto from(TournamentRegistration reg, int rank) {
        return from(reg, rank, null, null);
    }

    public static LeaderboardEntryDto from(TournamentRegistration reg, int rank, UUID tableId, Integer tableNumber) {
        return new LeaderboardEntryDto(
            rank,
            reg.getPlayerId(),
            reg.getPlayerName(),
            reg.getCurrentChips() + reg.getPendingChips(),
            reg.getStatus(),
            reg.getFinishPosition(),
            reg.getPrizeWon(),
            reg.getRebuysUsed(),
            reg.getAddOnsUsed(),
            reg.getBountiesCollected(),
            reg.getBountyValue(),
            tableId,
            tableNumber
        );
    }
}
