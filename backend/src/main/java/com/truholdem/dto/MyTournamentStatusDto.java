package com.truholdem.dto;

import com.truholdem.model.RegistrationStatus;
import com.truholdem.model.Tournament;
import com.truholdem.model.TournamentRegistration;
import com.truholdem.model.TournamentTable;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * A tournament as it concerns the signed-in player: whether they are in it, where they
 * are sitting, and what they can do right now.
 *
 * <p>{@code gameId} is the poker table to open to play; it changes when the tournament
 * moves the player, which is why a client re-reads this when tables are rebalanced.
 */
public record MyTournamentStatusDto(
        boolean registered,
        boolean organiser,
        UUID playerId,
        RegistrationStatus status,
        int chips,
        int pendingChips,
        UUID tableId,
        Integer tableNumber,
        UUID gameId,
        boolean canRebuy,
        int rebuysUsed,
        boolean canAddOn,
        boolean awaitingRebuy,
        long rebuySecondsLeft,
        Integer finishPosition,
        int prizeWon,
        int bountiesCollected,
        boolean canRegister,
        boolean canUnregister) {

    public static MyTournamentStatusDto of(Tournament tournament, UUID userId) {
        boolean organiser = tournament.getCreatedByUserId() == null || tournament.isCreatedBy(userId);
        Optional<TournamentRegistration> found = userId == null
                ? Optional.empty()
                : tournament.findRegistration(userId);

        if (found.isEmpty()) {
            return new MyTournamentStatusDto(false, organiser, userId, null, 0, 0, null, null, null,
                    false, 0, false, false, 0, null, 0, 0, tournament.canRegister(), false);
        }

        TournamentRegistration reg = found.get();
        Optional<TournamentTable> table = tournament.findTableOf(userId);
        long rebuySecondsLeft = reg.getRebuyDeadline() == null
                ? 0
                : Math.max(0, Duration.between(Instant.now(), reg.getRebuyDeadline()).getSeconds());

        return new MyTournamentStatusDto(
                true,
                organiser,
                userId,
                reg.getStatus(),
                reg.getCurrentChips(),
                reg.getPendingChips(),
                table.map(TournamentTable::getId).orElse(null),
                table.map(TournamentTable::getTableNumber).orElse(null),
                table.map(TournamentTable::getGameId).orElse(null),
                reg.canRebuy(),
                reg.getRebuysUsed(),
                reg.canAddOn(),
                reg.isAwaitingRebuy(),
                rebuySecondsLeft,
                reg.getFinishPosition(),
                reg.getPrizeWon(),
                reg.getBountiesCollected(),
                false,
                tournament.getStatus() == com.truholdem.model.TournamentStatus.REGISTERING);
    }
}
