package com.truholdem.dto;

import com.truholdem.model.BlindLevel;
import com.truholdem.model.Tournament;
import com.truholdem.model.TournamentStatus;
import com.truholdem.model.TournamentType;

import java.time.Instant;
import java.util.UUID;


public record TournamentSummaryResponse(
    UUID id,
    String name,
    TournamentType type,
    TournamentStatus status,
    int registeredPlayers,
    int playersRemaining,
    int maxPlayers,
    int buyIn,
    int startingChips,
    int prizePool,
    int currentLevel,
    int smallBlind,
    int bigBlind,
    int levelDurationMinutes,
    boolean lateRegistrationOpen,
    String createdByName,
    Instant scheduledStartTime,
    Instant registrationOpensAt,
    Instant createdAt,
    Instant startTime
) {

    public static TournamentSummaryResponse from(Tournament tournament) {
        BlindLevel level = tournament.getCurrentBlindLevel();
        return new TournamentSummaryResponse(
            tournament.getId(),
            tournament.getName(),
            tournament.getTournamentType(),
            tournament.getStatus(),
            tournament.getEntryCount(),
            tournament.getPlayersRemaining(),
            tournament.getMaxPlayers(),
            tournament.getBuyIn(),
            tournament.getStartingChips(),
            tournament.getPrizePool(),
            tournament.getCurrentLevel(),
            level.getSmallBlind(),
            level.getBigBlind(),
            tournament.getBlindStructure().getLevelDurationMinutes(),
            tournament.getStatus().isInProgress() && tournament.isLateRegistrationOpen(),
            tournament.getCreatedByName(),
            tournament.getScheduledStartTime(),
            tournament.getRegistrationOpensAt(),
            tournament.getCreatedAt(),
            tournament.getStartTime()
        );
    }
}
