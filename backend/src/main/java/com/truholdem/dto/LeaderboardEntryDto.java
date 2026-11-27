package com.truholdem.dto;

import com.truholdem.model.TournamentRegistration;
import com.truholdem.model.RegistrationStatus;

import java.util.UUID;


/**
 * One entry in a tournament's standings. A player who re-entered appears once per entry;
 * {@code entryNumber} tells them apart.
 */
public record LeaderboardEntryDto(
    int rank,
    UUID entryId,
    UUID playerId,
    String playerName,
    int entryNumber,
    /** Chips on the table plus any bought and waiting to go on it. */
    int chips,
    RegistrationStatus status,
    Integer finishPosition,
    Integer prizeWon,
    int rebuysUsed,
    int addOnsUsed,
    UUID tableId,
    Integer tableNumber
) {
    public static LeaderboardEntryDto from(TournamentRegistration reg, int rank) {
        return from(reg, rank, null, null);
    }

    public static LeaderboardEntryDto from(TournamentRegistration reg, int rank, UUID tableId, Integer tableNumber) {
        return new LeaderboardEntryDto(
            rank,
            reg.getId(),
            reg.getPlayerId(),
            reg.getPlayerName(),
            reg.getEntryNumber(),
            reg.getCurrentChips() + reg.getPendingChips(),
            reg.getStatus(),
            reg.getFinishPosition(),
            reg.getPrizeWon(),
            reg.getRebuysUsed(),
            reg.getAddOnsUsed(),
            tableId,
            tableNumber
        );
    }
}
