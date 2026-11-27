package com.truholdem.dto;

import java.util.List;
import java.util.UUID;

/**
 * One pot as the table shows it: the main pot first, then each side pot.
 *
 * <p>During a hand, the pots as they stand ({@code winners} empty). Once a hand is settled,
 * the pots exactly as they were paid: who could win each, and who took how much.
 *
 * @param amount            the chips in this pot
 * @param eligiblePlayerIds the seats that can win it (or could, once settled)
 * @param winners           who was paid from it, and how much; empty until the hand is settled
 */
public record PotViewDto(int amount, List<UUID> eligiblePlayerIds, List<Winner> winners) {

    /** A seat paid from a pot. */
    public record Winner(UUID playerId, int amount) {
    }
}
