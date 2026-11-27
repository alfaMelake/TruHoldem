package com.truholdem.model;

import java.time.Instant;
import java.util.List;

/**
 * Everything a tournament's creator (or an administrator) sets, already checked: what a
 * tournament is created with, and what an edit before the start replaces.
 *
 * @param payoutStructure custom percentages for 1st, 2nd, ...; empty for the automatic table
 */
public record TournamentSettings(
        String name,
        String description,
        TournamentType type,
        int startingChips,
        int minPlayers,
        int maxPlayers,
        int seatsPerTable,
        int buyIn,
        BlindStructure blindStructure,
        Instant scheduledStartTime,
        Instant registrationOpensAt,
        int lateRegistrationLevels,
        int breakEveryLevels,
        int breakDurationMinutes,
        int rebuyAmount,
        int rebuyDeadlineLevel,
        int maxRebuys,
        int addOnAmount,
        int addOnChips,
        int maxReentries,
        List<Integer> payoutStructure,
        boolean waitlistEnabled,
        int timeBankSeconds) {
}
