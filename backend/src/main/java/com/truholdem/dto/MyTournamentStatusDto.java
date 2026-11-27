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
 *
 * @param organiser    whether this account created the tournament
 * @param canControl   whether this account may edit, start or cancel it now (the organiser
 *                     before the start; an administrator at any time)
 * @param admin        whether this account is an administrator
 */
public record MyTournamentStatusDto(
        boolean registered,
        boolean organiser,
        boolean canControl,
        boolean admin,
        UUID playerId,
        UUID entryId,
        int entryNumber,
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
        boolean canReenter,
        int reentriesLeft,
        Integer finishPosition,
        int prizeWon,
        int timeBankSeconds,
        boolean canRegister,
        boolean canUnregister,
        boolean waitlisted,
        int waitlistPosition,
        boolean canJoinWaitlist) {

    public static MyTournamentStatusDto of(Tournament tournament, UUID userId) {
        return of(tournament, userId, false);
    }

    public static MyTournamentStatusDto of(Tournament tournament, UUID userId, boolean admin) {
        Instant now = Instant.now();
        boolean organiser = userId != null && tournament.isCreatedBy(userId);
        boolean canControl = tournament.isControllableBy(userId, admin);
        Optional<TournamentRegistration> found = userId == null ? Optional.empty() : tournament.findRegistration(userId);
        boolean waitlisted = userId != null && tournament.isWaiting(userId);
        int waitlistPosition = userId == null ? 0 : tournament.waitlistPosition(userId);
        if (found.isEmpty()) {
            boolean canRegister = userId != null && tournament.registrationProblem(now).isEmpty() && !waitlisted;
            boolean canJoinWaitlist = userId != null && !waitlisted && tournament.isWaitlistEnabled()
                    && tournament.getStatus() == com.truholdem.model.TournamentStatus.REGISTERING
                    && tournament.getEntryCount() >= tournament.getMaxPlayers();
            return new MyTournamentStatusDto(false, organiser, canControl, admin, userId, null, 0, null, 0, 0,
                    null, null, null, false, 0, false, false, 0, false, 0, null, 0, 0,
                    canRegister, false, waitlisted, waitlistPosition, canJoinWaitlist);
        }
        TournamentRegistration reg = found.get();
        Optional<TournamentTable> table = reg.isActive() ? tournament.findTableOf(userId) : Optional.empty();
        long rebuySecondsLeft = reg.getRebuyDeadline() == null
                ? 0
                : Math.max(0, Duration.between(now, reg.getRebuyDeadline()).getSeconds());
        boolean canReenter = tournament.reentryProblem(userId, now).isEmpty();
        int reentriesLeft = Math.max(0, tournament.getMaxReentries() - tournament.reentriesUsed(userId));
        return new MyTournamentStatusDto(
                true,
                organiser,
                canControl,
                admin,
                userId,
                reg.getId(),
                reg.getEntryNumber(),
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
                canReenter,
                reentriesLeft,
                reg.getFinishPosition(),
                tournament.entriesOf(userId).stream().mapToInt(TournamentRegistration::getPrizeWon).sum(),
                reg.getTimeBankSeconds(),
                false,
                tournament.getStatus() == com.truholdem.model.TournamentStatus.REGISTERING,
                false,
                0,
                false);
    }
}
