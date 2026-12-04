package com.truholdem.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.truholdem.model.HandSettlement;

/** One line of the settlement records, for administrators to find a hand by. */
public record HandSettlementSummaryDto(
        UUID id,
        UUID gameId,
        /** The table's name, while the table exists; null once it is gone. */
        String tableName,
        int handNumber,
        UUID tournamentId,
        Instant settledAt,
        String outcome,
        int runCount,
        String runItOutcome,
        int totalInPot,
        int totalPaid,
        int totalRake,
        /** The seats dealt in, by name. */
        List<String> players,
        /** Who took chips, by name, the most first. */
        List<String> winners) {

    public static HandSettlementSummaryDto of(HandSettlement record, String tableName) {
        return new HandSettlementSummaryDto(record.getId(), record.getGameId(), tableName, record.getHandNumber(),
                record.getTournamentId(), record.getSettledAt(), record.getOutcome().name(), record.getRunCount(),
                record.getRunItOutcome() == null ? null : record.getRunItOutcome().name(),
                record.getTotalInPot(), record.getTotalPaid(), record.getTotalRake(),
                record.getSeats().stream().map(HandSettlement.Seat::getPlayerName).toList(),
                record.getSeats().stream()
                        .filter(seat -> seat.getWon() > 0)
                        .sorted((a, b) -> Integer.compare(b.getWon(), a.getWon()))
                        .map(HandSettlement.Seat::getPlayerName)
                        .toList());
    }
}
