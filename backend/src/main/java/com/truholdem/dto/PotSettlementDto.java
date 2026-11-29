package com.truholdem.dto;

import java.util.List;
import java.util.UUID;

import com.truholdem.model.HandSettlement;
import com.truholdem.model.Pots;

/**
 * A hand's pots as they were settled, for every client at the table: what went back to whom,
 * each pot with who could win it and who did, run by run, and the board of each run.
 *
 * <p>Sent with the {@code POT_SETTLED} event once the settlement is committed, and its refunds
 * alone with {@code POT_REFUNDED} when chips go back before a runout. Holds no hole cards: the
 * only hand names in it are those of seats that won a pot cards decided, which the table is
 * shown anyway.
 */
public record PotSettlementDto(
        int handNumber,
        String outcome,
        int runCount,
        int totalInPot,
        int refunded,
        int rake,
        int paid,
        List<RefundDto> refunds,
        List<PotDto> pots,
        List<RunDto> runs) {

    /** Chips given back to a seat: an uncalled bet, or chips nobody left could win. */
    public record RefundDto(UUID playerId, int amount, String reason) {
    }

    /** One pot: its chips, the rake from it, who could win it, and each share paid from it. */
    public record PotDto(int index, int amount, int rake, boolean contested, List<UUID> eligible,
                         List<PayoutDto> payouts) {
    }

    /** One share of a pot on one run, and the hand that took it (null when no cards were needed). */
    public record PayoutDto(int run, UUID playerId, int amount, String hand) {
    }

    /** The board one run was played on. */
    public record RunDto(int run, String board) {
    }

    public static PotSettlementDto of(HandSettlement record) {
        List<RefundDto> refunds = record.getRefunds().stream()
                .map(r -> new RefundDto(r.getPlayerId(), r.getAmount(), r.getReason().name()))
                .toList();
        List<PotDto> pots = record.getPots().stream()
                .map(pot -> new PotDto(pot.getPotIndex(), pot.getAmount(), pot.getRake(), pot.isContested(),
                        pot.getEligible(),
                        record.getPayouts().stream()
                                .filter(p -> p.getPotIndex() == pot.getPotIndex())
                                .map(p -> new PayoutDto(p.getRunNumber(), p.getPlayerId(), p.getAmount(),
                                        p.getHandDescription()))
                                .toList()))
                .toList();
        List<RunDto> runs = record.getRuns().stream()
                .map(r -> new RunDto(r.getRunNumber(), r.getBoard()))
                .toList();
        return new PotSettlementDto(record.getHandNumber(), record.getOutcome().name(), record.getRunCount(),
                record.getTotalInPot(), record.getTotalRefunded(), record.getTotalRake(), record.getTotalPaid(),
                refunds, pots, runs);
    }

    /** Refunds made before a runout, as {@code POT_REFUNDED} carries them. */
    public static List<RefundDto> refundsOf(List<Pots.Refund> refunds) {
        return refunds.stream()
                .filter(r -> r.amount() > 0)
                .map(r -> new RefundDto(r.player().getId(), r.amount(), r.reason().name()))
                .toList();
    }
}
